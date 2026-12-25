package ru.privatenull.pndetector.storage;

import java.util.Map;

public interface Storage extends AutoCloseable {
    Map<String, String> all(String kind) throws Exception;

    String get(String kind, String id) throws Exception;

    void put(String kind, String id, String value) throws Exception;

    void delete(String kind, String id) throws Exception;

    boolean shared();
}
