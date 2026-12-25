package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.net.Ev;

public final class ClientLoop {
    private final PnDetector ac;
    private final long[] pingSent = new long[256];

    public ClientLoop(PnDetector ac) {
        this.ac = ac;
    }

    public void pingSent(int tick) {
        pingSent[tick & 255] = System.nanoTime();
    }

    public void handle(PlayerData d, Ev event) {
        if (event instanceof Ev.Move m) {
            move(d, m);
        } else if (event instanceof Ev.TickEnd t) {
            d.actions.aura.tickEndSent();
            if (!d.legacy) tick(d, t.nanos());
        } else if (event instanceof Ev.Pong p) {
            pong(d, p);
        } else if (event instanceof Ev.TeleportSent) {
            d.teleportsPending++;
        } else if (event instanceof Ev.TeleportAck) {
            d.teleportsPending = Math.max(0, d.teleportsPending - 1);
            d.teleportResponse = true;
            d.teleportTick = d.clientTick;
            d.grace(3);
        } else if (event instanceof Ev.Velocity v) {
            d.knocks.add(new PlayerData.Knock(v.tick(), v.x(), v.y(), v.z(), v.explosion()));
        } else if (event instanceof Ev.Attack a) {
            d.film.hit(a.entityId());
            if (d.decoy.attacked(a.entityId())) {
                d.film.event(ac.tick(), Film.Kind.COPY, "", 0);
                return;
            }
            d.actions.aura.attackSent(a.nanos());
            d.lag.attack();
            d.actions.attack(a.entityId());
        } else if (event instanceof Ev.Sprint sprint) {
            d.sprinting = sprint.on();
            d.actions.aura.sprintChanged();
        } else if (event instanceof Ev.Release release) {
            d.movement.slow.release();
            d.actions.aura.released(release.nanos());
        } else if (event instanceof Ev.Swing) {
            d.film.swing();
            d.actions.swing();
        } else if (event instanceof Ev.Dig dig) {
            d.actions.dig(dig);
        } else if (event instanceof Ev.Place place) {
            d.actions.place(place);
        } else if (event instanceof Ev.Pause) {
            d.totems.pause();
            d.chest.pause();
        } else if (event instanceof Ev.Click click) {
            d.totems.click(click.slot(), click.button());
            d.chest.click(click.slot());
            d.actions.aura.clicked();
        } else if (event instanceof Ev.Held) {
            d.heldTick = d.clientTick;
            d.movement.slow.held();
            d.totems.held();
            d.chest.held();
            d.actions.aura.held();
        } else if (event instanceof Ev.Use) {
            d.movement.slow.use();
            d.chest.use();
            d.actions.trick.used();
        } else if (event instanceof Ev.Glide) {
            d.chest.glide();
            d.movement.fly.glide();
        } else if (event instanceof Ev.SwapHands) {
            d.totems.swap();
        }
    }

    private void pong(PlayerData d, Ev.Pong p) {
        if (p.tick() < d.ackedTick && ++d.oldPongs >= 5) {
            d.oldPongs = 0;
            ac.flag(d, "BadPackets", "отвечает на ping не по порядку");
        }
        if (p.tick() <= d.ackedTick || p.tick() > ac.tick()) return;
        d.ackedTick = p.tick();
        d.lastPongClientTick = d.clientTick;
        d.lag.pong(p.nanos());
        if (ac.tick() - p.tick() < 256) d.timer.pong(pingSent[p.tick() & 255]);
        if (!d.legacy) return;
        if (!d.movedSincePong && d.positionKnown) {
            d.clientTick++;
            d.silent = true;
            d.actions.tickEnd();
            d.movement.idle();
            shift(d);
        }
        d.movedSincePong = false;
    }

