package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.PnDetector;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.*;

public final class Violations {
    private final Map<UUID, Record> records = new HashMap<>();
    private final Set<UUID> muted = new HashSet<>();
    private final Map<String, Long> lastAlert = new HashMap<>();
    private final PnDetector ac;

    public static final class Record {
        public final String name;
        public final Map<String, Double> levels = new TreeMap<>();
        public final Map<String, String> details = new HashMap<>();

        public Record(String name) {
            this.name = name;
        }
    }

    public Violations(PnDetector ac) {
        this.ac = ac;
    }

    public double heat(UUID id) {
        Record record = records.get(id);
        return record == null ? 0 : record.levels.values().stream().mapToDouble(Double::doubleValue).sum();
    }

    public Record find(String name) {
        return records.values().stream().filter(r -> r.name.equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public boolean forget(String name) {
        return records.values().removeIf(r -> r.name.equalsIgnoreCase(name));
    }

    public void forget(UUID id, String check) {
        Record record = records.get(id);
        if (record == null) return;
        record.levels.remove(check);
        record.details.remove(check);
    }

    public boolean alerts(Player player) {
        return !muted.contains(player.getUniqueId());
    }

    public void alerts(Player player, boolean on) {
        if (on) muted.remove(player.getUniqueId());
        else muted.add(player.getUniqueId());
    }

    public void flag(PlayerData data, String check, String detail) {
        if (!ac.getConfig().getBoolean("checks." + check + ".enabled", true)) return;
        Player player = data.player;
        Record record = records.computeIfAbsent(player.getUniqueId(), id -> new Record(player.getName()));
        double level = record.levels.merge(check, 1.0, Double::sum);
        record.details.put(check, detail);
        int ping = data.pingTicks(ac.tick()) * 50;
        var loc = player.getLocation();
        String line = String.format(Locale.ROOT, "%s %s x%.1f | %s | ping ~%d мс, TPS %.1f | %s %d %d %d",
                player.getName(), check, level, detail, ping, Math.min(20, Bukkit.getTPS()[0]),
                loc.getWorld().getName(), loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
        writeLog(line);

        if (level < ac.getConfig().getDouble("checks." + check + ".alert-at", 2)) return;
        data.setback.request(check);
        ac.recorder().caught(data, check);
        ac.agent().report(data, check, detail);
        long now = System.currentTimeMillis();
        String key = player.getUniqueId() + check;
        if (now - lastAlert.getOrDefault(key, 0L) < ac.getConfig().getLong("alerts.cooldown-seconds", 10) * 1000) return;
        lastAlert.put(key, now);

        if (ac.getConfig().getBoolean("alerts.console", true)) ac.getLogger().warning(line);
        String client = player.getClientBrandName() + " (" + data.protocol + ")";
        Component message = ac.messages().alert(player.getName(), check, level, detail, ping, Math.min(20, Bukkit.getTPS()[0]), client,
                loc.getWorld().getName() + " " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ(), ac.percent(player));
        for (Player staff : Bukkit.getOnlinePlayers()) {
            if (notified(staff) && !muted.contains(staff.getUniqueId())) staff.sendMessage(message);
        }
    }

    public boolean notified(Player player) {
        return ac.staff(player);
    }

    public void staff(String text) {
        staff(ac.messages().line("<prefix><gradient:#ffd34d:#ff9f43><text></gradient>", "text", text), text);
    }

    public void staff(Component message, String plain) {
        ac.getLogger().warning(plain);
        writeLog(plain);
        for (Player staff : Bukkit.getOnlinePlayers()) if (notified(staff)) staff.sendMessage(message);
    }

    void save(org.bukkit.configuration.file.YamlConfiguration y) {
        y.set("muted", muted.stream().map(UUID::toString).toList());
        records.forEach((id, record) -> {
            y.set("records." + id + ".name", record.name);
            record.levels.forEach((check, level) -> {
                y.set("records." + id + ".checks." + check + ".level", level);
                y.set("records." + id + ".checks." + check + ".detail", record.details.get(check));
            });
        });
    }

    void load(org.bukkit.configuration.file.YamlConfiguration y) {
        for (String id : y.getStringList("muted")) muted.add(UUID.fromString(id));
        var all = y.getConfigurationSection("records");
        if (all == null) return;
        for (String id : all.getKeys(false)) {
            Record record = new Record(all.getString(id + ".name", "?"));
            var checks = all.getConfigurationSection(id + ".checks");
            if (checks != null) for (String check : checks.getKeys(false)) {
                record.levels.put(check, checks.getDouble(check + ".level"));
                record.details.put(check, checks.getString(check + ".detail"));
            }
            records.put(UUID.fromString(id), record);
        }
    }

    public void writeLog(String line) {
        ac.disk().line(line);
    }

    public void decay() {
        double amount = ac.getConfig().getDouble("decay-per-minute", 0.5);
        records.values().forEach(r -> {
            r.levels.replaceAll((check, level) -> level - amount);
            r.levels.values().removeIf(level -> level <= 0);
        });
        records.values().removeIf(r -> r.levels.isEmpty());
        lastAlert.values().removeIf(at -> System.currentTimeMillis() - at > 600_000);
    }
}
