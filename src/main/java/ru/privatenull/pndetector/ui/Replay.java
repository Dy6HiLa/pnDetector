package ru.privatenull.pndetector.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.Clip;
import ru.privatenull.pndetector.core.Film;
import ru.privatenull.pndetector.core.PlayerData;
import ru.privatenull.pndetector.net.FakePlayers;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class Replay {
    private static final double UNIT = 4096;

    private static final class Ghost {
        private Clip.Actor actor;
        private UUID id;
        private int entity;
        private boolean shown;
        private long x, y, z;
        private int flags;
        private ItemStack[] gear;
    }

    private final class Show {
        private Player viewer;
        private Clip clip;
        private int number, frame, delay = 20, wait, event;
        private boolean slow, whole;
        private int hits, crits, copies, totems;
        private double damage, taken;
        private final Map<String, Integer> eaten = new java.util.LinkedHashMap<>(), drunk = new java.util.LinkedHashMap<>(), thrown = new java.util.LinkedHashMap<>();
        private final Ghost[] ghosts;

        private Show(Clip clip) {
            this.clip = clip;
            this.ghosts = new Ghost[clip.actors.size()];
        }
    }

    private final PnDetector ac;
    private final FakePlayers fake;
    private final Map<UUID, Show> shows = new HashMap<>();

    public Replay(PnDetector ac, FakePlayers fake) {
        this.ac = ac;
        this.fake = fake;
    }

    public void start(Player viewer, String name, UUID suspect, int number, boolean slow, boolean whole) {
        List<ru.privatenull.pndetector.core.Recorder.Record> clips = ac.recorder().of(suspect);
        if (ac.recorder().recording(suspect)) {
            say(viewer, "<gray>Бой <white><player></white> ещё записывается, самая новая запись появится через несколько секунд.", "player", name);
            if (clips.isEmpty()) return;
        } else if (clips.isEmpty()) {
            say(viewer, "<gray>Повторов боя <white><player></white> пока нет: они пишутся при срабатывании проверок.", "player", name);
            return;
        }
        if (!fake.works()) {
            say(viewer, "<gray>Повторы работают на сервере 1.20.5 и новее.");
            return;
        }
        int chosen = Math.max(1, Math.min(clips.size(), number));
        var record = clips.get(chosen - 1);
        ac.disk().run(() -> {
            Clip loaded = null;
            try {
                loaded = record.open();
            } catch (java.io.IOException ex) {
                ac.getLogger().warning("Повтор не открылся: " + ex);
            }
            Clip clip = loaded;
            if (ac.isEnabled()) Bukkit.getScheduler().runTask(ac, () -> {
                if (!viewer.isOnline()) return;
                if (clip == null) say(viewer, "<gray>Эту запись не удалось открыть: файл повреждён или удалён.");
                else show(viewer, clip, chosen, slow, whole);
            });
        });
    }

    private void show(Player viewer, Clip clip, int number, boolean slow, boolean whole) {
        World world = Bukkit.getWorld(clip.world);
        PlayerData data = ac.data(viewer);
        if (world == null || data == null) {
            say(viewer, world == null ? "<gray>Мира, где это было, сейчас нет." : "<gray>Не удалось показать повтор: зайдите на сервер заново.");
            return;
        }
        stop(viewer);
        ac.watch().enter(viewer);
        Clip.Actor main = clip.suspect();
        int first = whole ? 0 : clip.begin;
        while (first < clip.length - 1 && Double.isNaN(main.x[first])) first++;
        Location at = new Location(world, main.x[first], main.y[first], main.z[first], main.yaw[first], 0);
        Location camera = at.clone().subtract(at.getDirection().multiply(5)).add(0, 3, 0);
        camera.setDirection(at.toVector().add(new org.bukkit.util.Vector(0, 1, 0)).subtract(camera.toVector()));
        viewer.teleport(camera);

        Show show = new Show(clip);
        show.viewer = viewer;
        show.number = number;
        show.slow = slow;
        show.whole = whole;
        show.frame = first - 1;
        for (int i = 0; i < show.ghosts.length; i++) {
            Ghost ghost = show.ghosts[i] = new Ghost();
            ghost.actor = clip.actors.get(i);
            ghost.id = UUID.randomUUID();
            ghost.entity = Bukkit.getUnsafe().nextEntityId();
            ghost.gear = new ItemStack[ghost.actor.gear.length];
            for (int k = 0; k < ghost.gear.length; k++) {
                ghost.gear[k] = item(ghost.actor.gear[k]);
            }
            Player real = Bukkit.getPlayer(ghost.actor.id);
            if (real != null && real != viewer) viewer.hidePlayer(ac, real);
            fake.profile(data.channel, ghost.id, ghost.actor.name, false);
        }
        for (; show.event < clip.events.size() && clip.events.get(show.event).tick() < first; show.event++) {
            Clip.Event e = clip.events.get(show.event);
            if (e.kind() == Film.Kind.GEAR) show.ghosts[e.actor()].gear[(int) e.value()] = item(e.item());
        }
        shows.put(viewer.getUniqueId(), show);
        say(viewer, "<gray>Повтор боя <white><player></white>, <white><time></white>. Это призраки: настоящих игроков никто не трогает.",
                "player", main.name, "time", ac.date("dd.MM HH:mm:ss", clip.time));
    }

    public boolean stop(Player viewer) {
        Show show = shows.remove(viewer.getUniqueId());
        if (show == null) return false;
        PlayerData data = ac.data(viewer);
        for (Ghost ghost : show.ghosts) {
            if (data != null) {
                if (ghost.shown) fake.remove(data.channel, ghost.entity);
                fake.forget(data.channel, ghost.id);
            }
            Player real = Bukkit.getPlayer(ghost.actor.id);
            if (real != null && real != viewer) viewer.showPlayer(ac, real);
        }
        return true;
    }

    public void stopAll() {
        for (Show show : List.copyOf(shows.values())) stop(show.viewer);
    }

    public void tick() {
        for (Show show : List.copyOf(shows.values())) {
            PlayerData data = ac.data(show.viewer);
            if (!show.viewer.isOnline() || data == null) {
                shows.remove(show.viewer.getUniqueId());
                continue;
            }
            if (show.viewer.getGameMode() != GameMode.SPECTATOR || !show.viewer.getWorld().getUID().equals(show.clip.world)) {
                stop(show.viewer);
                continue;
            }
            if (show.slow && ++show.wait % 3 != 0) continue;
            if (show.delay-- > 0) continue;
            show.frame++;
            if (show.frame >= show.clip.length) {
                String name = show.clip.suspect().name;
                stop(show.viewer);
                total(show);
                String again = "/pndetector replay " + name + " " + show.number;
                show.viewer.sendMessage(ac.messages().line("<prefix><gray>Повтор закончен. ")
                        .append(Messages.button("Ещё раз", "#55ef8c", "Посмотреть снова", again)).append(Component.space())
                        .append(Messages.button("Медленно", "#ffd34d", "Втрое медленнее", again + " slow")).append(Component.space())
                        .append(Messages.button("Целиком", "#b06bff", "С самого начала записи, до драки", again + " full")).append(Component.space())
                        .append(Messages.button("Назад", "#4facfe", "Вернуться на своё место", "/pndetector back")));
                continue;
            }
            for (Ghost ghost : show.ghosts) play(show, data, ghost);
            for (; show.event < show.clip.events.size() && show.clip.events.get(show.event).tick() <= show.frame; show.event++) {
                happened(show, data, show.clip.events.get(show.event));
            }
            bar(show);
        }
    }

    private void play(Show show, PlayerData to, Ghost ghost) {
        Clip.Actor a = ghost.actor;
        int i = show.frame;
        if (Double.isNaN(a.x[i])) {
            if (ghost.shown) fake.remove(to.channel, ghost.entity);
            ghost.shown = false;
            return;
        }
        long x = Math.round(a.x[i] * UNIT), y = Math.round(a.y[i] * UNIT), z = Math.round(a.z[i] * UNIT);
        long dx = x - ghost.x, dy = y - ghost.y, dz = z - ghost.z;
        if (ghost.shown && Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) > 7 * UNIT) {
            fake.remove(to.channel, ghost.entity);
            ghost.shown = false;
        }
        if (ghost.shown) {
            fake.move(to.channel, ghost.entity, dx, dy, dz, a.yaw[i], a.pitch[i]);
        } else {
            fake.spawn(to.channel, ghost.entity, ghost.id, a.x[i], a.y[i], a.z[i], a.yaw[i], ghost.gear);
            ghost.shown = true;
            ghost.flags = 0;
        }
        ghost.x = x;
        ghost.y = y;
        ghost.z = z;
        fake.head(to.channel, show.viewer, ghost.entity, a.yaw[i]);
        int pose = a.flags[i] & ~Film.SWING;
        if (pose != ghost.flags) {
            ghost.flags = pose;
            fake.pose(to.channel, ghost.entity, (pose & Film.GLIDE) != 0 ? "FALL_FLYING" : (pose & Film.SWIM) != 0 ? "SWIMMING"
                    : (pose & Film.SNEAK) != 0 ? "CROUCHING" : "STANDING");
        }
        if ((a.flags[i] & Film.SWING) != 0) fake.swing(to.channel, show.viewer, ghost.entity);
        if (a.hits[i] >= 0) {
            for (Ghost other : show.ghosts) if (other.actor.entity == a.hits[i] && other.shown) fake.hurt(to.channel, other.entity);
        }
        if (a == show.clip.suspect() && i % 2 == 0) {
            Location eye = new Location(show.viewer.getWorld(), a.x[i], a.y[i] + ((pose & Film.SNEAK) != 0 ? 1.27 : (pose & (Film.GLIDE | Film.SWIM)) != 0 ? 0.4 : 1.62),
                    a.z[i], a.yaw[i], a.pitch[i]);
            for (double far = 1; far <= 4; far += 0.5) {
                show.viewer.spawnParticle(Particle.CRIT, eye.clone().add(eye.getDirection().multiply(far)), 1, 0, 0, 0, 0);
            }
        }
    }

    private static ItemStack item(byte[] bytes) {
        return bytes.length == 0 ? null : ItemStack.deserializeBytes(bytes);
    }

    private void happened(Show show, PlayerData to, Clip.Event e) {
        Ghost ghost = show.ghosts[e.actor()];
        boolean main = e.actor() == 0;
        if (e.kind() == Film.Kind.GEAR) {
            ghost.gear[(int) e.value()] = item(e.item());
            if (ghost.shown) fake.wear(to.channel, ghost.entity, (int) e.value(), ghost.gear[(int) e.value()]);
            return;
        }
        if (main) count(show, e);
        if (e.kind() == Film.Kind.HURT && show.clip.actors.stream().anyMatch(a -> a.name.equals(e.text()))) return;
        if (!main && e.kind() == Film.Kind.HURT) return;
        String color = main ? "#ffb347" : "#7fb3ff";
        String text = switch (e.kind()) {
            case HIT -> "ударил <what>: <white><damage></white> урона";
            case CRIT -> "ударил <what>: <white><damage></white> урона, <#ff5e62>крит";
            case HURT -> "получил <white><damage></white> урона: <what>";
            case EAT -> "съел: <what>";
            case DRINK -> "выпил: <what>";
            case THROW -> "бросил или выстрелил: <what>";
            case TOTEM -> "<#ffe259>сработал тотем";
            case COPY -> "<#ff5e62>ударил копию, которую видит только чит";
            default -> "";
        };
        show.viewer.sendMessage(ac.messages().line("<#5b6170><time> с <" + color + "><player></" + color + "> <gray>" + text,
                Map.of("what", thing(e.text())), "time", String.format(Locale.ROOT, "%.1f", e.tick() / 20.0), "player", ghost.actor.name,
                "damage", String.format(Locale.ROOT, "%.1f", e.value())));
    }

    private static void count(Show show, Clip.Event e) {
        switch (e.kind()) {
            case HIT, CRIT -> {
                show.hits++;
                show.damage += e.value();
                if (e.kind() == Film.Kind.CRIT) show.crits++;
            }
            case HURT -> show.taken += e.value();
            case EAT -> show.eaten.merge(e.text(), 1, Integer::sum);
            case DRINK -> show.drunk.merge(e.text(), 1, Integer::sum);
            case THROW -> show.thrown.merge(e.text(), 1, Integer::sum);
            case TOTEM -> show.totems++;
            case COPY -> show.copies++;
            default -> { }
        }
    }

    private static final Map<String, String> CAUSES = Map.ofEntries(Map.entry("FALL", "падение"), Map.entry("FIRE", "огонь"), Map.entry("FIRE_TICK", "горение"),
            Map.entry("LAVA", "лава"), Map.entry("DROWNING", "утонул"), Map.entry("VOID", "пустота"), Map.entry("STARVATION", "голод"), Map.entry("POISON", "яд"),
            Map.entry("WITHER", "иссушение"), Map.entry("MAGIC", "магия"), Map.entry("SUFFOCATION", "удушье"), Map.entry("FLY_INTO_WALL", "врезался на элитре"),
            Map.entry("ENTITY_EXPLOSION", "взрыв"), Map.entry("BLOCK_EXPLOSION", "взрыв"), Map.entry("CONTACT", "колючки"));

    private static Component thing(String text) {
        if (text.startsWith("cause:")) return Component.text(CAUSES.getOrDefault(text.substring(6), "другое"), NamedTextColor.WHITE);
        return (text.contains(".") ? Component.translatable(text) : Component.text(text)).color(NamedTextColor.WHITE);
    }

    private void total(Show show) {
        show.viewer.sendMessage(ac.messages().line("<prefix><gradient:#ffd34d:#ff9f43>Итог за показанное: <player></gradient>", "player", show.clip.suspect().name));
        show.viewer.sendMessage(ac.messages().line("<#9aa3b2>Ударов: <white>" + show.hits + "</white>, критов: <white>" + show.crits + "</white>, урона: <white>"
                + String.format(Locale.ROOT, "%.1f", show.damage) + "</white>, получил: <white>" + String.format(Locale.ROOT, "%.1f", show.taken)));
        if (show.copies > 0) show.viewer.sendMessage(ac.messages().line("<#9aa3b2>Ударов по копиям: <#ff5e62>" + show.copies));
        if (show.totems > 0) show.viewer.sendMessage(ac.messages().line("<#9aa3b2>Тотемов сработало: <white>" + show.totems));
        list(show, "Съел", show.eaten);
        list(show, "Выпил", show.drunk);
        list(show, "Бросил и выстрелил", show.thrown);
    }

    private void list(Show show, String title, Map<String, Integer> things) {
        if (things.isEmpty()) return;
        Component line = ac.messages().line("<#9aa3b2>" + title + ": ");
        int i = 0;
        for (Map.Entry<String, Integer> e : things.entrySet()) {
            if (i++ > 0) line = line.append(Component.text(", ", NamedTextColor.GRAY));
            line = line.append(thing(e.getKey())).append(Component.text(" x" + e.getValue(), NamedTextColor.GRAY));
        }
        show.viewer.sendMessage(line);
    }

    private void bar(Show show) {
        Clip clip = show.clip;
        int left = clip.mark - show.frame;
        Component line = Component.text("Повтор ", NamedTextColor.GRAY).append(Component.text(clip.suspect().name, NamedTextColor.WHITE))
                .append(Component.text(String.format(Locale.ROOT, "  %.1f / %.1f с  ", show.frame / 20.0, clip.length / 20.0), NamedTextColor.GRAY))
                .append(left > 0 ? Component.text(String.format(Locale.ROOT, "до срабатывания %.1f с", left / 20.0), NamedTextColor.YELLOW)
                        : Component.text(clip.check + ": " + Messages.title(clip.check), Messages.danger(1)));
        float health = clip.suspect().health[show.frame];
        line = line.append(Component.text("  Ударов ", NamedTextColor.GRAY)).append(Component.text(show.hits, NamedTextColor.WHITE))
                .append(Component.text("  Урона ", NamedTextColor.GRAY)).append(Component.text(String.format(Locale.ROOT, "%.0f", show.damage), NamedTextColor.WHITE));
        if (health >= 0) line = line.append(Component.text("  HP ", NamedTextColor.GRAY)).append(Component.text(String.format(Locale.ROOT, "%.0f", health), NamedTextColor.RED));
        show.viewer.sendActionBar(line);
    }

    private void say(Player player, String text, String... values) {
        player.sendMessage(ac.messages().line("<prefix>" + text, values));
    }
}
