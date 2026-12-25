package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.storage.Database;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

public final class Agent {
    private static final Set<String> MOVEMENT = Set.of("Fly", "Speed", "NoFall", "NoSlow", "Velocity",
            "Strafe", "FastClimb", "Jesus", "CrawlSpeed", "AntiKB", "OmniSprint", "PacketMove", "BoatFly", "ElytraFly", "ElytraBoost", "TridentBoost", "Disabler", "LowHop", "FastFall", "NoWeb", "Blink", "Phase", "Step", "GhostClimb");
    private static final Set<String> COMBAT = Set.of("Reach", "HitBox", "MultiAura", "NoSwing", "WallHit", "NeuroAura", "ElytraAura",
            "SilentAim", "KeepSprint", "PostHit", "SameLook", "AimWrap", "FlickAim", "UseHit", "AimLock", "Criticals", "KillAura", "AutoBlock", "FakeLag", "AutoWeapon", "SuperKnockback", "MaceKill", "CrystalAura", "TriggerBot", "AuraRotation", "AimJitter", "HitTiming", "SuperBow", "TpAura", "Decoy",
            "AnchorAura", "AttributeSwap", "SilentUse");

    public static final class Episode {
        public final String check;
        public final String place;
        public final long start;
        public long last;
        public int count;
        public String detail;
        public double worth = 1;

        public Episode(String check, String place, long start, long last, int count, String detail) {
            this.check = check;
            this.place = place;
            this.start = start;
            this.last = last;
            this.count = count;
            this.detail = detail;
        }
    }

    public static final class Dossier {
        public final UUID id;
        public String name;
        public final List<Episode> episodes = new ArrayList<>();
        public double playedMinutes;
        public int bans;
        public boolean warned;
        public boolean dirty;
        public long savedAt;

