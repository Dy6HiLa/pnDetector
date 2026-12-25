package ru.privatenull.pndetector.core;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.UUID;

public final class Film {
    public static final int SIZE = 1200;
    public static final int SNEAK = 1, GLIDE = 2, SWIM = 4, SWING = 8;

    public final int[] ticks = new int[SIZE], hits = new int[SIZE];
    public final double[] x = new double[SIZE], y = new double[SIZE], z = new double[SIZE];
    public final float[] yaw = new float[SIZE], pitch = new float[SIZE];
    public final byte[] flags = new byte[SIZE];
    public final float[] health = new float[SIZE];

    public enum Kind {HIT, CRIT, HURT, EAT, DRINK, TOTEM, THROW, COPY, GEAR}

    public record Event(int tick, Kind kind, String text, double value, byte[] before, byte[] after) {}

    public final java.util.ArrayDeque<Event> events = new java.util.ArrayDeque<>();
    private final byte[][] worn = new byte[Recorder.SLOTS.length][];
    private final org.bukkit.Material[] types = new org.bukkit.Material[Recorder.SLOTS.length];

    private final PlayerData data;
    private UUID world;
    private int hit = -1;
    private boolean swung;

    public Film(PlayerData data) {
        this.data = data;
        Arrays.fill(ticks, -1);
    }

    public void hit(int entity) {
        hit = entity;
    }

    public void event(int tick, Kind kind, String text, double value) {
        events.addLast(new Event(tick, kind, text == null ? "" : text, value, new byte[0], new byte[0]));
    }

    public byte[][] gear(int tick) {
        byte[][] out = new byte[worn.length][];
        for (int slot = 0; slot < out.length; slot++) {
            byte[] item = worn[slot];
            for (Event e : events) {
                if (e.kind == Kind.GEAR && (int) e.value == slot && e.tick > tick) {
                    item = e.before;
                    break;
                }
            }
            out[slot] = item == null ? new byte[0] : item;
        }
        return out;
    }

    private void wear(int tick) {
        for (int slot = 0; slot < types.length; slot++) {
            if (slot > 1 && tick % 10 != 0 && types[slot] != null) continue;
            org.bukkit.inventory.ItemStack item = data.player.getInventory().getItem(Recorder.SLOTS[slot]);
            org.bukkit.Material type = item == null ? org.bukkit.Material.AIR : item.getType();
            if (type == types[slot]) continue;
            byte[] now = type.isAir() ? new byte[0] : item.serializeAsBytes(), before = worn[slot];
            if (before != null) events.addLast(new Event(tick, Kind.GEAR, "", slot, before, now));
            types[slot] = type;
            worn[slot] = now;
        }
        while (!events.isEmpty() && events.peekFirst().tick < tick - SIZE) events.removeFirst();
    }

    public void swing() {
        swung = true;
    }

    public void tick(int tick) {
        Player player = data.player;
        if (!player.getWorld().getUID().equals(world)) {
            world = player.getWorld().getUID();
            Arrays.fill(ticks, -1);
        }
        int i = tick % SIZE;
        Location at = player.getLocation();
        ticks[i] = tick;
        x[i] = data.positionKnown ? data.x : at.getX();
        y[i] = data.positionKnown ? data.y : at.getY();
        z[i] = data.positionKnown ? data.z : at.getZ();
        yaw[i] = data.positionKnown ? data.yaw : at.getYaw();
        pitch[i] = Math.max(-90, Math.min(90, data.positionKnown ? data.pitch : at.getPitch()));
        flags[i] = (byte) ((player.isSneaking() ? SNEAK : 0) | (player.isGliding() ? GLIDE : 0) | (player.isSwimming() ? SWIM : 0) | (swung ? SWING : 0));
        hits[i] = hit;
        health[i] = (float) player.getHealth();
        wear(tick);
        hit = -1;
        swung = false;
    }
}
