package ru.privatenull.pndetector.net;

import ru.privatenull.pndetector.core.PlayerData;
import io.netty.channel.Channel;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPipeline;
import io.netty.channel.ChannelPromise;
import org.bukkit.entity.Player;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class PacketTap {
    private static final String NAME = "pndetector";
    private static final int PING_MARK = 0x5A000000;
    private static final int PING_MASK = 0x00FFFFFF;
    private static final int SHORT_MASK = 0x3FFF;

    private final Logger log;
    public final FakePlayers fake;
    private boolean failed;

    private final Class<?> move = need("game.ServerboundMovePlayerPacket", "game.PacketPlayInFlying");
    private final Class<?> tickEnd = find("game.ServerboundClientTickEndPacket");
    private final Class<?> pong = need("common.ServerboundPongPacket", "game.ServerboundPongPacket");
    private final Class<?> teleportAck = need("game.ServerboundAcceptTeleportationPacket", "game.PacketPlayInTeleportAccept");
    private final Class<?> interact = need("game.ServerboundInteractPacket", "game.PacketPlayInUseEntity");
    private final Class<?> attack = find("game.ServerboundAttackPacket");
    private final Class<?> swing = need("game.ServerboundSwingPacket", "game.PacketPlayInArmAnimation");
    private final Class<?> dig = need("game.ServerboundPlayerActionPacket", "game.PacketPlayInBlockDig");
    private final Class<?> useOn = need("game.ServerboundUseItemOnPacket", "game.PacketPlayInUseItem");
    private final Class<?> use = need("game.ServerboundUseItemPacket", "game.PacketPlayInBlockPlace");
    private final Class<?> command = need("game.ServerboundPlayerCommandPacket", "game.PacketPlayInEntityAction");
    private final Class<?> click = need("game.ServerboundContainerClickPacket", "game.PacketPlayInWindowClick");
    private final Class<?> held = need("game.ServerboundSetCarriedItemPacket", "game.PacketPlayInHeldItemSlot");
    private final Class<?> teleport = need("game.ClientboundPlayerPositionPacket", "game.PacketPlayOutPosition");
    private final Class<?> velocity = need("game.ClientboundSetEntityMotionPacket", "game.PacketPlayOutEntityVelocity");
    private final Class<?> explosion = need("game.ClientboundExplodePacket", "game.PacketPlayOutExplosion");
    private final Class<?> ping = need("common.ClientboundPingPacket", "game.ClientboundPingPacket");
    private final Class<?> bundle = find("BundlePacket");
    private final List<Class<?>> entityMoves = java.util.stream.Stream.of(
            find("game.ClientboundTeleportEntityPacket", "game.PacketPlayOutEntityTeleport"),
            find("game.ClientboundEntityPositionSyncPacket"),
            find("game.ClientboundMoveEntityPacket", "game.PacketPlayOutEntity")).filter(java.util.Objects::nonNull).toList();
    private final List<Field> entityMoveIds = entityMoves.stream().map(type -> fields(type, int.class, 1).get(0)).toList();
    public final java.util.Set<Integer> still = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Class<?> passengers = find("game.ClientboundSetPassengersPacket", "game.PacketPlayOutMount");
    private final List<Class<?>> spawns = java.util.stream.Stream.of(
            find("game.ClientboundAddEntityPacket", "game.PacketPlayOutSpawnEntity"),
            find("game.ClientboundAddPlayerPacket", "game.PacketPlayOutNamedEntitySpawn")).filter(java.util.Objects::nonNull).toList();
    private final List<Field> spawnIds = spawns.stream().map(type -> fields(type, int.class, 1).get(0)).toList();
    private final Class<?> respawn = find("game.ClientboundRespawnPacket", "game.PacketPlayOutRespawn");
    private final java.util.Map<java.util.UUID, java.util.Set<Integer>> fresh = new java.util.concurrent.ConcurrentHashMap<>();
    private Constructor<?> newPassengers;
    private Field vehicleId, riderIds;

    private final List<Field> movePos = fields(move, double.class, 3), moveRot = fields(move, float.class, 2),
            moveFlags = fields(move, boolean.class, 3);
    private final Field pongId = fields(pong, int.class, 1).get(0), pingId = fields(ping, int.class, 1).get(0);
    private final Field attackId = attack == null ? null : fields(attack, int.class, 1).get(0);
    private final Field interactId = fields(interact, int.class, 1).get(0);
    private final Field interactAction;
    private final Object attackAction;
    private final Field digPos, digAction, useHit, usePos;
    private final Field useFace, useSpot;
    private final List<Field> spotXyz;
    private final List<Field> blockXyz;
    private final Field clickSlot, clickButton, commandAction;
    private final List<Field> velocityInts = fields(velocity, int.class, 1);
    private final Field velocityVector;
    private final List<Field> vectorXyz;
    private final Field bundled;
    private final Constructor<?> newPing;

    public PacketTap(Logger log) throws ReflectiveOperationException {
        this.log = log;
        this.fake = new FakePlayers(log);
        Field action = null;
        Object marker = null;
        for (Field field : interact.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers())) continue;
            for (Field own : interact.getDeclaredFields()) {
                if (!Modifier.isStatic(own.getModifiers()) && own.getType() == field.getType()) {
                    field.setAccessible(true);
                    own.setAccessible(true);
                    marker = field.get(null);
                    action = own;
                }
            }
        }
        interactAction = action;
        attackAction = marker;
        if (attack == null && marker == null) throw new NoSuchFieldException("attack action");

        digPos = byName(dig, "BlockPos", "BlockPosition");
        Class<?> blockPos = digPos.getType();
        digAction = enumField(dig, 3);
        Class<?> vec3i = blockPos.getSuperclass();
        blockXyz = fields(vec3i, int.class, 3);
        useHit = byName(useOn, "BlockHitResult", "MovingObjectPositionBlock");
        usePos = byType(useHit.getType(), blockPos);
        useFace = byName(useHit.getType(), "Direction", "EnumDirection");
        useSpot = byName(useHit.getType(), "Vec3", "Vec3D");
        spotXyz = fields(useSpot.getType(), double.class, 3);

        List<Field> numbers = fields(click, int.class, 2);
        clickSlot = numbers.size() >= 4 ? numbers.get(2) : fields(click, short.class, 1).get(0);
        clickButton = numbers.size() >= 4 ? numbers.get(3) : fields(click, byte.class, 1).get(0);

        commandAction = enumField(command, 3);

        Field vector = null;
        List<Field> xyz = List.of();
        if (velocityInts.size() < 4) {
            vector = byName(velocity, "Vec3", "Vec3D");
            xyz = fields(vector.getType(), double.class, 3);
        }
        velocityVector = vector;
        vectorXyz = xyz;
        bundled = bundle == null ? null : byType(bundle, Iterable.class);
        newPing = ping.getConstructor(int.class);
        try {
            for (Constructor<?> c : passengers.getDeclaredConstructors()) {
                if (c.getParameterCount() == 1 && c.getParameterTypes()[0].getSimpleName().equals("Entity")) newPassengers = c;
            }
            newPassengers.setAccessible(true);
            vehicleId = fields(passengers, int.class, 1).get(0);
            riderIds = fields(passengers, int[].class, 1).get(0);
        } catch (RuntimeException ex) {
            newPassengers = null;
        }
    }

    public boolean hasTickEnd() {
        return tickEnd != null;
    }

    public boolean canMount() {
        return newPassengers != null;
    }

    public boolean reappeared(Player viewer, int entity) {
        java.util.Set<Integer> ids = fresh.get(viewer.getUniqueId());
        return ids != null && ids.remove(entity);
    }

    public void forget(java.util.UUID viewer) {
        fresh.remove(viewer);
    }

    private void appeared(PlayerData viewer, int entity) {
        fresh.computeIfAbsent(viewer.player.getUniqueId(), id -> java.util.concurrent.ConcurrentHashMap.newKeySet()).add(entity);
    }

    private void watchMounts(PlayerData viewer, Object packet) throws IllegalAccessException {
        for (int i = 0; i < spawns.size(); i++) {
            if (!spawns.get(i).isInstance(packet)) continue;
            int id = spawnIds.get(i).getInt(packet);
            if (still.contains(id) || fake.bodies.contains(id)) appeared(viewer, id);
            return;
        }
        if (respawn != null && respawn.isInstance(packet)) {
            appeared(viewer, viewer.entityId);
        } else if (newPassengers != null && passengers.isInstance(packet)) {
            int[] riders = (int[]) riderIds.get(packet);
            if (fake.bodies.contains(vehicleId.getInt(packet)) && (riders.length != 1 || !still.contains(riders[0]))) appeared(viewer, vehicleId.getInt(packet));
        }
    }

    public void mount(Player viewer, int vehicle, int rider) {
        if (newPassengers == null) return;
        try {
            Object packet = newPassengers.newInstance(viewer.getClass().getMethod("getHandle").invoke(viewer));
            vehicleId.setInt(packet, vehicle);
            riderIds.set(packet, new int[]{rider});
            channel(viewer).writeAndFlush(packet);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            newPassengers = null;
            still.clear();
            log.log(Level.WARNING, "Метки над никами не прикрепляются к игроку", ex);
        }
    }

    private boolean ownMove(Object packet) throws IllegalAccessException {
        if (still.isEmpty()) return false;
        for (int i = 0; i < entityMoves.size(); i++) {
            if (entityMoves.get(i).isInstance(packet)) return still.contains(entityMoveIds.get(i).getInt(packet));
        }
        return false;
    }

    public void inject(PlayerData data) throws ReflectiveOperationException {
        data.channel = channel(data.player);
        ChannelPipeline pipeline = data.channel.pipeline();
        if (pipeline.get(NAME) != null) pipeline.remove(NAME);
        data.tap = new Tap(data);
        pipeline.addBefore("packet_handler", NAME, data.tap);
    }

    public static void eject(PlayerData data) {
        Channel channel = data.channel;
        if (channel == null) return;
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().context(data.tap) != null) channel.pipeline().remove(data.tap);
        });
    }

    public static boolean listening(PlayerData data) {
        return !data.channel.isActive() || data.channel.pipeline().context(data.tap) != null;
    }

    public void ping(PlayerData data, int tick) throws ReflectiveOperationException {
        data.sentTick = tick;
        if (data.channel.isActive()) data.channel.writeAndFlush(newPing.newInstance(
                data.shortPing() ? -1 - (tick & SHORT_MASK) : PING_MARK | (tick & PING_MASK)));
    }

    private static Channel channel(Player player) throws ReflectiveOperationException {
        Object handle = player.getClass().getMethod("getHandle").invoke(player);
        Object listener = byName(handle.getClass(), "ServerGamePacketListenerImpl", "PlayerConnection").get(handle);
        Object connection = byName(listener.getClass(), "Connection", "NetworkManager").get(listener);
        return (Channel) byType(connection.getClass(), Channel.class).get(connection);
    }

    private final class Tap extends ChannelDuplexHandler {
        private final PlayerData data;
        private int lastPing;
        private final java.util.Set<Integer> drops = new java.util.HashSet<>();

        public Tap(PlayerData data) {
            this.data = data;
        }

        @Override
        public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
            try {
                Ev event = incoming(message);
                if (pong.isInstance(message)) event = pong(pongId.getInt(message));
                if (event != null) data.push(event);
            } catch (Throwable ex) {
                fail(ex);
            }
            super.channelRead(ctx, message);
        }

        @Override
        public void write(ChannelHandlerContext ctx, Object message, ChannelPromise promise) throws Exception {
            try {
                if (ownMove(message)) {
                    promise.trySuccess();
                    return;
                }
                outgoing(message);
                message = fake.disguise(message, data.entityId, data.fooled, drops);
            } catch (Throwable ex) {
                fail(ex);
            }
            super.write(ctx, message, promise);
        }

        private Ev pong(int id) {
            if (!data.shortPing()) return (id & ~PING_MASK) == PING_MARK ? new Ev.Pong(id & PING_MASK, System.nanoTime()) : null;
            return isShort(id) ? new Ev.Pong(lastPing - (lastPing - (-1 - id) & SHORT_MASK), System.nanoTime()) : null;
        }

        private static boolean isShort(int id) {
            return id < 0 && id >= -1 - SHORT_MASK;
        }

        private void outgoing(Object packet) throws ReflectiveOperationException {
            if (!still.isEmpty()) watchMounts(data, packet);
            if (ping.isInstance(packet)) {
                int id = pingId.getInt(packet);
                if (!data.shortPing()) {
                    if ((id & ~PING_MASK) == PING_MARK) lastPing = id & PING_MASK;
                } else if (isShort(id)) {
                    int now = data.sentTick;
                    lastPing = now - (now - (-1 - id) & SHORT_MASK);
                }
            } else if (teleport.isInstance(packet)) {
                data.push(new Ev.TeleportSent());
            } else if (explosion.isInstance(packet)) {
                data.push(new Ev.Velocity(lastPing, 0, 0, 0, true));
            } else if (velocity.isInstance(packet)) {
                if (velocityInts.get(0).getInt(packet) != data.entityId) return;
                double[] v = new double[3];
                for (int i = 0; i < 3; i++) {
                    v[i] = velocityVector == null ? velocityInts.get(i + 1).getInt(packet) / 8000.0
                            : vectorXyz.get(i).getDouble(velocityVector.get(packet));
                }
                data.push(new Ev.Velocity(lastPing, v[0], v[1], v[2], false));
            } else if (bundle != null && bundle.isInstance(packet)) {
                for (Object inner : (Iterable<?>) bundled.get(packet)) outgoing(inner);
            }
        }
    }

    private Ev incoming(Object packet) throws ReflectiveOperationException {
        if (move.isInstance(packet)) {
            int flags = moveFlags.size();
            return new Ev.Move(System.nanoTime(), moveFlags.get(flags - 2).getBoolean(packet),
                    movePos.get(0).getDouble(packet), movePos.get(1).getDouble(packet), movePos.get(2).getDouble(packet),
                    moveFlags.get(flags - 1).getBoolean(packet),
                    moveRot.get(0).getFloat(packet), moveRot.get(1).getFloat(packet),
                    moveFlags.get(0).getBoolean(packet));
        }
        if (tickEnd != null && tickEnd.isInstance(packet)) return new Ev.TickEnd(System.nanoTime());
        if (attack != null && attack.isInstance(packet)) return new Ev.Attack(attackId.getInt(packet), System.nanoTime());
        if (interact.isInstance(packet)) {
            return interactAction != null && interactAction.get(packet) == attackAction
                    ? new Ev.Attack(interactId.getInt(packet), System.nanoTime()) : null;
        }
        if (swing.isInstance(packet)) return new Ev.Swing();
        if (teleportAck.isInstance(packet)) return new Ev.TeleportAck();
        if (dig.isInstance(packet)) {
            int ordinal = ((Enum<?>) digAction.get(packet)).ordinal();
            if (ordinal == 6) return new Ev.SwapHands();
            if (ordinal == 5) return new Ev.Release(System.nanoTime());
            if (ordinal > 2) return null;
            Object pos = digPos.get(packet);
            return new Ev.Dig(Ev.Dig.Action.values()[ordinal], blockXyz.get(0).getInt(pos),
                    blockXyz.get(1).getInt(pos), blockXyz.get(2).getInt(pos));
        }
        if (held.isInstance(packet)) return new Ev.Held();
        if (use.isInstance(packet)) return new Ev.Use();
        if (command.isInstance(packet)) {
            Enum<?> action = (Enum<?>) commandAction.get(packet);
            int count = commandAction.getType().getEnumConstants().length;
            int sprint = count >= 9 ? 3 : 1;
            if (action.ordinal() == sprint || action.ordinal() == sprint + 1) return new Ev.Sprint(action.ordinal() == sprint);
            return action.ordinal() == count - 1 ? new Ev.Glide() : null;
        }
        if (click.isInstance(packet)) {
            return new Ev.Click(((Number) clickSlot.get(packet)).intValue(), ((Number) clickButton.get(packet)).intValue());
        }
        if (useOn.isInstance(packet)) {
            Object hit = useHit.get(packet);
            Object pos = usePos.get(hit), spot = useSpot.get(hit);
            int x = blockXyz.get(0).getInt(pos), y = blockXyz.get(1).getInt(pos), z = blockXyz.get(2).getInt(pos);
            return new Ev.Place(x, y, z, ((Enum<?>) useFace.get(hit)).ordinal(), spotXyz.get(0).getDouble(spot) - x,
                    spotXyz.get(1).getDouble(spot) - y, spotXyz.get(2).getDouble(spot) - z);
        }
        return null;
    }

    private void fail(Throwable ex) {
        if (failed) return;
        failed = true;
        log.log(Level.WARNING, "Пакет не разобран, часть проверок может не работать", ex);
    }

    private static Class<?> find(String... names) {
        for (String name : names) {
            try {
                return Class.forName("net.minecraft.network.protocol." + name);
            } catch (ClassNotFoundException ignored) {
            }
        }
        return null;
    }

    private static Class<?> need(String... names) {
        Class<?> found = find(names);
        if (found == null) throw new IllegalStateException("нет пакета " + names[0]);
        return found;
    }

    private static List<Field> fields(Class<?> owner, Class<?> type, int atLeast) {
        List<Field> out = new ArrayList<>();
        for (Field field : owner.getDeclaredFields()) {
            if (field.getType() != type || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            out.add(field);
        }
        if (out.size() < atLeast) throw new IllegalStateException("нет полей " + type + " в " + owner.getName());
        return out;
    }

    private static Field byType(Class<?> owner, Class<?> type) throws NoSuchFieldException {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (field.getType() == type && !Modifier.isStatic(field.getModifiers())) {
                    field.setAccessible(true);
                    return field;
                }
            }
        }
        throw new NoSuchFieldException(type.getSimpleName() + " в " + owner.getName());
    }

    private static Field byName(Class<?> owner, String... typeNames) throws NoSuchFieldException {
        for (Class<?> c = owner; c != null; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || !List.of(typeNames).contains(field.getType().getSimpleName())) continue;
                field.setAccessible(true);
                return field;
            }
        }
        throw new NoSuchFieldException(typeNames[0] + " в " + owner.getName());
    }

    private static Field enumField(Class<?> owner, int atLeast) throws NoSuchFieldException {
        for (Field field : owner.getDeclaredFields()) {
            Class<?> type = field.getType();
            if (type.isEnum() && type.getEnclosingClass() == owner && type.getEnumConstants().length >= atLeast) {
                field.setAccessible(true);
                return field;
            }
        }
        throw new NoSuchFieldException("действие в " + owner.getName());
    }
}