        public Dossier(UUID id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public record Verdict(double score, double hard, boolean ban, String title, String reason) {}

    private final PnDetector ac;
    private Set<String> indirect = Set.of();
    private final Map<String, Double> weights = new HashMap<>();
    private final Map<UUID, Dossier> dossiers = new HashMap<>();
    private final Map<String, Map<UUID, Long>> recent = new HashMap<>();
    private final Map<String, Long> suspended = new HashMap<>();
    private final Set<UUID> told = new HashSet<>();

    public Agent(PnDetector ac) {
        this.ac = ac;
        reload();
        load();
    }

    public void reload() {
        indirect = Set.copyOf(ac.getConfig().getStringList("agent.indirect-checks"));
        weights.clear();
    }

    public Collection<Dossier> all() {
        return dossiers.values();
    }

    public Dossier get(UUID id) {
        return dossiers.get(id);
    }

    public Dossier find(String name) {
        return dossiers.values().stream().filter(d -> d.name.equalsIgnoreCase(name))
                .max(Comparator.comparingDouble(d -> d.playedMinutes)).orElse(null);
    }

    public void seen(Player player) {
        Dossier d = dossiers.get(player.getUniqueId());
        if (d != null) d.name = player.getName();
        refresh(player);
    }

    private double cfg(String key, double fallback) {
        return ac.getConfig().getDouble("agent." + key, fallback);
    }

    public void report(PlayerData data, String check, String detail) {
        long now = System.currentTimeMillis();
        Player player = data.player;
        if (data.banned) return;
        if (Bukkit.getTPS()[0] < cfg("min-tps", 18) || ac.stalledRecently()
                || data.pingTicks(ac.tick()) * 50 > cfg("max-ping", 500)) return;
        if (massFailure(player, check, now)) return;

        Dossier d = dossiers.computeIfAbsent(player.getUniqueId(), id -> new Dossier(id, player.getName()));
        d.name = player.getName();
        d.dirty = true;
        long window = (long) (cfg("episode-seconds", 90) * 1000);
        Episode current = null;
        for (Episode e : d.episodes) if (e.check.equals(check) && now - e.start < window) current = e;
        if (current == null) {
            d.episodes.add(new Episode(check, place(player), now, now, 1, detail));
            ac.stats().episode(d.name, check);
            if (d.episodes.size() > 300) d.episodes.remove(0);
        } else {
            current.count++;
            current.last = now;
            current.detail = detail;
        }
        decide(player, d);
    }

    private static String place(Player player) {
        var at = player.getLocation();
        return at.getWorld().getName() + " " + Math.floorDiv(at.getBlockX(), 48) + " " + Math.floorDiv(at.getBlockZ(), 48);
    }

    public static String style(String check) {
        return MOVEMENT.contains(check) || check.equals("Timer") ? "movement" : COMBAT.contains(check) || check.startsWith("Aim")
                || check.equals("AutoClicker") || check.startsWith("Auto") || check.equals("ElytraSwap") ? "combat" : "other";
    }

    private static String group(String check) {
        return MOVEMENT.contains(check) ? "движение" : COMBAT.contains(check) ? "бой" : check;
    }

    private boolean massFailure(Player player, String check, long now) {
        Map<UUID, Long> who = recent.computeIfAbsent(check, c -> new HashMap<>());
        who.put(player.getUniqueId(), now);
        who.values().removeIf(at -> now - at > 300_000);
        if (who.size() >= 3 && who.size() * 2 >= Bukkit.getOnlinePlayers().size()) {
            if (suspended.put(check, now + 600_000) == null) {
                ac.staff("Проверка " + check + " сработала сразу у " + who.size()
                        + " игроков. Похоже на сбой, агент 10 минут не учитывает её.");
            }
            for (UUID id : who.keySet()) {
                Dossier d = dossiers.get(id);
                if (d != null) d.dirty |= d.episodes.removeIf(e -> e.check.equals(check) && now - e.last <= 300_000);
            }
        }
        Long until = suspended.get(check);
        if (until != null && until < now) {
            suspended.remove(check);
            return false;
        }
        return until != null;
    }

    public Verdict judge(Dossier d) {
        long now = System.currentTimeMillis();
        double halfLife = cfg("half-life-days", 14) * 86_400_000;
        double hard = 0, soft = 0;
        int hardEpisodes = 0;
        long first = Long.MAX_VALUE, last = 0;
        Map<String, Integer> perGroup = new HashMap<>();
        Map<String, Integer> perPlace = new HashMap<>(), perCheck = new HashMap<>();
        for (Episode e : d.episodes) {
            double weight = weights.computeIfAbsent(e.check, check -> ac.getConfig().getDouble("checks." + check + ".weight", 3));
            double value = weight * (1 + Math.min(e.count - 1, 5) * 0.2) * Math.pow(0.5, (now - e.last) / halfLife) * e.worth;
            if (indirect.contains(e.check)) {
                soft += value;
                continue;
            }
            if (MOVEMENT.contains(e.check)
                    && perPlace.merge(e.place, 1, Integer::sum) > cfg("episodes-per-place", 4)) continue;
            hard += value;
            hardEpisodes++;
            perGroup.merge(group(e.check), 1, Integer::sum);
            perCheck.merge(e.check, 1, Integer::sum);
            first = Math.min(first, e.start);
            last = Math.max(last, e.start);
        }
        double score = hard + Math.min(soft, cfg("soft-limit", 15));
        double spanMinutes = hardEpisodes == 0 ? 0 : (last - first) / 60_000.0;
        long repeated = perGroup.values().stream().filter(n -> n >= 2).count();
        long confirmed = perCheck.values().stream().filter(n -> n >= 2).count();
        int most = perGroup.values().stream().mapToInt(n -> n).max().orElse(0);

        String missing = null;
        double need = cfg("ban-score", 60);
        if (score < need || hard < need * 0.8) {
            missing = "мало надёжных улик";
        } else if (spanMinutes < cfg("min-span-minutes", 10)) {
            missing = "всё случилось за один короткий промежуток";
        } else if (repeated < 2 && confirmed < 2 && most < cfg("single-type-episodes", 8)) {
            missing = "нет подтверждения другим видом проверок";
        }
        String title = missing == null ? "ЧИТЕР" : score >= need * 0.6 ? "ВЕРОЯТНО ЧИТЕР" : score >= need * 0.25 ? "ПОД НАБЛЮДЕНИЕМ" : "ЧИСТ";
        return new Verdict(score, hard, missing == null, title, missing == null ? "улик достаточно" : missing);
    }

    private void decide(Player player, Dossier d) {
        Verdict v = judge(d);
        if (!v.ban()) {
            if (!d.warned && v.title().equals("ВЕРОЯТНО ЧИТЕР")) {
                d.warned = true;
                ac.staff(ac.messages().agent("agent-suspect", d, percent(d), "", null), String.format(Locale.ROOT,
                        "Агент: %s вероятно читер (%.0f из %.0f): %s", d.name, v.score(), cfg("ban-score", 60), String.join(", ", reasons(d, 3))));
            }
            return;
        }
        boolean protectedStaff = ac.notified(player) && ac.getConfig().getBoolean("agent.staff-immune", false);
        if (protectedStaff || !ac.getConfig().getBoolean("agent.auto-ban", false)) {
            if (!told.add(d.id)) return;
            d.warned = true;
            String why = protectedStaff ? "ник в списке staff" : "автобан выключен";
            ac.staff(ac.messages().agent("agent-ready", d, 100, why, null), "Агент: на " + d.name + " хватает улик для бана, но " + why + ": "
                    + String.join(", ", reasons(d, 3)));
            return;
        }
        PlayerData data = ac.data(player);
        if (data != null) data.banned = true;
        Bukkit.getScheduler().runTask(ac, () -> ban(d, v, null));
    }

    public void ban(UUID id, String name, String by) {
        Dossier d = dossiers.computeIfAbsent(id, key -> new Dossier(key, name));
        Player player = Bukkit.getPlayer(id);
        PlayerData data = player == null ? null : ac.data(player);
        if (data != null) data.banned = true;
        ban(d, judge(d), by);
    }

    public int nextBan(Dossier d) {
        List<Integer> days = ac.getConfig().getIntegerList("agent.ban-days");
        return days.isEmpty() ? 7 : days.get(Math.min(d.bans, days.size() - 1));
    }

    public void drop(Dossier d, String check) {
        if (!d.episodes.removeIf(e -> e.check.equals(check))) return;
        told.remove(d.id);
        d.warned = false;
        Player online = Bukkit.getPlayer(d.id);
        PlayerData data = online == null ? null : ac.data(online);
        if (data != null) data.percentAt = -1000;
        d.dirty = true;
        write(d);
    }

    public int percent(Dossier d) {
        Verdict v = judge(d);
        return v.ban() ? 100 : (int) Math.round(Math.min(0.99, v.score() / cfg("ban-score", 60)) * 100);
    }

    public static List<String> reasons(Dossier d, int most) {
        return d.episodes.stream().collect(Collectors.groupingBy(e -> e.check, Collectors.summingInt(e -> e.count))).entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey())).limit(most)
                .map(e -> ru.privatenull.pndetector.ui.Messages.title(e.getKey())).toList();
    }