    private void move(PlayerData d, Ev.Move m) {
        if (m.hasRot() && Math.abs(m.pitch()) > 90.001f) {
            ac.flag(d, "BadPackets", "невозможный наклон головы " + m.pitch());
        }
        boolean response = d.teleportResponse && m.hasPos();
        boolean repeat = d.legacy && d.positionKnown && m.hasPos() && m.hasRot()
                && m.x() == d.x && m.y() == d.y && m.z() == d.z;
        if (!d.legacy && m.hasPos() && !response && d.positionKnown && d.teleportsPending == 0
                && (m.x() != d.x || m.y() != d.y || m.z() != d.z) && ++d.tickMoves > 1) {
            if (++d.extraMoves >= 4) {
                d.extraMoves = 1;
                ac.flag(d, "PacketMove", "несколько перемещений за один тик");
            }
        }
        if (!response && d.positionKnown && d.teleportsPending == 0) {
            d.lag.move(m.nanos(), m.hasPos() ? Math.hypot(m.x() - d.x, m.z() - d.z) : 0);
            if (m.hasRot()) d.actions.aura.turned(m.nanos(), m.yaw() - d.yaw);
        }
        d.actions.aura.moveSent(m.nanos(), response);
        if (m.hasRot() && d.protocol < PlayerData.V1_17 && d.positionKnown && !response && d.teleportsPending == 0 && d.graceTicks == 0) {
            d.actions.aura.look(m.yaw() == d.yaw && m.pitch() == d.pitch);
        }
        if (m.hasRot()) {
            d.yaw = m.yaw();
            d.pitch = m.pitch();
        }
        if (m.hasPos()) {
            if (response && (Math.abs(m.x() - d.x) > 24 || Math.abs(m.y() - d.y) > 24 || Math.abs(m.z() - d.z) > 24)) d.grace(60);
            d.x = m.x();
            d.y = m.y();
            d.z = m.z();
            if (d.teleportResponse || !d.positionKnown) {
                d.prevX = d.prev2X = d.x;
                d.prevY = d.prev2Y = d.y;
                d.prevZ = d.prev2Z = d.z;
                d.positionKnown = true;
                d.teleportResponse = false;
            }
        }
        d.ground = m.ground();
        if (d.legacy) {
            d.movedSincePong = true;
            if (!response && !repeat) tick(d, m.nanos());
        } else if (++d.movesWithoutTickEnd == 60) {
            d.legacy = true;
            ac.flag(d, "BadPackets", "нет пакета конца тика");
        }
    }

    private void tick(PlayerData d, long nanos) {
        d.clientTick++;
        d.sprintTicks = d.sprinting ? d.sprintTicks + 1 : 0;
        if (d.x != d.prevX || d.z != d.prevZ) d.activeTicks++;
        d.movesWithoutTickEnd = 0;
        d.tickMoves = 0;
        d.extraMoves = Math.max(0, d.extraMoves - 0.01);
        d.sideSprint = d.protocol >= PlayerData.V1_21_2 && Compat.sprintingAside(d.player) ? d.sideSprint + 1 : 0;
        if (d.sideSprint >= 15) {
            d.sideSprint = 0;
            ac.flag(d, "OmniSprint", "бежит спринтом боком или назад");
        }
        d.timer.tick(nanos);
        d.pendingTicks = d.teleportsPending > 0 ? d.pendingTicks + 1 : 0;
        if (d.pendingTicks == 200) ac.flag(d, "BadPackets", "10 секунд не подтверждает телепортацию");
        if (d.ground || d.y >= d.peakY || d.clientTick - d.teleportTick < 5) d.peakY = d.y;
        if (d.positionKnown) {
            if (ac.normalTickRate()) d.movement.tick();
            else d.grace(40);
            d.actions.tickEnd();
        }
        if (d.ackedTick >= 0 && d.clientTick - d.lastPongClientTick == 400) {
            ac.flag(d, "BadPackets", "20 секунд играет, но не отвечает на ping");
        }
        if (d.clientTick % 20 == 0) d.ghostBlocks.values().removeIf(until -> until < d.clientTick);
        shift(d);
    }

    private static void shift(PlayerData d) {
        d.prev2X = d.prevX;
        d.prev2Y = d.prevY;
        d.prev2Z = d.prevZ;
        d.prevX = d.x;
        d.prevY = d.y;
        d.prevZ = d.z;
        d.prev2Yaw = d.prevYaw;
        d.prev2Pitch = d.prevPitch;
        d.prevYaw = d.yaw;
        d.prevPitch = d.pitch;
        d.prevGround = d.ground;
    }
}
