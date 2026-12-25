package ru.privatenull.pndetector.storage;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class RedisStorage implements Storage {
    private static final class Refused extends IOException {
        private Refused(String text) {
            super(text);
        }
    }

    private final String host, user, password, prefix;
    private final int port, database;
    private Socket socket;
    private InputStream in;
    private OutputStream out;

    public RedisStorage(String host, int port, String user, String password, int database, String prefix) throws IOException {
        this.host = host;
        this.port = port;
        this.user = user;
        this.password = password;
        this.database = database;
        this.prefix = prefix;
        run("PING");
    }

    private void connect() throws IOException {
        close();
        socket = new Socket();
        socket.connect(new InetSocketAddress(host, port), 5000);
        socket.setSoTimeout(15000);
        socket.setTcpNoDelay(true);
        in = new BufferedInputStream(socket.getInputStream());
        out = new BufferedOutputStream(socket.getOutputStream());
        if (!password.isEmpty()) {
            if (user.isEmpty()) send("AUTH", password);
            else send("AUTH", user, password);
        }
        if (database != 0) send("SELECT", String.valueOf(database));
    }

    private Object run(String... command) throws IOException {
        if (socket == null || socket.isClosed()) connect();
        try {
            return send(command);
        } catch (Refused refused) {
            throw refused;
        } catch (IOException lost) {
            connect();
            return send(command);
        }
    }

    private Object send(String... command) throws IOException {
        out.write(("*" + command.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
        for (String part : command) {
            byte[] bytes = part.getBytes(StandardCharsets.UTF_8);
            out.write(("$" + bytes.length + "\r\n").getBytes(StandardCharsets.US_ASCII));
            out.write(bytes);
            out.write('\r');
            out.write('\n');
        }
        out.flush();
        return reply();
    }

    private String line() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int c; (c = in.read()) != '\r'; ) {
            if (c < 0) throw new EOFException("Redis closed the connection");
            text.append((char) c);
        }
        if (in.read() != '\n') throw new IOException("Broken Redis reply");
        return text.toString();
    }

    private Object reply() throws IOException {
        String line = line();
        String rest = line.substring(1);
        switch (line.charAt(0)) {
            case '+':
                return rest;
            case ':':
                return Long.parseLong(rest);
            case '-':
                throw new Refused(rest);
            case '$': {
                int size = Integer.parseInt(rest);
                if (size < 0) return null;
                byte[] bytes = in.readNBytes(size);
                if (bytes.length < size || in.read() != '\r' || in.read() != '\n') throw new EOFException("Broken Redis reply");
                return new String(bytes, StandardCharsets.UTF_8);
            }
            case '*': {
                int count = Integer.parseInt(rest);
                List<Object> list = new ArrayList<>();
                for (int i = 0; i < count; i++) list.add(reply());
                return list;
            }
            default:
                throw new IOException("Broken Redis reply");
        }
    }

    private String key(String kind) {
        return prefix + ":" + kind;
    }

    @Override
    public Map<String, String> all(String kind) throws IOException {
        List<?> pairs = (List<?>) run("HGETALL", key(kind));
        Map<String, String> found = new HashMap<>();
        for (int i = 0; i + 1 < pairs.size(); i += 2) found.put((String) pairs.get(i), (String) pairs.get(i + 1));
        return found;
    }

    @Override
    public String get(String kind, String id) throws IOException {
        return (String) run("HGET", key(kind), id);
    }

    @Override
    public void put(String kind, String id, String value) throws IOException {
        run("HSET", key(kind), id, value);
    }

    @Override
    public void delete(String kind, String id) throws IOException {
        run("HDEL", key(kind), id);
    }

    @Override
    public boolean shared() {
        return true;
    }

    @Override
    public void close() throws IOException {
        if (socket != null) socket.close();
        socket = null;
    }
}
