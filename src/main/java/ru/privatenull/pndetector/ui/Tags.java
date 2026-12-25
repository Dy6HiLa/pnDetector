package ru.privatenull.pndetector.ui;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.Compat;
import ru.privatenull.pndetector.core.PlayerData;
import ru.privatenull.pndetector.net.PacketTap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.AreaEffectCloud;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.util.Transformation;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class Tags {
    private static final boolean HAS_DISPLAY = exists("org.bukkit.entity.TextDisplay");
    private static final boolean HAS_HIDDEN = method(Entity.class, "setVisibleByDefault", boolean.class);

    private final PnDetector ac;
    private final PacketTap tap;
    private final Map<UUID, Tag> tags = new HashMap<>();
    private final Set<UUID> off = new HashSet<>();

    private static final class Rig {
        public final boolean modern;
        public final List<Entity> chain = new ArrayList<>();
        public final Map<UUID, Integer> viewers = new HashMap<>();
        public String shown = "";
        public double lift;

        public Rig(boolean modern) {
            this.modern = modern;
        }
    }

    private static final class Tag {
        public final Rig modern = new Rig(true), old = new Rig(false);
        public Rig own;
    }

    public Tags(PnDetector ac, PacketTap tap) {
        this.ac = ac;
        this.tap = tap;
    }

    public void show(Player staff, boolean on) {
        if (on) off.remove(staff.getUniqueId());
        else off.add(staff.getUniqueId());
    }

    public Set<UUID> hidden() {
        return off;
    }

    public boolean shown(Player staff) {
        return !off.contains(staff.getUniqueId());
    }

    public void tick() {
        Set<Player> modern = new HashSet<>(), old = new HashSet<>();
        if (ac.getConfig().getBoolean("tags.enabled", true)) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (ac.notified(player) && shown(player)) (seesDisplays(player) ? modern : old).add(player);
            }
        }
        boolean nobody = modern.isEmpty() && old.isEmpty();
        for (Iterator<Map.Entry<UUID, Tag>> it = tags.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Tag> entry = it.next();
            Player owner = Bukkit.getPlayer(entry.getKey());
            if (!nobody && owner != null && visible(owner)) continue;
            remove(entry.getValue());
            it.remove();
        }
        if (nobody) return;
        if (self().equals("actionbar")) {
            for (Player player : modern) own(player);
            for (Player player : old) own(player);
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (ac.data(player) == null || !visible(player)) continue;
            Tag tag = tags.computeIfAbsent(player.getUniqueId(), id -> new Tag());
            update(player, tag.modern, viewers(player, modern), lift(player));
            update(player, tag.old, viewers(player, old), 0);
            boolean mine = self().equals("tag") && (modern.contains(player) || old.contains(player));
            if (!mine) {
                if (tag.own != null) remove(tag.own);
                tag.own = null;
            } else {
                if (tag.own == null) tag.own = new Rig(seesDisplays(player));
                update(player, tag.own, Set.of(player), tag.own.modern ? 0.35 + lift(player) : 0.5);
            }
        }
    }

    private String self() {
        return ac.getConfig().getString("tags.self", "tag").toLowerCase(Locale.ROOT);
    }

    private void own(Player player) {
        PlayerData data = ac.data(player);
        if (data == null || ac.tick() % 5 != 0 || data.actions.hits().isEmpty() || data.actions.sinceHit() > 100) return;
        List<Double> hits = data.actions.hits();
        double average = data.actions.average();
        Component line = Component.text("Удар ", NamedTextColor.GRAY).append(brief(hits.get(hits.size() - 1)))
                .append(Component.text("  Среднее ", NamedTextColor.GRAY)).append(brief(average));
        if (ac.getConfig().getBoolean("tags.percent", true)) {
            int percent = ac.percent(player);
            line = line.append(Component.text("  Подозрение ", NamedTextColor.GRAY))
                    .append(Component.text(percent + "%", Messages.danger(percent / 100.0)));
        }
        player.sendActionBar(line);
    }

    private static Component brief(double value) {
        return Component.text(String.format(Locale.ROOT, "%.2f", value), Messages.danger(value));
    }

    private static double lift(Player player) {
        return switch (player.getPose().name()) {
            case "SNEAKING", "CROUCHING" -> 0.3;
            case "FALL_FLYING", "SWIMMING", "SPIN_ATTACK" -> 0.7;
            default -> 0;
        };
    }

    private static boolean visible(Player player) {
        return !player.isDead() && player.getGameMode() != GameMode.SPECTATOR;
    }

    private boolean seesDisplays(Player viewer) {
        PlayerData data = ac.data(viewer);
        return HAS_DISPLAY && (data == null ? Compat.protocol(viewer) : data.protocol) >= PlayerData.V1_20_2;
    }

    private static Set<Player> viewers(Player player, Set<Player> staff) {
        Set<Player> out = new HashSet<>();
        for (Player viewer : staff) if (viewer != player && viewer.canSee(player)) out.add(viewer);
        return out;
    }

    private void update(Player player, Rig rig, Set<Player> viewers, double lift) {
        if (viewers.isEmpty()) {
            remove(rig);
            return;
        }
        if (rig.modern && lift != rig.lift && !rig.chain.isEmpty()) Modern.lift(rig.chain.get(1), lift);
        boolean fresh = rig.chain.isEmpty();
        rig.lift = lift;
        Location at = player.getLocation().add(0, player.getHeight() + 0.5, 0);
        at.setYaw(0);
        at.setPitch(0);
        if (rig.chain.isEmpty() || rig.chain.stream().anyMatch(e -> !e.isValid() || e.getWorld() != at.getWorld())) {
            remove(rig);
            build(rig, at, viewers);
            fresh = true;
        } else if (!tap.canMount() || rig.chain.get(0).getLocation().distanceSquared(at) > 9) {
            for (Entity part : rig.chain) part.teleport(at);
        }

        if (fresh && rig.modern) Modern.lift(rig.chain.get(1), lift);
        for (Player other : Bukkit.getOnlinePlayers()) {
            UUID id = other.getUniqueId();
            if (viewers.contains(other)) {
                if (rig.viewers.putIfAbsent(id, ac.tick()) == null) rig.chain.forEach(part -> other.showEntity(ac, part));
                boolean again = ac.tick() - rig.viewers.get(id) == 3 || tap.reappeared(other, player.getEntityId());
                for (Entity part : rig.chain) again |= tap.reappeared(other, part.getEntityId());
                if (again) mount(other, player, rig);
            } else if (rig.viewers.remove(id) != null || !HAS_HIDDEN) {
                rig.chain.forEach(part -> other.hideEntity(ac, part));
            }
        }
        rig.viewers.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
        text(player, rig);
    }

    private void mount(Player viewer, Player owner, Rig rig) {
        int vehicle = owner.getEntityId();
        for (Entity part : rig.chain) {
            tap.mount(viewer, vehicle, part.getEntityId());
            vehicle = part.getEntityId();
        }
    }

    private void build(Rig rig, Location at, Set<Player> viewers) {
        List<Class<? extends Entity>> types = new ArrayList<>(rig.modern ? List.of(AreaEffectCloud.class, Modern.type())
                : List.of(AreaEffectCloud.class, AreaEffectCloud.class, AreaEffectCloud.class, ArmorStand.class));
        if (!rig.modern && rig.lift > 0) types.add(0, AreaEffectCloud.class);
        for (Class<? extends Entity> type : types) {
            rig.chain.add(spawn(at, type, entity -> {
                if (tap.canMount()) tap.still.add(entity.getEntityId());
                prepare(entity, viewers);
            }));
        }
    }

    private void text(Player player, Rig rig) {
        if (!rig.shown.isEmpty() && ac.tick() % 4 != 0) return;
        Component hits = hits(player), average = average(player);
        boolean empty = ac.data(player).actions.hits().isEmpty();
        String key = hits + "|" + average;
        if (key.equals(rig.shown)) return;
        rig.shown = key;
        if (rig.modern) {
            Modern.text(rig.chain.get(1), empty ? average : hits.append(Component.newline()).append(average));
            return;
        }
        int top = rig.chain.size() - 1;
        name(rig.chain.get(top - 2), average);
        if (!empty) name(rig.chain.get(top), hits);
        else rig.chain.get(top).setCustomNameVisible(false);
    }

    private static void name(Entity entity, Component text) {
        entity.customName(text);
        if (!entity.isCustomNameVisible()) entity.setCustomNameVisible(true);
    }

    private Component hits(Player player) {
        List<Double> hits = ac.data(player).actions.hits();
        int count = Math.max(1, Math.min(10, ac.getConfig().getInt("tags.hits", 5)));
        List<Double> last = hits.subList(Math.max(0, hits.size() - count), hits.size());
        Component row = Component.empty();
        for (int i = 0; i < last.size(); i++) {
            if (i > 0) row = row.append(Component.text(" "));
            row = row.append(number(last.get(i)));
        }
        return row;
    }

    private Component average(Player player) {
        double average = ac.data(player).actions.average();
        Component line = Component.text("AVG ", NamedTextColor.GRAY)
                .append(average < 0 ? Component.text("-", NamedTextColor.DARK_GRAY) : number(average));
        if (ac.getConfig().getBoolean("tags.percent", true)) {
            int percent = ac.percent(player);
            line = line.append(Component.text(" | ", NamedTextColor.DARK_GRAY))
                    .append(Component.text(percent + "%", Messages.danger(percent / 100.0)));
        }
        return line;
    }

    private static Component number(double value) {
        return Component.text(String.format(Locale.ROOT, "%.4f", value), Messages.danger(value));
    }

    private void prepare(Entity entity, Set<Player> staff) {
        entity.setPersistent(false);
        if (HAS_HIDDEN) {
            Modern.hide(entity);
        } else {
            for (Player other : Bukkit.getOnlinePlayers()) if (!staff.contains(other)) other.hideEntity(ac, entity);
        }
        entity.setGravity(false);
        if (entity instanceof AreaEffectCloud cloud) {
            cloud.setRadius(0);
            cloud.setRadiusPerTick(0);
            cloud.setRadiusOnUse(0);
            cloud.setWaitTime(0);
            cloud.setDuration(Integer.MAX_VALUE);
        } else if (entity instanceof ArmorStand stand) {
            stand.setMarker(true);
            stand.setInvisible(true);
        } else {
            Modern.setup(entity);
        }
    }

    private static Entity spawn(Location at, Class<? extends Entity> type, Consumer<Entity> setup) {
        for (String name : new String[]{"java.util.function.Consumer", "org.bukkit.util.Consumer"}) {
            try {
                Class<?> consumer = Class.forName(name);
                Method spawn = World.class.getMethod("spawn", Location.class, Class.class, consumer);
                Object callback = Proxy.newProxyInstance(Tags.class.getClassLoader(), new Class<?>[]{consumer}, (self, method, args) -> {
                    if (method.getName().equals("accept")) setup.accept((Entity) args[0]);
                    return null;
                });
                return (Entity) spawn.invoke(at.getWorld(), at, type, callback);
            } catch (ClassNotFoundException | NoSuchMethodException ignored) {
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException("метка не создана", ex);
            }
        }
        throw new IllegalStateException("нет World.spawn с настройкой");
    }

    private void remove(Tag tag) {
        remove(tag.modern);
        remove(tag.old);
        if (tag.own != null) remove(tag.own);
    }

    private void remove(Rig rig) {
        for (Entity part : rig.chain) {
            tap.still.remove(part.getEntityId());
            part.remove();
        }
        rig.chain.clear();
        rig.viewers.clear();
        rig.shown = "";
    }

    public void clear() {
        tags.values().forEach(this::remove);
        tags.clear();
    }

    private static boolean exists(String name) {
        try {
            Class.forName(name, false, Bukkit.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private static boolean method(Class<?> type, String name, Class<?>... args) {
        try {
            type.getMethod(name, args);
            return true;
        } catch (NoSuchMethodException ex) {
            return false;
        }
    }

    private static final class Modern {
        public static Class<? extends Entity> type() {
            return TextDisplay.class;
        }

        public static void setup(Entity entity) {
            TextDisplay display = (TextDisplay) entity;
            display.setBillboard(Display.Billboard.CENTER);
            display.setShadowed(true);
            display.setDefaultBackground(false);
            display.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
            display.setLineWidth(1000);
            lift(entity, 0);
            display.setInterpolationDuration(4);
        }

        public static void lift(Entity entity, double extra) {
            TextDisplay display = (TextDisplay) entity;
            Transformation shape = display.getTransformation();
            shape.getTranslation().set(0, 0.25f + (float) extra, 0);
            display.setInterpolationDelay(0);
            display.setTransformation(shape);
        }

        public static void hide(Entity entity) {
            entity.setVisibleByDefault(false);
        }

        public static void text(Entity entity, Component text) {
            ((TextDisplay) entity).text(text);
        }
    }
}
