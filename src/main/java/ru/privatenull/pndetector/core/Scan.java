package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.PnDetector;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.util.BoundingBox;

import java.util.Set;

public final class Scan {
    public boolean support;
    public boolean soft;
    public boolean floor;
    public boolean web;
    public boolean springy;
    public boolean liquid;
    public boolean climb;
    public boolean loaded = true;
    public float slipperiness = 0.6f;

    public static Scan of(PnDetector ac, PlayerData data, World world, BoundingBox feet, double below) {
        return of(ac, data, world, feet, below, feet.getMinY());
    }

    public static Scan of(PnDetector ac, PlayerData data, World world, BoundingBox feet, double below, double top) {
        Scan out = new Scan();
        BoundingBox zone = new BoundingBox(feet.getMinX() - 0.06, feet.getMinY() - below, feet.getMinZ() - 0.06,
                feet.getMaxX() + 0.06, feet.getMinY() + 0.05, feet.getMaxZ() + 0.06);
        int minX = floor(zone.getMinX()), maxX = floor(zone.getMaxX());
        int minZ = floor(zone.getMinZ()), maxZ = floor(zone.getMaxZ());
        int minY = floor(feet.getMinY() - Math.max(below, 0.5) - 0.51), maxY = floor(feet.getMaxY());
        if (maxX - minX > 12 || maxZ - minZ > 12 || maxY - minY > 24) {
            out.support = out.floor = out.soft = true;
            return out;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                    out.loaded = false;
                    return out;
                }
                for (int y = minY; y <= maxY; y++) {
                    out.block(ac, data, world, x, y, z, zone, feet, top + 0.05);
                }
            }
        }
        return out;
    }

    private void block(PnDetector ac, PlayerData data, World world, int x, int y, int z, BoundingBox zone, BoundingBox feet, double top) {
        BoundingBox cube = new BoundingBox(x, y, z, x + 1, y + 1, z + 1);
        if ((ac.changedRecently(world, x, y, z) || data.ghostBlocks.containsKey(key(x, y, z)))
                && new BoundingBox(x, y, z, x + 1, y + 1.5, z + 1).overlaps(zone)) {
            support = floor = true;
        }
        Block block = world.getBlockAt(x, y, z);
        Material type = block.getType();
        if (type.isAir()) return;

        boolean touches = cube.overlaps(feet);
        boolean under = y <= floor(feet.getMinY() + 0.05) && y >= floor(feet.getMinY() - 0.51);
        if (under) {
            if (type.isBlock()) slipperiness = Math.max(slipperiness, type.getSlipperiness());
            if (type == Material.SLIME_BLOCK || type == Material.HONEY_BLOCK || Tag.BEDS.isTagged(type)) springy = true;
        }
        BlockData state = block.getBlockData();
        if (touches) {
            if (type == Material.WATER || type == Material.LAVA || type == Material.BUBBLE_COLUMN
                    || type == Material.KELP || type == Material.KELP_PLANT || type == Material.SEAGRASS
                    || type == Material.TALL_SEAGRASS || state instanceof Waterlogged w && w.isWaterlogged()) {
                liquid = soft = true;
            }
            if (type == Material.COBWEB && cube.overlaps(feet.clone().expand(-0.1))) web = true;
            if (type == Material.COBWEB || type == Material.POWDER_SNOW || type == Material.SWEET_BERRY_BUSH) soft = true;
        }
        if ((touches || under) && (Tag.CLIMBABLE.isTagged(type) || type == Material.POWDER_SNOW)) soft = climb = true;
        if (type == Material.HONEY_BLOCK && cube.expand(0.1).overlaps(feet)) soft = true;
        if (state instanceof Openable || type == Material.MOVING_PISTON || Tag.SHULKER_BOXES.isTagged(type)) {
            if (cube.clone().expand(0.1).overlaps(zone)) support = floor = true;
            if (type == Material.MOVING_PISTON) soft = true;
        }
        if (!support || !floor) {
            for (BoundingBox part : block.getCollisionShape().getBoundingBoxes()) {
                if (!part.shift(x, y, z).overlaps(zone)) continue;
                support = true;
                if (part.getMaxY() <= top) floor = true;
            }
        }
    }

    private static final Set<String> SOLID = Set.of("SHULKER", "HAPPY_GHAST", "SULFUR_CUBE");

    public static boolean geyser(World world, BoundingBox feet) {
        if (GEYSER == null) return false;
        for (int x = floor(feet.getMinX()); x <= floor(feet.getMaxX()); x++) {
            for (int z = floor(feet.getMinZ()); z <= floor(feet.getMaxZ()); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                int y = floor(feet.getMinY());
                for (int down = 0; down < 40 && y - down >= world.getMinHeight(); down++) {
                    if (world.getBlockAt(x, y - down, z).getType() == GEYSER) return true;
                }
            }
        }
        return false;
    }

    private static final Material GEYSER = Material.getMaterial("POTENT_SULFUR");

    public static boolean entitySupport(World world, Entity self, BoundingBox feet) {
        for (Entity entity : world.getNearbyEntities(feet.clone().expand(1.5), e -> e != self)) {
            if (entity instanceof Boat || SOLID.contains(entity.getType().name())) return true;
        }
        return false;
    }

    public static boolean ceiling(World world, BoundingBox body, double height) {
        BoundingBox zone = new BoundingBox(body.getMinX(), body.getMaxY() - 0.1, body.getMinZ(),
                body.getMaxX(), body.getMaxY() + height, body.getMaxZ()).expand(0.3, 0, 0.3);
        for (int x = floor(zone.getMinX()); x <= floor(zone.getMaxX()); x++) {
            for (int z = floor(zone.getMinZ()); z <= floor(zone.getMaxZ()); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                for (int y = floor(zone.getMinY()); y <= floor(zone.getMaxY()); y++) {
                    if (!world.getBlockAt(x, y, z).getType().isAir()) return true;
                }
            }
        }
        return false;
    }

    public static boolean wall(World world, BoundingBox body, double dx, double dz) {
        BoundingBox zone = body.clone().union(body.clone().shift(dx, 0, dz)).expand(0.1, 0, 0.1);
        for (int x = floor(zone.getMinX()); x <= floor(zone.getMaxX()); x++) {
            for (int z = floor(zone.getMinZ()); z <= floor(zone.getMaxZ()); z++) {
                if (!world.isChunkLoaded(x >> 4, z >> 4)) return true;
                for (int y = floor(zone.getMinY() + 0.01); y <= floor(zone.getMaxY()); y++) {
                    if (!world.getBlockAt(x, y, z).isPassable()) return true;
                }
            }
        }
        return false;
    }

    public static int floor(double value) {
        return (int) Math.floor(value);
    }

    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFFF) << 38) | ((long) (z & 0x3FFFFFF) << 12) | (y & 0xFFF);
    }
}
