package ru.privatenull.pndetector.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class Clip {
    private static final int VERSION = 2;

    public record Event(int tick, int actor, Film.Kind kind, String text, double value, byte[] item) {}

    public static final class Actor {
        public UUID id;
        public String name;
        public int entity;
        public byte[][] gear = new byte[6][0];
        public double[] x, y, z;
        public float[] yaw, pitch;
        public byte[] flags;
        public int[] hits;
        public float[] health;

        public Actor(int length) {
            x = new double[length];
            y = new double[length];
            z = new double[length];
            yaw = new float[length];
            pitch = new float[length];
            flags = new byte[length];
            hits = new int[length];
            health = new float[length];
        }
    }

    public long time;
    public UUID world;
    public String check;
    public int length, mark;
    public int begin;
    public final List<Event> events = new ArrayList<>();
    public final List<Actor> actors = new ArrayList<>();

    public Actor suspect() {
        return actors.get(0);
    }

    public void write(DataOutputStream out) throws IOException {
        out.writeInt(VERSION);
        out.writeLong(time);
        id(out, world);
        out.writeUTF(check);
        out.writeInt(length);
        out.writeInt(mark);
        out.writeInt(begin);
        out.writeInt(actors.size());
        for (Actor a : actors) {
            id(out, a.id);
            out.writeUTF(a.name);
            out.writeInt(a.entity);
            for (byte[] item : a.gear) {
                out.writeInt(item.length);
                out.write(item);
            }
            for (int i = 0; i < length; i++) {
                out.writeDouble(a.x[i]);
                out.writeDouble(a.y[i]);
                out.writeDouble(a.z[i]);
                out.writeFloat(a.yaw[i]);
                out.writeFloat(a.pitch[i]);
                out.writeByte(a.flags[i]);
                out.writeInt(a.hits[i]);
                out.writeFloat(a.health[i]);
            }
        }
        out.writeInt(events.size());
        for (Event e : events) {
            out.writeInt(e.tick);
            out.writeByte(e.actor);
            out.writeUTF(e.kind.name());
            out.writeUTF(e.text);
            out.writeDouble(e.value);
            out.writeInt(e.item.length);
            out.write(e.item);
        }
    }

    static Clip head(DataInputStream in) throws IOException {
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IOException("другая версия записи");
        Clip head = new Clip();
        head.time = in.readLong();
        in.readLong();
        in.readLong();
        head.check = in.readUTF();
        head.length = in.readInt();
        in.readInt();
        if (version > 1) head.begin = in.readInt();
        head.mark = in.readInt();
        head.world = new UUID(in.readLong(), in.readLong());
        return head;
    }

    public static Clip read(DataInputStream in) throws IOException {
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IOException("другая версия записи");
        Clip clip = new Clip();
        clip.time = in.readLong();
        clip.world = new UUID(in.readLong(), in.readLong());
        clip.check = in.readUTF();
        clip.length = in.readInt();
        clip.mark = in.readInt();
        if (version > 1) clip.begin = in.readInt();
        int count = in.readInt();
        if (clip.length < 1 || clip.length > Film.SIZE || count < 1 || count > 100) throw new IOException("запись повреждена");
        for (int n = 0; n < count; n++) {
            Actor a = new Actor(clip.length);
            a.id = new UUID(in.readLong(), in.readLong());
            a.name = in.readUTF();
            a.entity = in.readInt();
            for (int i = 0; i < a.gear.length; i++) {
                int size = in.readInt();
                if (size < 0 || size > 1_000_000) throw new IOException("запись повреждена");
                a.gear[i] = in.readNBytes(size);
            }
            for (int i = 0; i < clip.length; i++) {
                a.x[i] = in.readDouble();
                a.y[i] = in.readDouble();
                a.z[i] = in.readDouble();
                a.yaw[i] = in.readFloat();
                a.pitch[i] = in.readFloat();
                a.flags[i] = in.readByte();
                a.hits[i] = in.readInt();
                a.health[i] = version > 1 ? in.readFloat() : -1;
            }
            clip.actors.add(a);
        }
        int total = version > 1 ? in.readInt() : 0;
        for (int n = 0; n < total; n++) {
            int tick = in.readInt(), actor = in.readByte();
            Film.Kind kind;
            try {
                kind = Film.Kind.valueOf(in.readUTF());
            } catch (IllegalArgumentException ex) {
                throw new IOException("запись повреждена");
            }
            String text = in.readUTF();
            double value = in.readDouble();
            int size = in.readInt();
            if (size < 0 || size > 1_000_000 || actor < 0 || actor >= count) throw new IOException("запись повреждена");
            clip.events.add(new Event(tick, actor, kind, text, value, in.readNBytes(size)));
        }
        return clip;
    }

    private static void id(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }
}
