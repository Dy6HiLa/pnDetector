package ru.privatenull.pndetector.storage;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

public final class MongoStorage implements Storage {
    private final URLClassLoader loader;
    private final Object client, collection, upsert;
    private final Class<?> document, bson;
    private final Method find, replace, remove;

    public MongoStorage(String uri, String database, String name, Path... places) throws Exception {
        loader = new URLClassLoader(drivers(places), MongoStorage.class.getClassLoader());
        try {
            Class<?> clients = loader.loadClass("com.mongodb.client.MongoClients");
            document = loader.loadClass("org.bson.Document");
            bson = loader.loadClass("org.bson.conversions.Bson");
            Class<?> options = loader.loadClass("com.mongodb.client.model.ReplaceOptions");
            Class<?> collections = loader.loadClass("com.mongodb.client.MongoCollection");
            client = call(clients.getMethod("create", String.class), null, uri);
            Object base = call(loader.loadClass("com.mongodb.client.MongoClient").getMethod("getDatabase", String.class), client, database);
            collection = call(loader.loadClass("com.mongodb.client.MongoDatabase").getMethod("getCollection", String.class), base, name);
            upsert = options.getMethod("upsert", boolean.class).invoke(options.getConstructor().newInstance(), true);
            find = collections.getMethod("find", bson);
            replace = collections.getMethod("replaceOne", bson, Object.class, options);
            remove = collections.getMethod("deleteOne", bson);
            get("check", "check");
        } catch (Exception ex) {
            loader.close();
            throw ex;
        }
    }

    private static URL[] drivers(Path... places) throws Exception {
        Map<String, Path> newest = new HashMap<>();
        for (Path place : places) {
            if (!Files.isDirectory(place)) continue;
            List<Path> jars;
            try (Stream<Path> files = Files.walk(place)) {
                jars = files.filter(file -> file.getFileName().toString().matches("(mongodb-driver-sync|mongodb-driver-core|bson|bson-record-codec)-\\d.*\\.jar")).toList();
            }
            for (Path jar : jars) {
                String file = jar.getFileName().toString();
                newest.merge(file.replaceFirst("-\\d.*$", ""), jar, (a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()) >= 0 ? a : b);
            }
        }
        for (String part : List.of("mongodb-driver-sync", "mongodb-driver-core", "bson")) {
            if (!newest.containsKey(part)) throw new ClassNotFoundException("нет файла " + part + "-<версия>.jar в папке plugins/pnDetector/drivers");
        }
        List<URL> urls = new ArrayList<>();
        for (Path jar : newest.values()) urls.add(jar.toUri().toURL());
        return urls.toArray(URL[]::new);
    }

    private static Object call(Method method, Object target, Object... args) throws Exception {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof Exception cause) throw cause;
            throw ex;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> of(Map<String, Object> values) throws Exception {
        return (Map<String, Object>) document.getConstructor(Map.class).newInstance(values);
    }

    private Map<String, Object> key(String kind, String id) throws Exception {
        return of(Map.of("_id", kind + ":" + id));
    }

    private Iterable<?> search(Object filter) throws Exception {
        return (Iterable<?>) call(find, collection, filter);
    }

    @Override
    public Map<String, String> all(String kind) throws Exception {
        Map<String, String> out = new HashMap<>();
        for (Object found : search(of(Map.of("kind", kind)))) {
            Map<?, ?> row = (Map<?, ?>) found;
            out.put(String.valueOf(row.get("id")), String.valueOf(row.get("value")));
        }
        return out;
    }

    @Override
    public String get(String kind, String id) throws Exception {
        for (Object found : search(key(kind, id))) return String.valueOf(((Map<?, ?>) found).get("value"));
        return null;
    }

    @Override
    public void put(String kind, String id, String value) throws Exception {
        call(replace, collection, key(kind, id), of(Map.of("_id", kind + ":" + id, "kind", kind, "id", id, "value", value)), upsert);
    }

    @Override
    public void delete(String kind, String id) throws Exception {
        call(remove, collection, key(kind, id));
    }

    @Override
    public boolean shared() {
        return true;
    }

    @Override
    public void close() throws Exception {
        ((AutoCloseable) client).close();
        loader.close();
    }
}
