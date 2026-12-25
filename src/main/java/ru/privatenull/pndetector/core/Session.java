package ru.privatenull.pndetector.core;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import ru.privatenull.pndetector.PnDetector;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

public final class Session {
    private static final long FRESH = 30 * 60_000;

    private final PnDetector ac;
    private final File file;
    private YamlConfiguration loaded = new YamlConfiguration();

    public Session(PnDetector ac) {
        this.ac = ac;
        this.file = new File(ac.getDataFolder(), "session.yml");
    }

    public void save(Iterable<PlayerData> players) {
        String text = collect(players);
        ac.disk().run(() -> {
            try {
                ru.privatenull.pndetector.storage.Disk.replace(file.toPath(), text);
            } catch (IOException ex) {
                ac.getLogger().warning("Состояние не сохранено: " + ex);
            }
        });
    }

    private String collect(Iterable<PlayerData> players) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("saved", System.currentTimeMillis());
        ac.violations().save(y);
        y.set("tags-off", ac.tags().hidden().stream().map(UUID::toString).toList());
        for (PlayerData data : players) {
            String key = "players." + data.player.getUniqueId();
            y.set(key + ".hits", data.actions.hits());
            y.set(key + ".guilty", data.actions.jitter.guilty());
            y.set(key + ".fooled", data.fooled);
            y.set(key + ".points", data.decoy.points());
        }
        return y.saveToString();
    }

    public void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        if (System.currentTimeMillis() - y.getLong("saved") > FRESH) return;
        loaded = y;
        ac.violations().load(y);
        for (String id : y.getStringList("tags-off")) ac.tags().hidden().add(UUID.fromString(id));
    }

    public void restore(PlayerData data) {
        String key = "players." + data.player.getUniqueId();
        ConfigurationSection saved = loaded.getConfigurationSection(key);
        if (saved == null || System.currentTimeMillis() - loaded.getLong("saved") > FRESH) return;
        List<Double> hits = saved.getDoubleList("hits");
        if (saved.getBoolean("guilty")) {
            data.actions.hits().addAll(hits);
            data.actions.jitter.mark();
        }
        data.decoy.restore(saved.getDouble("points"), saved.getBoolean("fooled"));
        loaded.set(key, null);
    }

    public void forget(UUID id) {
        loaded.set("players." + id, null);
    }
}
