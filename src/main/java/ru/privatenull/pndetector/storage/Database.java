package ru.privatenull.pndetector.storage;

import org.bukkit.configuration.file.FileConfiguration;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class Database {
    public static final String PLAYERS = "players", DAYS = "days";

    private interface Task {
        void run() throws Exception;
    }

    private final Logger log;
    private final Storage storage;
    private final String type;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "pnDetector storage");
        thread.setDaemon(true);
        return thread;
    });
    private long warnedAt;

    public Database(FileConfiguration config, Path folder, Logger log) {
        this.log = log;
        FileStorage files = new FileStorage(folder);
        String wanted = config.getString("storage.type", "files").toLowerCase(java.util.Locale.ROOT);
        Storage opened = files;
        try {
            opened = open(wanted, config, folder, files);
            if (opened != files) copy(files, opened);
        } catch (Exception | LinkageError ex) {
            log.severe("База данных " + wanted + " недоступна, данные хранятся в файлах: " + ex.getMessage());
            wanted = "files";
            opened = files;
        }
        this.storage = opened;
        this.type = wanted;
        log.info("Хранилище: " + wanted);
    }

    private static Storage open(String type, FileConfiguration config, Path folder, FileStorage files) throws Exception {
        String name = config.getString("storage.table", "pndetector").replaceAll("[^A-Za-z0-9_]", "_");
        String at = "storage." + type + ".";
        return switch (type) {
            case "sqlite" -> {
                if (System.getProperty("org.sqlite.tmpdir") == null) System.setProperty("org.sqlite.tmpdir", folder.toAbsolutePath().toString());
                yield SqlStorage.sqlite(folder.resolve("data.db"), name);
            }
            case "mysql", "mariadb" -> SqlStorage.mysql(config.getString("storage.mysql.host", "localhost"), config.getInt("storage.mysql.port", 3306),
                    config.getString("storage.mysql.database", "minecraft"), config.getString("storage.mysql.user", ""),
                    config.getString("storage.mysql.password", ""), config.getBoolean("storage.mysql.ssl"), name);
            case "redis" -> new RedisStorage(config.getString(at + "host", "localhost"), config.getInt(at + "port", 6379), config.getString(at + "user", ""),
                    config.getString(at + "password", ""), config.getInt(at + "database"), name);
            case "mongodb" -> new MongoStorage(config.getString(at + "uri", "mongodb://localhost:27017"), config.getString(at + "database", "minecraft"), name,
                    folder.resolve("drivers"), Path.of("libraries", "org", "mongodb"));
            case "files" -> files;
            default -> throw new IllegalArgumentException("неизвестный тип, нужен files, sqlite, mysql, redis или mongodb");
        };
    }

    private void copy(FileStorage from, Storage to) throws Exception {
        if (!to.all(PLAYERS).isEmpty()) return;
        int count = 0;
        for (String kind : new String[]{PLAYERS, DAYS}) {
            for (Map.Entry<String, String> entry : from.all(kind).entrySet()) {
                to.put(kind, entry.getKey(), entry.getValue());
                count++;
            }
        }
        if (count > 0) log.info("Из файлов в базу перенесено записей: " + count);
    }

    public String type() {
        return type;
    }

    public boolean shared() {
        return storage.shared();
    }

    public Map<String, String> all(String kind) {
        try {
            return storage.all(kind);
        } catch (Exception ex) {
            log.log(Level.SEVERE, "Не удалось прочитать данные из хранилища " + type, ex);
            return new HashMap<>();
        }
    }

    public void put(String kind, String id, String value) {
        submit(() -> storage.put(kind, id, value));
    }

    public void delete(String kind, String id) {
        submit(() -> storage.delete(kind, id));
    }

    public void get(String kind, String id, Consumer<String> then) {
        submit(() -> then.accept(storage.get(kind, id)));
    }

    private void submit(Task task) {
        if (worker.isShutdown()) return;
        worker.execute(() -> {
            try {
                task.run();
            } catch (Exception | LinkageError ex) {
                if (System.currentTimeMillis() - warnedAt < 60_000) return;
                warnedAt = System.currentTimeMillis();
                log.warning("Хранилище " + type + " не отвечает: " + ex.getMessage());
            }
        });
    }

    public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) log.warning("Не все данные успели сохраниться");
            storage.close();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.warning("Хранилище закрылось с ошибкой: " + ex.getMessage());
        }
    }
}
