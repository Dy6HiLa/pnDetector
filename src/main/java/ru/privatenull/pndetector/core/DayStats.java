package ru.privatenull.pndetector.core;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.storage.Database;
import ru.privatenull.pndetector.ui.Messages;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public final class DayStats {
    private static final int KEEP = 30;

    private final PnDetector ac;
    private final String server;
    private final YamlConfiguration days = new YamlConfiguration();
    private LocalDate today;
    private int minutes;
    private boolean dirty;

    public DayStats(PnDetector ac) {
        this.ac = ac;
        this.today = LocalDate.now(ac.zone());
        this.server = "." + ac.getConfig().getString("storage.server", "main").replaceAll("[^A-Za-z0-9_-]", "_");
        File old = new File(ac.getDataFolder(), "stats.yml");
        if (old.exists()) {
            YamlConfiguration all = YamlConfiguration.loadConfiguration(old);
            for (String day : all.getKeys(false)) {
                days.set(day, all.getConfigurationSection(day));
                write(day);
            }
            if (!old.delete()) ac.getLogger().warning("Не удалось удалить старый stats.yml");
        }
        for (Map.Entry<String, String> entry : ac.database().all(Database.DAYS).entrySet()) {
            String key = entry.getKey();
            if (key.length() < 12 || !key.substring(11).equals(server.substring(1))) continue;
            String date = key.substring(0, 10);
            YamlConfiguration day = new YamlConfiguration();
            try {
                day.loadFromString(entry.getValue());
                days.createSection(date, day.getValues(false));
                if (!key.equals(date + server)) {
                    write(date);
                    ac.database().delete(Database.DAYS, key);
                }
            } catch (org.bukkit.configuration.InvalidConfigurationException ex) {
                ac.getLogger().warning("Сводка " + entry.getKey() + " не прочитана");
            }
        }
        if (!days.contains(today.toString())) {
            long midnight = today.atStartOfDay(ac.zone()).toInstant().toEpochMilli();
            for (Agent.Dossier d : ac.agent().all()) for (Agent.Episode e : d.episodes) if (e.start >= midnight) episode(d.name, e.check);
        }
    }

    public void episode(String player, String check) {
        add("checks." + check + ".count");
        String key = today + ".checks." + check + ".players";
        List<String> who = new ArrayList<>(days.getStringList(key));
        if (!who.contains(player)) who.add(player);
        days.set(key, who);
    }

    public void ban(String player) {
        list("bans", player);
    }

    public void unban(String player) {
        list("unbans", player);
    }

    private void add(String key) {
        days.set(today + "." + key, days.getInt(today + "." + key) + 1);
        dirty = true;
    }

    private void list(String key, String player) {
        List<String> names = new ArrayList<>(days.getStringList(today + "." + key));
        names.add(player);
        days.set(today + "." + key, names);
        dirty = true;
        save();
    }

    public void minute() {
        LocalDate now = LocalDate.now(ac.zone());
        if (!now.equals(today)) {
            LocalDate finished = today;
            today = now;
            if (ac.getConfig().getBoolean("daily-summary", true) && days.contains(finished.toString())) {
                for (org.bukkit.entity.Player player : org.bukkit.Bukkit.getOnlinePlayers()) if (ac.notified(player)) send(player, finished);
            }
            write(finished.toString());
            for (String day : days.getKeys(false)) {
                if (!LocalDate.parse(day).isBefore(now.minusDays(KEEP))) continue;
                days.set(day, null);
                ac.database().delete(Database.DAYS, day + server);
            }
            dirty = true;
        }
        if (++minutes % 5 == 0 || !now.equals(LocalDate.now(ac.zone()))) save();
    }

    public void save() {
        if (!dirty) return;
        dirty = false;
        write(today.toString());
    }

    private void write(String day) {
        ConfigurationSection section = days.getConfigurationSection(day);
        if (section == null) return;
        YamlConfiguration out = new YamlConfiguration();
        for (Map.Entry<String, Object> entry : section.getValues(false).entrySet()) out.set(entry.getKey(), entry.getValue());
        ac.database().put(Database.DAYS, day + server, out.saveToString());
    }

    public void send(org.bukkit.command.CommandSender to, LocalDate day) {
        String title = day.equals(LocalDate.now(ac.zone())) ? "сегодня" : day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
        to.sendMessage(ac.messages().line("<prefix><gradient:#ffd34d:#ff9f43>Сводка за " + title + "</gradient>"));
        for (String line : lines(day)) to.sendMessage(ac.messages().line(line));
    }

    public List<LocalDate> known() {
        java.util.TreeSet<LocalDate> out = new java.util.TreeSet<>(Comparator.reverseOrder());
        out.add(LocalDate.now(ac.zone()));
        for (String day : days.getKeys(false)) out.add(LocalDate.parse(day));
        return List.copyOf(out);
    }

    public List<String> lines(LocalDate day) {
        List<String> out = new ArrayList<>();
        ConfigurationSection checks = days.getConfigurationSection(day + ".checks");
        Map<String, Integer> players = new TreeMap<>();
        List<String> names = checks == null ? List.of() : new ArrayList<>(checks.getKeys(false));
        for (String check : names) for (String player : checks.getStringList(check + ".players")) players.merge(player, 1, Integer::sum);
        List<String> bans = days.getStringList(day + ".bans"), unbans = days.getStringList(day + ".unbans");
        out.add("<#9aa3b2>Замечено игроков: <white>" + players.size());
        out.add("<#9aa3b2>Забанено: <#ff425c>" + bans.size() + "<white>" + some(bans));
        if (!unbans.isEmpty()) out.add("<#9aa3b2>Разбанено: <#55ef8c>" + unbans.size() + "<white>" + some(unbans));
        if (day.equals(LocalDate.now(ac.zone()))) {
            List<String> edge = ac.agent().all().stream().filter(d -> !d.episodes.isEmpty() && ac.agent().percent(d) >= 50)
                    .sorted(Comparator.comparingInt((Agent.Dossier d) -> ac.agent().percent(d)).reversed()).limit(5)
                    .map(d -> d.name + " " + ac.agent().percent(d) + "%").toList();
            out.add("<#9aa3b2>На грани бана: " + (edge.isEmpty() ? "<#55ef8c>никого" : "<#ffd34d>" + String.join(", ", edge)));
        }
        if (names.isEmpty()) {
            out.add("<#9aa3b2>Проверки не срабатывали");
            return out;
        }
        out.add("<#9aa3b2>Чаще всего срабатывали:");
        names.stream().sorted(Comparator.comparingInt((String check) -> checks.getInt(check + ".count")).reversed()).limit(5)
                .forEach(check -> out.add("<#ffb347>  " + Messages.title(check) + " <white>" + checks.getInt(check + ".count")
                        + " <#5b6170>(игроков: " + checks.getStringList(check + ".players").size() + ")"));
        return out;
    }

    private static String some(List<String> names) {
        if (names.isEmpty()) return "";
        List<String> unique = names.stream().distinct().toList();
        return ": " + String.join(", ", unique.subList(0, Math.min(5, unique.size()))) + (unique.size() > 5 ? " и ещё " + (unique.size() - 5) : "");
    }
}