    private void ban(Dossier d, Verdict v, String by) {
        int length = nextBan(d);
        d.bans++;
        told.remove(d.id);
        String checks = summary(d);
        String text = ac.getConfig().getString("agent.ban-message", "Использование читов");
        Player player = Bukkit.getPlayer(d.id);
        Compat.ban(player != null ? player : Bukkit.getOfflinePlayer(d.id), d.name, text, length, ac.getConfig().getBoolean("agent.ban-ip", false));
        if (player != null) player.kick(ac.messages().ban(d.name, text, length > 0 ? new Date(System.currentTimeMillis() + length * 86_400_000L) : null));
        String term = length > 0 ? length + " дн." : "навсегда";
        ac.writeLog(String.format(Locale.ROOT, "БАН %s на %s | счёт %.0f | %s", d.name, term, v.score(), checks));
        ac.staff(ac.messages().agent("agent-ban", d, 100, term, by), (by == null ? "Агент" : by) + " забанил " + d.name + " (" + term + "): " + checks);
        ac.stats().ban(d.name);
        archive(d);
        d.episodes.clear();
        d.warned = false;
        d.dirty = true;
        save();
    }

    private void archive(Dossier d) {
        StringBuilder text = new StringBuilder();
        for (Episode e : d.episodes) {
            text.append("    ").append(Instant.ofEpochMilli(e.start)).append(' ').append(e.check)
                    .append(" x").append(e.count).append(" | ").append(e.detail).append(System.lineSeparator());
        }
        ac.writeLog("Улики против " + d.name + ":" + System.lineSeparator() + text.toString().stripTrailing());
    }

    public static String summary(Dossier d) {
        return d.episodes.stream().collect(Collectors.groupingBy(e -> e.check, TreeMap::new, Collectors.counting()))
                .entrySet().stream().map(e -> e.getKey() + " - " + e.getValue() + " эп.").collect(Collectors.joining(", "));
    }

