package ru.privatenull.pndetector.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.EnderDragon;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.util.BoundingBox;

import java.util.HashMap;
import java.util.Map;

public final class EntityHistory {
    private static final int SIZE = 80;
    private static final int INTERPOLATION = 8;

    private static final class Track {
        public final BoundingBox[] boxes = new BoundingBox[SIZE];
        public final int[] ticks = new int[SIZE];
        public int last;
    }

    private final Map<Integer, Track> tracks = new HashMap<>();

    public void record(int tick, java.util.function.Predicate<Player> fighting) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            record(player, tick);
            if (!fighting.test(player)) continue;
            for (Entity entity : player.getNearbyEntities(10, 10, 10)) {
                if (entity instanceof LivingEntity && !(entity instanceof Player)
                        && !(entity instanceof EnderDragon) && !(entity instanceof Shulker)) record(entity, tick);
            }
        }
        if (tick % 100 == 0) tracks.values().removeIf(track -> track.last < tick - SIZE);
    }

    private void record(Entity entity, int tick) {
        Track track = tracks.computeIfAbsent(entity.getEntityId(), id -> new Track());
        track.boxes[tick % SIZE] = entity.isInsideVehicle() || entity.isDead() ? null : entity.getBoundingBox();
        track.ticks[tick % SIZE] = tick;
        track.last = tick;
    }

    public BoundingBox at(int entityId, int tick) {
        Track track = tick < 0 ? null : tracks.get(entityId);
        return track == null || track.ticks[tick % SIZE] != tick ? null : track.boxes[tick % SIZE];
    }

    public BoundingBox possibleBox(int entityId, int ackedTick) {
        Track track = tracks.get(entityId);
        if (track == null || ackedTick < INTERPOLATION || track.last - ackedTick > SIZE - INTERPOLATION - 2) return null;
        BoundingBox out = null;
        for (int tick = ackedTick - INTERPOLATION; tick <= Math.min(ackedTick + 2, track.last); tick++) {
            BoundingBox box = track.boxes[tick % SIZE];
            if (box == null || track.ticks[tick % SIZE] != tick) return null;
            out = out == null ? box.clone() : out.union(box);
        }
        return out;
    }
}
