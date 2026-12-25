package ru.privatenull.pndetector.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Stream;

public final class Disk {
    private static final int MOST = 20_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Path logs;
    private final ZoneId zone;
    private final Logger log;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private int skipped;
    private boolean failed;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "pnDetector disk");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });

    public Disk(Path folder, ZoneId zone, int keepDays, Logger log) {
        this.logs = folder.resolve("logs");
        this.zone = zone;
        this.log = log;
        worker.scheduleWithFixedDelay(this::flush, 3, 3, TimeUnit.SECONDS);
        worker.scheduleWithFixedDelay(() -> clean(keepDays), 1, 720, TimeUnit.MINUTES);
    }

    public void line(String text) {
        String line = LocalDateTime.now(zone).format(TIME) + " " + text + "\n";
        synchronized (lines) {
            if (lines.size() < MOST) lines.addLast(line);
            else skipped++;
        }
    }

    public void run(Runnable task) {
        try {
            worker.execute(() -> {
                try {
                    task.run();
                } catch (RuntimeException ex) {
                    log.warning("Ошибка записи на диск: " + ex);
                }
            });
        } catch (RejectedExecutionException closed) {
            task.run();
        }
    }

    private void flush() {
        StringBuilder text = new StringBuilder();
        synchronized (lines) {
            while (!lines.isEmpty()) text.append(lines.removeFirst());
            if (skipped > 0) text.append("пропущено строк: ").append(skipped).append('\n');
            skipped = 0;
        }
        if (text.isEmpty()) return;
        try {
            Files.createDirectories(logs);
            Files.writeString(logs.resolve(LocalDate.now(zone) + ".log"), text, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            failed = false;
        } catch (IOException | RuntimeException ex) {
            if (!failed) log.warning("Не удалось записать лог: " + ex);
            failed = true;
        }
    }

    private void clean(int keepDays) {
        if (keepDays <= 0 || !Files.isDirectory(logs)) return;
        LocalDate oldest = LocalDate.now(zone).minusDays(keepDays);
        List<Path> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(logs)) {
            files.forEach(found::add);
            for (Path file : found) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".log")) continue;
                try {
                    if (LocalDate.parse(name.substring(0, name.length() - 4)).isBefore(oldest)) Files.deleteIfExists(file);
                } catch (DateTimeParseException foreign) {
                    continue;
                }
            }
        } catch (IOException | RuntimeException ex) {
            log.warning("Старые логи не удалены: " + ex);
        }
    }

    public static void replace(Path file, String text) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.toAbsolutePath().getParent());
        Files.writeString(temp, text);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public void close() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(10, TimeUnit.SECONDS)) log.warning("Не всё успело записаться на диск");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        flush();
    }
}