    public void forgive(Dossier d, boolean unban) {
        told.remove(d.id);
        Player online = Bukkit.getPlayer(d.id);
        PlayerData data = online == null ? null : ac.data(online);
        if (data != null) data.percentAt = -1000;
        d.episodes.clear();
        d.warned = false;
        if (unban) d.bans = Math.max(0, d.bans - 1);
        d.dirty = true;
        write(d);
    }

    private int minutes;

    public void minute() {
        long now = System.currentTimeMillis();
        double keep = Math.pow(0.5, 1 / (60 * cfg("clean-hours-half-life", 6)));
        for (Player player : Bukkit.getOnlinePlayers()) {
            Dossier d = dossiers.get(player.getUniqueId());
            PlayerData data = ac.data(player);
            if (d == null || data == null) continue;
            d.playedMinutes++;
            boolean quiet = d.episodes.stream().allMatch(e -> now - e.last > 60_000);
            if (quiet && data.activeTicks > 400) d.episodes.forEach(e -> e.worth *= keep);
            data.activeTicks = 0;
            d.dirty = true;
        }
        if (++minutes % 5 == 0) save();
    }

    private void load() {
        for (Map.Entry<String, String> entry : ac.database().all(Database.PLAYERS).entrySet()) {
            Dossier d = read(entry.getKey(), entry.getValue());
            if (d == null) continue;
            if (d.episodes.isEmpty() && d.bans == 0) ac.database().delete(Database.PLAYERS, entry.getKey());
            else dossiers.put(d.id, d);
        }
    }

    public List<String> names(int most) {
        List<String> out = new ArrayList<>();
        for (Dossier d : dossiers.values()) {
            if (out.size() >= most) break;
            if (d.name.matches("[A-Za-z0-9_]{3,16}") && Bukkit.getPlayer(d.id) == null) out.add(d.id + " " + d.name);
        }
        return out;
    }

    private Dossier read(String key, String text) {
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(text);
            Dossier d = new Dossier(UUID.fromString(key), y.getString("name", "?"));
            d.playedMinutes = y.getDouble("played-minutes");
            d.bans = y.getInt("bans");
            d.warned = y.getBoolean("warned");
            d.savedAt = y.getLong("saved");
            long old = System.currentTimeMillis() - 90L * 86_400_000;
            for (Map<?, ?> e : y.getMapList("episodes")) {
                long last = ((Number) e.get("last")).longValue();
                if (last < old) continue;
                Episode episode = new Episode(((String) e.get("check")).intern(), String.valueOf(e.get("place")), ((Number) e.get("start")).longValue(), last,
                        ((Number) e.get("count")).intValue(), String.valueOf(e.get("detail")));
                if (e.get("worth") instanceof Number worth) episode.worth = worth.doubleValue();
                d.episodes.add(episode);
            }
            return d;
        } catch (Exception ex) {
            ac.getLogger().warning("Досье " + key + " не прочитано: " + ex.getMessage());
            return null;
        }
    }

    public void refresh(Player player) {
        if (!ac.database().shared()) return;
        UUID id = player.getUniqueId();
        ac.database().get(Database.PLAYERS, id.toString(), text -> {
            Dossier found = text == null ? null : read(id.toString(), text);
            if (found == null || !ac.isEnabled()) return;
            Bukkit.getScheduler().runTask(ac, () -> {
                Dossier own = dossiers.get(id);
                if (own == null || !own.dirty && found.savedAt > own.savedAt) dossiers.put(id, found);
            });
        });
    }

    public void save() {
        dossiers.values().forEach(this::write);
    }

    public void save(UUID id) {
        Dossier d = dossiers.get(id);
        if (d != null) write(d);
    }

    private void write(Dossier d) {
        if (d.dirty) {
            d.dirty = false;
            d.savedAt = System.currentTimeMillis();
            YamlConfiguration y = new YamlConfiguration();
            y.set("name", d.name);
            y.set("played-minutes", d.playedMinutes);
            y.set("bans", d.bans);
            y.set("warned", d.warned);
            y.set("saved", d.savedAt);
            List<Map<String, Object>> list = new ArrayList<>();
            for (Episode e : d.episodes) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("check", e.check);
                m.put("place", e.place);
                m.put("start", e.start);
                m.put("last", e.last);
                m.put("count", e.count);
                m.put("detail", e.detail);
                m.put("worth", e.worth);
                list.add(m);
            }
            y.set("episodes", list);
            ac.database().put(Database.PLAYERS, d.id.toString(), y.saveToString());
        }
    }
}
