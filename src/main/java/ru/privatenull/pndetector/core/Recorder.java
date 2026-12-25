package ru.privatenull.pndetector.core;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import ru.privatenull.pndetector.PnDetector;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class Recorder implements Listener {
    public static final EquipmentSlot[] SLOTS = {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET};
    private static final int BEFORE = 780, AFTER = 400, PAUSE = 600;
    private static final int CALM = 100, LEAD = 100;
    private static final int PER_PLAYER = 5, TOTAL = 60, RADIUS = 16;
    private static final long KEEP = 7 * 86_400_000L;

    public static final class Record {
        public final long time;
        public final UUID suspect;
        public final String check;
        public final int length, begin, actors;
        private final File file;
        private volatile Clip unsaved;

        private Record(Clip clip, File file) {
            this(clip.time, clip.suspect().id, clip.check, clip.length, clip.begin, clip.actors.size(), file);
            unsaved = clip;
        }

        private Record(long time, UUID suspect, String check, int length, int begin, int actors, File file) {
            this.time = time;
            this.suspect = suspect;
            this.check = check;
            this.length = length;
            this.begin = begin;
            this.actors = actors;
            this.file = file;
        }

        public Clip open() throws IOException {
            Clip clip = unsaved;
            if (clip != null) return clip;
            try (DataInputStream in = stream(file)) {
                return Clip.read(in);
            }
        }
    }

    private static DataInputStream stream(File file) throws IOException {
        return new DataInputStream(new BufferedInputStream(new java.util.zip.GZIPInputStream(new FileInputStream(file))));
    }

    private record Pending(PlayerData data, String check, int tick) {}

    private final PnDetector ac;
    private final File folder;
    private final List<Record> clips = new ArrayList<>();
    private final Map<UUID, Pending> pending = new HashMap<>();
    private final Map<UUID, Integer> last = new HashMap<>();

    public Recorder(PnDetector ac) {
        this.ac = ac;
        this.folder = new File(ac.getDataFolder(), "replays");
        load();
    }

    public void caught(PlayerData data, String check) {
        UUID id = data.player.getUniqueId();
        if (!ac.getConfig().getBoolean("replays", true) || pending.containsKey(id)) return;
        Integer before = last.get(id);
        if (before != null && ac.tick() - before < PAUSE) return;
        last.put(id, ac.tick());
        pending.put(id, new Pending(data, check, ac.tick()));
    }

    public void tick() {
        for (Iterator<Pending> it = pending.values().iterator(); it.hasNext(); ) {
            Pending p = it.next();
            int now = ac.tick(), hit = lastHit(p.data.film, now);
            boolean over = now - p.tick >= CALM && now - hit >= CALM || now - p.tick >= AFTER;
            if (!over && p.data.player.isOnline() && !p.data.banned) continue;
            it.remove();
            cut(p);
        }
    }

    public boolean recording(UUID id) {
        return pending.containsKey(id);
    }

    private static int lastHit(Film film, int now) {
        for (int tick = now; tick > Math.max(0, now - CALM); tick--) {
            if (film.ticks[tick % Film.SIZE] == tick && film.hits[tick % Film.SIZE] >= 0) return tick;
        }
        return -1000;
    }

    private static int fightStart(Film film, int caught, int oldest) {
        int first = caught;
        for (int tick = caught; tick >= oldest && first - tick <= CALM; tick--) {
            if (film.ticks[tick % Film.SIZE] == tick && film.hits[tick % Film.SIZE] >= 0) first = tick;
        }
        return first;
    }

    private void cut(Pending p) {
        int end = Math.min(ac.tick(), p.tick + AFTER), start = Math.max(1, p.tick - BEFORE);
        Clip clip = new Clip();
        clip.time = System.currentTimeMillis();
        clip.world = p.data.player.getWorld().getUID();
        clip.check = p.check;
        clip.length = end - start + 1;
        clip.mark = p.tick - start;
        clip.begin = Math.max(0, fightStart(p.data.film, p.tick, start) - LEAD - start);
        Clip.Actor suspect = actor(p.data, start, clip.length, null);
        if (suspect == null) return;
        clip.actors.add(suspect);
        events(clip, p.data, 0, start);
        for (PlayerData other : ac.tracked()) {
            if (other == p.data || other.player.getWorld() != p.data.player.getWorld()) continue;
            Clip.Actor actor = actor(other, start, clip.length, suspect);
            if (actor == null || clip.actors.size() >= 20) continue;
            clip.actors.add(actor);
            events(clip, other, clip.actors.size() - 1, start);
        }
        clip.events.sort(Comparator.comparingInt(Clip.Event::tick));
        Record record = new Record(clip, new File(folder, suspect.id + "-" + clip.time + ".clip"));
        clips.add(record);
        List<Record> extra = trim();
        ac.disk().run(() -> {
            save(record);
            extra.forEach(this::delete);
        });
    }

    private static void events(Clip clip, PlayerData data, int actor, int start) {
        for (Film.Event e : data.film.events) {
            int at = e.tick() - start;
            if (at >= 0 && at < clip.length) clip.events.add(new Clip.Event(at, actor, e.kind(), e.text(), e.value(), e.after()));
        }
    }

    private void note(Entity who, Film.Kind kind, String text, double value) {
        PlayerData data = who instanceof Player player ? ac.data(player) : null;
        if (data != null) data.film.event(ac.tick(), kind, text, value);
    }

    private static String name(Entity entity) {
        return entity instanceof Player ? entity.getName() : entity.getType().translationKey();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(EntityDamageEvent e) {
        Entity by = e instanceof EntityDamageByEntityEvent hit ? hit.getDamager() : null;
        if (by instanceof Projectile shot && shot.getShooter() instanceof Entity shooter) by = shooter;
        if (by != null) note(by, by == ((EntityDamageByEntityEvent) e).getDamager() && critical((EntityDamageByEntityEvent) e) ? Film.Kind.CRIT : Film.Kind.HIT,
                name(e.getEntity()), e.getFinalDamage());
        note(e.getEntity(), Film.Kind.HURT, by != null ? name(by) : "cause:" + e.getCause().name(), e.getFinalDamage());
    }

    private static boolean critical(EntityDamageByEntityEvent e) {
        try {
            return e.isCritical();
        } catch (NoSuchMethodError old) {
            return false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(PlayerItemConsumeEvent e) {
        String type = e.getItem().getType().name();
        note(e.getPlayer(), type.equals("POTION") || type.endsWith("_BUCKET") || type.equals("HONEY_BOTTLE") ? Film.Kind.DRINK : Film.Kind.EAT, title(e.getItem()), 0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(EntityResurrectEvent e) {
        note(e.getEntity(), Film.Kind.TOTEM, "", 0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player player)) return;
        ItemStack item = e.getEntity() instanceof org.bukkit.entity.ThrownPotion potion ? potion.getItem() : null;
        note(player, Film.Kind.THROW, item == null ? e.getEntity().getType().translationKey() : title(item), 0);
    }

    private static String title(ItemStack item) {
        try {
            if (item.getItemMeta() instanceof org.bukkit.inventory.meta.PotionMeta potion && potion.getBasePotionType() != null) {
                String effect = potion.getBasePotionType().getKey().getKey().replaceFirst("^(strong|long)_", "");
                return "item.minecraft." + item.getType().getKey().getKey() + ".effect." + effect;
            }
        } catch (NoSuchMethodError old) {
        }
        return item.translationKey();
    }

    private Clip.Actor actor(PlayerData data, int start, int length, Clip.Actor near) {
        Film film = data.film;
        Clip.Actor a = new Clip.Actor(length);
        boolean seen = false;
        for (int i = 0; i < length; i++) {
            int at = (start + i) % Film.SIZE;
            a.hits[i] = -1;
            a.x[i] = Double.NaN;
            if (film.ticks[at] != start + i) continue;
            a.x[i] = film.x[at];
            a.y[i] = film.y[at];
            a.z[i] = film.z[at];
            a.yaw[i] = film.yaw[at];
            a.pitch[i] = film.pitch[at];
            a.flags[i] = film.flags[at];
            a.hits[i] = film.hits[at];
            a.health[i] = film.health[at];
            seen |= near == null || !Double.isNaN(near.x[i]) && Math.hypot(near.x[i] - a.x[i], near.z[i] - a.z[i]) < RADIUS && Math.abs(near.y[i] - a.y[i]) < RADIUS;
        }
        if (!seen) return null;
        a.id = data.player.getUniqueId();
        a.name = data.player.getName();
        a.entity = data.entityId;
        a.gear = film.gear(start);
        return a;
    }

    public List<Record> of(UUID id) {
        return clips.stream().filter(clip -> clip.suspect.equals(id)).sorted(Comparator.comparingLong((Record clip) -> clip.time).reversed()).toList();
    }

    public List<Record> all() {
        return clips.stream().sorted(Comparator.comparingLong((Record clip) -> clip.time).reversed()).toList();
    }

    private List<Record> trim() {
        List<Record> extra = new ArrayList<>();
        Map<UUID, Integer> kept = new HashMap<>();
        for (int i = clips.size() - 1, total = 0; i >= 0; i--) {
            Record clip = clips.get(i);
            if (kept.merge(clip.suspect, 1, Integer::sum) > PER_PLAYER || ++total > TOTAL || System.currentTimeMillis() - clip.time > KEEP) extra.add(clip);
        }
        clips.removeAll(extra);
        return extra;
    }

    private void delete(Record clip) {
        if (clip.file.exists() && !clip.file.delete()) ac.getLogger().warning("Не удалось удалить старую запись " + clip.file.getName());
    }

    private void save(Record record) {
        folder.mkdirs();
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new java.util.zip.GZIPOutputStream(new FileOutputStream(record.file))))) {
            record.unsaved.write(out);
        } catch (IOException ex) {
            ac.getLogger().warning("Повтор не сохранён: " + ex.getMessage());
            return;
        }
        record.unsaved = null;
    }

    private void load() {
        File[] files = folder.listFiles((dir, name) -> name.endsWith(".clip"));
        if (files == null) return;
        for (File file : files) {
            try (DataInputStream in = stream(file)) {
                Clip head = Clip.head(in);
                clips.add(new Record(head.time, head.world, head.check, head.length, head.begin, head.mark, file));
            } catch (IOException ex) {
                ac.getLogger().warning("Повтор " + file.getName() + " не прочитан: " + ex.getMessage());
            }
        }
        clips.sort(Comparator.comparingLong(clip -> clip.time));
        trim().forEach(this::delete);
    }
}
