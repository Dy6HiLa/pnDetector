package ru.privatenull.pndetector.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class FileStorage implements Storage {
    private final Path root;

    public FileStorage(Path root) {
        this.root = root;
    }

    private Path file(String kind, String id) {
        return root.resolve(kind).resolve(id.replaceAll("[^A-Za-z0-9._-]", "_") + ".yml");
    }

    @Override
    public Map<String, String> all(String kind) throws IOException {
        Map<String, String> out = new HashMap<>();
        Path folder = root.resolve(kind);
        if (!Files.isDirectory(folder)) return out;
        List<Path> found;
        try (Stream<Path> list = Files.list(folder)) {
            found = list.filter(path -> path.getFileName().toString().endsWith(".yml")).toList();
        }
        for (Path path : found) {
            String name = path.getFileName().toString();
            out.put(name.substring(0, name.length() - 4), Files.readString(path));
        }
        return out;
    }

    @Override
    public String get(String kind, String id) throws IOException {
        Path file = file(kind, id);
        return Files.exists(file) ? Files.readString(file) : null;
    }

    @Override
    public void put(String kind, String id, String value) throws IOException {
        Disk.replace(file(kind, id), value);
    }

    @Override
    public void delete(String kind, String id) throws IOException {
        Files.deleteIfExists(file(kind, id));
    }

    @Override
    public boolean shared() {
        return false;
    }

    @Override
    public void close() {
    }
}
