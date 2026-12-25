package ru.privatenull.pndetector.net;

import io.netty.channel.Channel;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class FakePlayers {
    private static final String NMS = "net.minecraft.", GAME = NMS + "network.protocol.game.";
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};

    private final Logger log;
    private volatile boolean works;
    public final Set<Integer> bodies = ConcurrentHashMap.newKeySet();

    private Constructor<?> add, move, data, equipment, remove, hurt, info, entry, infoRemove, value, bundle, pair, profile;
    private Method nmsItem, bukkitItem, nmsSlot, first, second, dataId, dataItems, valueId, valueGet, valueSerializer, gearId, gearItems, parts;
    private Object playerType, noMotion, survival;
    private Object[] actions;
    private final List<Object[]> looks = new ArrayList<>();
    private int healthId, groundId;
    private Object itemSerializer, itemType;
    private Method addedType, addedId, removedIds;
    private Class<?> respawn;
    private ItemMask mask;
    private Constructor<?> head, animate;
    private Field headId, animateId;
    private Object[] poses;
    public volatile boolean fakeHealth = true, fakeItems = true;
    private Object healthSerializer;

    public FakePlayers(Logger log) {
        this.log = log;
        try {
            find();
            works = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            log.info("Приманки для киллауры на этой версии сервера недоступны (нужна 1.20.5 или новее)");
        }
    }

    public boolean works() {
        return works;
    }

    private void find() throws ReflectiveOperationException {
        Class<?> type = Class.forName(NMS + "world.entity.EntityType"), vec = Class.forName(NMS + "world.phys.Vec3");
        playerType = type.getField("PLAYER").get(null);
        noMotion = vec.getField("ZERO").get(null);
        add = Class.forName(GAME + "ClientboundAddEntityPacket").getConstructor(int.class, UUID.class, double.class, double.class,
                double.class, float.class, float.class, type, int.class, vec, double.class);
        move = Class.forName(GAME + "ClientboundMoveEntityPacket$PosRot").getConstructor(int.class, short.class, short.class,
                short.class, byte.class, byte.class, boolean.class);
        remove = Class.forName(GAME + "ClientboundRemoveEntitiesPacket").getConstructor(int[].class);
        hurt = Class.forName(GAME + "ClientboundHurtAnimationPacket").getConstructor(int.class, float.class);

        Class<?> dataPacket = Class.forName(GAME + "ClientboundSetEntityDataPacket");
        data = dataPacket.getConstructor(int.class, List.class);
        dataId = dataPacket.getMethod("id");
        dataItems = dataPacket.getMethod("packedItems");
        Class<?> dataValue = Class.forName(NMS + "network.syncher.SynchedEntityData$DataValue");
        Class<?> serializer = Class.forName(NMS + "network.syncher.EntityDataSerializer");
        value = dataValue.getConstructor(int.class, serializer, Object.class);
        valueId = dataValue.getMethod("id");
        valueGet = dataValue.getMethod("value");
        valueSerializer = dataValue.getMethod("serializer");
        look(NMS + "world.entity.Entity", "DATA_SHARED_FLAGS_ID", (byte) 0);
        look(NMS + "world.entity.Entity", "DATA_AIR_SUPPLY_ID", 300);
        Object[] health = look(NMS + "world.entity.LivingEntity", "DATA_HEALTH_ID", 20f);
        healthId = (int) health[0];
        healthSerializer = health[1];
        look(playerFields("DATA_PLAYER_ABSORPTION_ID"), "DATA_PLAYER_ABSORPTION_ID", 0f);
        look(playerFields("DATA_PLAYER_MODE_CUSTOMISATION"), "DATA_PLAYER_MODE_CUSTOMISATION", (byte) 0x7F);

        Class<?> gear = Class.forName(GAME + "ClientboundSetEquipmentPacket");
        equipment = gear.getConstructor(int.class, List.class);
        gearId = gear.getMethod("getEntity");
        gearItems = gear.getMethod("getSlots");
        Class<?> pairs = Class.forName("com.mojang.datafixers.util.Pair");
        pair = pairs.getConstructor(Object.class, Object.class);
        first = pairs.getMethod("getFirst");
        second = pairs.getMethod("getSecond");
        String craft = org.bukkit.Bukkit.getServer().getClass().getPackageName();
        Class<?> items = Class.forName(craft + ".inventory.CraftItemStack");
        nmsItem = items.getMethod("asNMSCopy", ItemStack.class);
        bukkitItem = items.getMethod("asBukkitCopy", Class.forName(NMS + "world.item.ItemStack"));
        nmsSlot = Class.forName(craft + ".CraftEquipmentSlot").getMethod("getNMS", EquipmentSlot.class);

        Class<?> infoPacket = Class.forName(GAME + "ClientboundPlayerInfoUpdatePacket");
        entry = canonical(Class.forName(GAME + "ClientboundPlayerInfoUpdatePacket$Entry"));
        info = infoPacket.getConstructor(EnumSet.class, List.class);
        Class<?> action = Class.forName(GAME + "ClientboundPlayerInfoUpdatePacket$Action");
        actions = new Object[]{constant(action, "ADD_PLAYER"), constant(action, "UPDATE_LISTED"), constant(action, "UPDATE_LATENCY"),
                constant(action, "UPDATE_GAME_MODE")};
        infoRemove = Class.forName(GAME + "ClientboundPlayerInfoRemovePacket").getConstructor(List.class);
        survival = constant(Class.forName(NMS + "world.level.GameType"), "SURVIVAL");
        profile = Class.forName("com.mojang.authlib.GameProfile").getConstructor(UUID.class, String.class);

        Class<?> bundles = Class.forName(GAME + "ClientboundBundlePacket");
        bundle = bundles.getConstructor(Iterable.class);
        parts = bundles.getMethod("subPackets");
        findItems();
        findMotions();
    }

    private void findMotions() {
        try {
            Class<?> entity = Class.forName(NMS + "world.entity.Entity");
            Constructor<?> turn = Class.forName(GAME + "ClientboundRotateHeadPacket").getConstructor(entity, byte.class);
            headId = turn.getDeclaringClass().getDeclaredField("entityId");
            headId.setAccessible(true);
            Constructor<?> wave = Class.forName(GAME + "ClientboundAnimatePacket").getConstructor(entity, int.class);
            animateId = wave.getDeclaringClass().getDeclaredField("id");
            animateId.setAccessible(true);
            poses = look(NMS + "world.entity.Entity", "DATA_POSE", constant(Class.forName(NMS + "world.entity.Pose"), "STANDING"));
            head = turn;
            animate = wave;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            log.info("Призраки в повторах будут без поворота головы и взмахов: " + ex.getMessage());
        }
    }

    private void findItems() throws ReflectiveOperationException {
        mask = new ItemMask();
        Field field = Class.forName(NMS + "world.entity.item.ItemEntity").getDeclaredField("DATA_ITEM");
        field.setAccessible(true);
        Object accessor = field.get(null);
        groundId = (int) accessor.getClass().getMethod("id").invoke(accessor);
        itemSerializer = accessor.getClass().getMethod("serializer").invoke(accessor);
        itemType = Class.forName(NMS + "world.entity.EntityType").getField("ITEM").get(null);
        addedType = add.getDeclaringClass().getMethod("getType");
        addedId = add.getDeclaringClass().getMethod("getId");
        removedIds = remove.getDeclaringClass().getMethod("getEntityIds");
        respawn = Class.forName(GAME + "ClientboundRespawnPacket");
    }

    private static String playerFields(String field) throws ClassNotFoundException {
        for (String name : new String[]{"world.entity.player.Player", "world.entity.Avatar"}) {
            try {
                Class.forName(NMS + name).getDeclaredField(field);
                return NMS + name;
            } catch (ClassNotFoundException | NoSuchFieldException ignored) {
            }
        }
        throw new ClassNotFoundException(field);
    }

    private Object[] look(String owner, String name, Object shown) throws ReflectiveOperationException {
        Field field = Class.forName(owner).getDeclaredField(name);
        field.setAccessible(true);
        Object accessor = field.get(null);
        Object[] look = {accessor.getClass().getMethod("id").invoke(accessor), accessor.getClass().getMethod("serializer").invoke(accessor), shown};
        looks.add(look);
        return look;
    }

    private static Constructor<?> canonical(Class<?> record) throws NoSuchMethodException {
        Class<?>[] types = java.util.Arrays.stream(record.getRecordComponents()).map(RecordComponent::getType).toArray(Class<?>[]::new);
        return record.getConstructor(types);
    }

    private static Object constant(Class<?> type, String name) {
        for (Object value : type.getEnumConstants()) if (((Enum<?>) value).name().equals(name)) return value;
        throw new IllegalStateException(name);
    }

    public void profile(Channel to, UUID id, String name, boolean listed) {
        send(to, () -> {
            RecordComponent[] fields = entry.getDeclaringClass().getRecordComponents();
            Object[] args = new Object[fields.length];
            for (int i = 0; i < fields.length; i++) {
                args[i] = switch (fields[i].getName()) {
                    case "profileId" -> id;
                    case "profile" -> profile.newInstance(id, name);
                    case "listed" -> listed;
                    case "latency" -> ThreadLocalRandom.current().nextInt(25, 95);
                    case "gameMode" -> survival;
                    default -> fields[i].getType() == boolean.class ? (Object) true : fields[i].getType() == int.class ? (Object) 0 : null;
                };
            }
            return info.newInstance(actionSet(), List.of(entry.newInstance(args)));
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private EnumSet<?> actionSet() {
        EnumSet set = EnumSet.noneOf(((Enum) actions[0]).getDeclaringClass());
        Collections.addAll(set, actions);
        return set;
    }

    public void forget(Channel to, UUID id) {
        send(to, () -> infoRemove.newInstance(List.of(id)));
    }

    public void spawn(Channel to, int entity, UUID id, double x, double y, double z, float yaw, boolean hidden, Player dressed) {
        ItemStack[] gear = new ItemStack[SLOTS.length];
        for (int i = 0; i < SLOTS.length; i++) gear[i] = dressed.getInventory().getItem(SLOTS[i]);
        spawn(to, entity, id, x, y, z, yaw, hidden, true, gear);
    }

    public void spawn(Channel to, int entity, UUID id, double x, double y, double z, float yaw, ItemStack[] gear) {
        spawn(to, entity, id, x, y, z, yaw, false, false, gear);
    }

    private void spawn(Channel to, int entity, UUID id, double x, double y, double z, float yaw, boolean hidden, boolean masked, ItemStack[] gear) {
        send(to, () -> add.newInstance(entity, id, x, y, z, 0f, yaw, playerType, 0, noMotion, (double) yaw));
        send(to, () -> {
            List<Object> values = new ArrayList<>();
            for (Object[] look : looks) {
                Object shown = (int) look[0] == healthId ? (Object) (3f + ThreadLocalRandom.current().nextInt(6)) : look[2];
                if (hidden && (int) look[0] == 0) shown = (byte) 2;
                values.add(value.newInstance(look[0], look[1], shown));
            }
            return data.newInstance(entity, values);
        });
        send(to, () -> {
            List<Object> items = new ArrayList<>();
            for (int i = 0; i < SLOTS.length; i++) {
                EquipmentSlot slot = SLOTS[i];
                ItemStack item = gear[i];
                Object worn = nmsItem.invoke(null, item == null ? new ItemStack(Material.AIR) : item);
                items.add(pair.newInstance(nmsSlot.invoke(null, slot), masked && fakeItems ? mask.mask(worn, false) : worn));
            }
            return equipment.newInstance(entity, items);
        });
    }

    public void move(Channel to, int entity, long dx, long dy, long dz, float yaw) {
        move(to, entity, dx, dy, dz, yaw, 0);
    }

    public void move(Channel to, int entity, long dx, long dy, long dz, float yaw, float pitch) {
        send(to, () -> move.newInstance(entity, (short) dx, (short) dy, (short) dz, angle(yaw), angle(pitch), false));
    }

    private static byte angle(float degrees) {
        return (byte) Math.floor(degrees * 256 / 360);
    }

    public void head(Channel to, Player any, int entity, float yaw) {
        if (head != null) send(to, () -> renumber(head.newInstance(handle(any), angle(yaw)), headId, entity));
    }

    public void swing(Channel to, Player any, int entity) {
        if (animate != null) send(to, () -> renumber(animate.newInstance(handle(any), 0), animateId, entity));
    }

    public void pose(Channel to, int entity, String name) {
        if (poses == null) return;
        send(to, () -> data.newInstance(entity, List.of(
                value.newInstance(0, looks.get(0)[1], (byte) (name.equals("CROUCHING") ? 2 : name.equals("FALL_FLYING") ? 0x80 : name.equals("SWIMMING") ? 0x10 : 0)),
                value.newInstance(poses[0], poses[1], constant(poses[2].getClass(), name)))));
    }

    public void wear(Channel to, int entity, int slot, ItemStack item) {
        send(to, () -> equipment.newInstance(entity, List.of(pair.newInstance(nmsSlot.invoke(null, SLOTS[slot]),
                nmsItem.invoke(null, item == null ? new ItemStack(Material.AIR) : item)))));
    }

    private static Object handle(Player player) throws ReflectiveOperationException {
        return player.getClass().getMethod("getHandle").invoke(player);
    }

    private static Object renumber(Object packet, Field id, int entity) throws IllegalAccessException {
        id.setInt(packet, entity);
        return packet;
    }

    public void hurt(Channel to, int entity) {
        send(to, () -> hurt.newInstance(entity, ThreadLocalRandom.current().nextFloat() * 360));
    }

    public void remove(Channel to, int entity) {
        send(to, () -> remove.newInstance((Object) new int[]{entity}));
    }

    private interface Packet {
        Object make() throws ReflectiveOperationException;
    }

    private void send(Channel to, Packet packet) {
        if (!works || to == null || !to.isActive()) return;
        try {
            to.writeAndFlush(packet.make());
        } catch (ReflectiveOperationException | RuntimeException ex) {
            broken(ex);
        }
    }

    private void broken(Throwable ex) {
        if (!works) return;
        works = false;
        log.log(Level.WARNING, "Приманки для киллауры отключены: сервер не принял пакет", ex);
    }

    public Object disguise(Object packet, int self, boolean fooled, Set<Integer> drops) {
        if (!works || !fakeHealth && !fakeItems && !fooled) return packet;
        try {
            if (parts.getDeclaringClass().isInstance(packet) || bundle.getDeclaringClass().isInstance(packet)) {
                List<Object> inside = new ArrayList<>();
                boolean changed = false;
                for (Object part : (Iterable<?>) parts.invoke(packet)) {
                    Object other = disguise(part, self, fooled, drops);
                    changed |= other != part;
                    inside.add(other);
                }
                return changed ? bundle.newInstance(inside) : packet;
            }
            if (data.getDeclaringClass().isInstance(packet)) {
                int id = (int) dataId.invoke(packet);
                if (drops.contains(id)) return ground(packet, id, fooled);
                return !fakeHealth || id == self || !bodies.contains(id) ? packet : health(packet, id);
            }
            if (equipment.getDeclaringClass().isInstance(packet)) {
                int id = (int) gearId.invoke(packet);
                return id == self || !bodies.contains(id) ? packet : gear(packet, id, fooled);
            }
            if (add.getDeclaringClass().isInstance(packet)) {
                if (addedType.invoke(packet) == itemType) drops.add((int) addedId.invoke(packet));
            } else if (remove.getDeclaringClass().isInstance(packet)) {
                if (!drops.isEmpty()) for (Object id : (Iterable<?>) removedIds.invoke(packet)) drops.remove(id);
            } else if (respawn.isInstance(packet)) {
                drops.clear();
            }
        } catch (ReflectiveOperationException | RuntimeException ex) {
            broken(ex);
        }
        return packet;
    }

    private Object health(Object packet, int id) throws ReflectiveOperationException {
        List<?> items = (List<?>) dataItems.invoke(packet);
        List<Object> out = null;
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            if ((int) valueId.invoke(item) != healthId || !(valueGet.invoke(item) instanceof Float hp) || hp <= 0) continue;
            if (out == null) out = new ArrayList<>(items);
            out.set(i, value.newInstance(healthId, healthSerializer, 2f + ThreadLocalRandom.current().nextInt(19)));
        }
        return out == null ? packet : data.newInstance(id, out);
    }

    private static final Map<String, String> OTHER = Map.of("DIAMOND", "NETHERITE", "NETHERITE", "LEATHER", "IRON", "DIAMOND",
            "LEATHER", "NETHERITE", "GOLDEN", "DIAMOND", "CHAINMAIL", "NETHERITE");

    private Object ground(Object packet, int id, boolean fooled) throws ReflectiveOperationException {
        if (!fakeItems) return packet;
        List<?> items = (List<?>) dataItems.invoke(packet);
        List<Object> out = null;
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            if ((int) valueId.invoke(item) != groundId || valueSerializer.invoke(item) != itemSerializer) continue;
            if (out == null) out = new ArrayList<>(items);
            Object shown = fooled ? nmsItem.invoke(null, ItemMask.other(id)) : mask.mask(valueGet.invoke(item), true);
            out.set(i, value.newInstance(groundId, itemSerializer, shown));
        }
        return out == null ? packet : data.newInstance(id, out);
    }

    private Object gear(Object packet, int id, boolean fooled) throws ReflectiveOperationException {
        Object shown = fooled ? armor(packet, id) : packet;
        if (!fakeItems) return shown;
        List<Object> out = new ArrayList<>();
        for (Object item : (List<?>) gearItems.invoke(shown)) {
            out.add(pair.newInstance(first.invoke(item), mask.mask(second.invoke(item), false)));
        }
        return equipment.newInstance(id, out);
    }

    private Object armor(Object packet, int id) throws ReflectiveOperationException {
        List<Object> out = new ArrayList<>();
        boolean changed = false;
        for (Object item : (List<?>) gearItems.invoke(packet)) {
            ItemStack real = (ItemStack) bukkitItem.invoke(null, second.invoke(item));
            String name = real.getType().name(), other = OTHER.get(name.split("_")[0]);
            Material shown = other == null || !name.matches(".*_(HELMET|CHESTPLATE|LEGGINGS|BOOTS)") ? null
                    : Material.getMaterial(other + name.substring(name.lastIndexOf('_')));
            if (shown == null) {
                out.add(item);
                continue;
            }
            changed = true;
            out.add(pair.newInstance(first.invoke(item), nmsItem.invoke(null, new ItemStack(shown))));
        }
        return changed ? equipment.newInstance(id, out) : packet;
    }
}
