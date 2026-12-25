package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.check.combat.ActionCheck;
import ru.privatenull.pndetector.check.inventory.ChestSwapCheck;
import ru.privatenull.pndetector.check.inventory.TotemCheck;
import ru.privatenull.pndetector.check.movement.GhostClimb;
import ru.privatenull.pndetector.check.movement.LagCheck;
import ru.privatenull.pndetector.check.movement.MovementCheck;
import ru.privatenull.pndetector.check.movement.Setback;
import ru.privatenull.pndetector.check.movement.TimerCheck;
import ru.privatenull.pndetector.net.Ev;
import io.netty.channel.Channel;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

public final class PlayerData {
    public static final int V1_16_4 = 754, V1_17 = 755, V1_18_2 = 758, V1_20_2 = 764, V1_20_5 = 766, V1_21_2 = 768;

    public final Player player;
    public final int entityId;
    public final int protocol;
    private final boolean realPing;
    public Channel channel;
    public io.netty.channel.ChannelHandler tap;
    public volatile boolean legacy;
    private long lastItemAction;
    public boolean movedSincePong;
    public boolean silent;
    public boolean sprinting;
    public int sprintTicks, heldTick = -1000, teleportTick = -1000;
    public volatile int sentTick;

    public final ConcurrentLinkedQueue<Ev> queue = new ConcurrentLinkedQueue<>();

    public int clientTick;
    public int ackedTick = -1;
    public int lastPongClientTick;
    public int movesWithoutTickEnd;

    public boolean positionKnown;
    public double x, y, z, prevX, prevY, prevZ, prev2X, prev2Y, prev2Z;
    public float yaw, pitch, prevYaw, prevPitch, prev2Yaw, prev2Pitch;
    public boolean ground, prevGround;

    public int teleportsPending;
    public boolean teleportResponse;
    public int graceTicks = 100;

    public int activeTicks;
    public boolean banned;
    public int percent, percentAt = -1000;

    public int tickMoves;
    public double extraMoves;
    public int sideSprint;

    public final List<Knock> knocks = new ArrayList<>();
    public final Map<Long, Integer> ghostBlocks = new HashMap<>();
    public int pendingTicks, oldPongs;
    public double peakY;

    public MovementCheck movement;
    public ActionCheck actions;
    public TimerCheck timer;
    public Setback setback;
    public LagCheck lag;
    public GhostClimb climb;
    public final Film film = new Film(this);
    public ru.privatenull.pndetector.check.combat.DecoyCheck decoy;
    public volatile boolean fooled;
    public ru.privatenull.pndetector.check.combat.BowGuard bow;
    public TotemCheck totems;
    public ChestSwapCheck chest;

    public PlayerData(Player player, int protocol, boolean serverHasTickEnd, boolean realPing) {
        this.realPing = realPing;
        this.player = player;
        this.entityId = player.getEntityId();
        this.protocol = protocol;
        this.legacy = !serverHasTickEnd || protocol < V1_21_2;
    }

    public boolean basicOnly() {
        return protocol < V1_16_4 || protocol < V1_17 && !realPing;
    }

    public boolean shortPing() {
        return protocol < V1_17;
    }

    public double unsent() {
        return protocol < V1_18_2 ? 0.03 : 0;
    }

    public boolean seesDifferently(World world, int x, int y, int z) {
        if (protocol >= V1_17) return false;
        return y < 0 || y > 255 || world.isChunkLoaded(x >> 4, z >> 4) && Compat.newerThan116(world.getBlockAt(x, y, z).getType());
    }

    public void push(Ev event) {
        if (legacy && (event instanceof Ev.Click || event instanceof Ev.Held || event instanceof Ev.Use || event instanceof Ev.SwapHands)) {
            long now = System.nanoTime();
            if (now - lastItemAction > 40_000_000L) queue.add(new Ev.Pause());
            lastItemAction = now;
        }
        queue.add(event);
    }

    public int pingTicks(int serverTick) {
        return ackedTick < 0 ? 20 : Math.min(60, Math.max(0, serverTick - ackedTick));
    }

    public void grace(int ticks) {
        graceTicks = Math.max(graceTicks, ticks);
    }

    public static final class Knock {
        public final int sentTick;
        public final double x, y, z;
        public final boolean explosion;
        public double maxDy = Double.NEGATIVE_INFINITY, maxAlong = Double.NEGATIVE_INFINITY;
        public boolean blocked;
        public int ticksAfterAck;
        public int idleTicks;

        public Knock(int sentTick, double x, double y, double z, boolean explosion) {
            this.sentTick = sentTick;
            this.x = x;
            this.y = y;
            this.z = z;
            this.explosion = explosion;
        }
    }
}
