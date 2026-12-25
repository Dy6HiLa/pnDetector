package ru.privatenull.pndetector.storage;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

public final class SqlStorage implements Storage {
    private final String url, table, upsert;
    private final Properties login;
    private final boolean shared;
    private Connection connection;

    private SqlStorage(String driver, String url, Properties login, String table, boolean shared) throws Exception {
        Class.forName(driver);
        this.url = url;
        this.login = login;
        this.table = table;
        this.shared = shared;
        this.upsert = shared
                ? "INSERT INTO " + table + " (kind, id, value) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE value = VALUES(value)"
                : "INSERT INTO " + table + " (kind, id, value) VALUES (?, ?, ?) ON CONFLICT (kind, id) DO UPDATE SET value = excluded.value";
        try (Statement create = open().createStatement()) {
            create.executeUpdate("CREATE TABLE IF NOT EXISTS " + table + " (kind VARCHAR(16) NOT NULL, id VARCHAR(80) NOT NULL, value "
                    + (shared ? "MEDIUMTEXT" : "TEXT") + " NOT NULL, PRIMARY KEY (kind, id))" + (shared ? " DEFAULT CHARSET=utf8mb4" : ""));
        }
    }

    public static SqlStorage sqlite(java.nio.file.Path file, String table) throws Exception {
        return new SqlStorage("org.sqlite.JDBC", "jdbc:sqlite:" + file, new Properties(), table, false);
    }

    public static SqlStorage mysql(String host, int port, String database, String user, String password, boolean ssl, String table) throws Exception {
        Properties login = new Properties();
        login.setProperty("user", user);
        login.setProperty("password", password);
        login.setProperty("sslMode", ssl ? "REQUIRED" : "PREFERRED");
        login.setProperty("connectTimeout", "5000");
        login.setProperty("socketTimeout", "15000");
        login.setProperty("characterEncoding", "UTF-8");
        return new SqlStorage("com.mysql.cj.jdbc.Driver", "jdbc:mysql://" + host + ":" + port + "/" + database, login, table, true);
    }

    private Connection open() throws SQLException {
        if (connection != null && (shared ? connection.isValid(2) : !connection.isClosed())) return connection;
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {
                connection = null;
            }
        }
        connection = DriverManager.getConnection(url, login);
        if (!shared) {
            try (Statement setup = connection.createStatement()) {
                setup.execute("PRAGMA journal_mode=WAL");
                setup.execute("PRAGMA synchronous=NORMAL");
            }
        }
        return connection;
    }

    @Override
    public Map<String, String> all(String kind) throws SQLException {
        Map<String, String> out = new HashMap<>();
        try (PreparedStatement query = open().prepareStatement("SELECT id, value FROM " + table + " WHERE kind = ?")) {
            query.setString(1, kind);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) out.put(rows.getString(1), rows.getString(2));
            }
        }
        return out;
    }

    @Override
    public String get(String kind, String id) throws SQLException {
        try (PreparedStatement query = open().prepareStatement("SELECT value FROM " + table + " WHERE kind = ? AND id = ?")) {
            query.setString(1, kind);
            query.setString(2, id);
            try (ResultSet rows = query.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    @Override
    public void put(String kind, String id, String value) throws SQLException {
        try (PreparedStatement update = open().prepareStatement(upsert)) {
            update.setString(1, kind);
            update.setString(2, id);
            update.setString(3, value);
            update.executeUpdate();
        }
    }

    @Override
    public void delete(String kind, String id) throws SQLException {
        try (PreparedStatement update = open().prepareStatement("DELETE FROM " + table + " WHERE kind = ? AND id = ?")) {
            update.setString(1, kind);
            update.setString(2, id);
            update.executeUpdate();
        }
    }

    @Override
    public boolean shared() {
        return shared;
    }

    @Override
    public void close() throws SQLException {
        if (connection != null) connection.close();
    }
}
