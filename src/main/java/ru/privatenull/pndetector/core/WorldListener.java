package ru.privatenull.pndetector.core;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.check.inventory.TotemCheck;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class WorldListener implements Listener {
    private static final int CHANGE_MEMORY = 40;
    private static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH,
            BlockFace.EAST, BlockFace.WEST};

    private final PnDetector ac;
    private final Map<UUID, Map<Long, Integer>> changed = new HashMap<>();
    private final Map<UUID, Ores> ores = new HashMap<>();
    private final Map<UUID, Integer> inventoryMoves = new HashMap<>();
    private final Set<String> placedOres = new HashSet<>();
    private final Map<UUID, ArrayDeque<int[]>> chestTakes = new HashMap<>();

    private static final class Ores {
        public int stone;
        public final List<Location> veins = new ArrayList<>();
        public int hidden;
        public int reportedAt;
    }

    public WorldListener(PnDetector ac) {
        this.ac = ac;
    }

    public boolean changedRecently(World world, int x, int y, int z) {
        Map<Long, Integer> map = changed.get(world.getUID());
        return map != null && map.containsKey(Scan.key(x, y, z));
    }

    public void cleanup(int tick) {
        changed.values().forEach(map -> map.values().removeIf(until -> until < tick));
    }

    public String mining(UUID id) {
        Ores o = ores.get(id);
        return o == null ? "нет данных" : o.stone + " породы, " + o.hidden + " скрытых жил (алмазы/обломки)";
    }

    private void change(Block block) {
        changed.computeIfAbsent(block.getWorld().getUID(), id -> new HashMap<>())
                .put(Scan.key(block.getX(), block.getY(), block.getZ()), ac.tick() + CHANGE_MEMORY);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockPlaceEvent e) {
        if (!e.isCancelled()) change(e.getBlock());
        if (!e.isCancelled() && valuable(e.getBlock().getType()) && placedOres.size() < 10_000) {
            placedOres.add(where(e.getBlock()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockBreakEvent e) {
        change(e.getBlock());
        if (!e.isCancelled() && e.getPlayer().getGameMode() == GameMode.SURVIVAL) mined(e.getPlayer(), e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockDamageEvent e) {
        PlayerData data = ac.data(e.getPlayer());
        if (data != null) data.actions.serverDigSpeed(e.getBlock(), e.getBlock().getBreakSpeed(e.getPlayer()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(EntityChangeBlockEvent e) { change(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockFadeEvent e) { change(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockBurnEvent e) { change(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(LeavesDecayEvent e) { change(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockFormEvent e) { change(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(EntityExplodeEvent e) { e.blockList().forEach(this::change); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockExplodeEvent e) { e.blockList().forEach(this::change); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockPistonExtendEvent e) { piston(e.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(BlockPistonRetractEvent e) { piston(e.getBlock()); }

    private void piston(Block block) {
        for (Player player : block.getWorld().getPlayers()) {
            if (player.getLocation().distanceSquared(block.getLocation()) > 20 * 20) continue;
            PlayerData data = ac.data(player);
            if (data != null) data.grace(20 + data.pingTicks(ac.tick()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(PlayerRespawnEvent e) { grace(e.getPlayer()); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(PlayerChangedWorldEvent e) { grace(e.getPlayer()); }

    private void grace(Player player) {
        PlayerData data = ac.data(player);
        if (data != null) data.grace(100);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player) || player.getGameMode() == GameMode.CREATIVE) return;
        PlayerData data = ac.data(player);
        if (data == null || !Compat.HAS_INPUT || data.protocol < PlayerData.V1_21_2) return;
        boolean moving = Compat.movingKeys(player);
        int count = moving ? inventoryMoves.merge(player.getUniqueId(), 1, Integer::sum) : 0;
        if (!moving) {
            inventoryMoves.computeIfPresent(player.getUniqueId(), (id, n) -> n > 1 ? n - 1 : null);
        } else if (count >= 4) {
            inventoryMoves.put(player.getUniqueId(), 1);
            ac.flag(data, "InvMove", "клики в инвентаре с зажатыми клавишами движения");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(org.bukkit.event.entity.EntityPlaceEvent e) {
        PlayerData data = e.getPlayer() == null ? null : ac.data(e.getPlayer());
        if (data != null && e.getEntity() instanceof org.bukkit.entity.EnderCrystal) data.actions.crystalPlaced(e.getEntity().getEntityId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(PlayerRiptideEvent e) {
        PlayerData data = ac.data(e.getPlayer());
        if (data != null) data.movement.exempt.riptide(e.getItem());
    }

    private final Map<UUID, int[]> anchors = new HashMap<>();

    @EventHandler(priority = EventPriority.MONITOR)
    public void on(PlayerInteractEvent e) {
        Block block = e.getClickedBlock();
        if (block == null || block.getType() != Material.RESPAWN_ANCHOR || e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || block.getWorld().getEnvironment() == World.Environment.NETHER) return;
        PlayerData data = ac.data(e.getPlayer());
        if (data == null) return;
        int[] last = anchors.computeIfAbsent(e.getPlayer().getUniqueId(), id -> new int[]{-1000, 0, 0, 0, 0});
        boolean same = last[1] == block.getX() && last[2] == block.getY() && last[3] == block.getZ();
        if (e.getItem() != null && e.getItem().getType() == Material.GLOWSTONE) {
            last[0] = ac.tick();
            last[1] = block.getX();
            last[2] = block.getY();
            last[3] = block.getZ();
        } else if (same && last[0] > 0) {
            boolean instant = ac.tick() - last[0] <= 1 && data.lag.steady() && !ac.stalledRecently();
            last[0] = -1000;
            last[4] = instant ? last[4] + 1 : 0;
            if (last[4] >= 3) {
                last[4] = 1;
                ac.flag(data, "AnchorAura", "заряжает и взрывает якорь в один миг");
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void on(org.bukkit.event.entity.EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player player) || !(e.getProjectile() instanceof org.bukkit.entity.AbstractArrow arrow)) return;
        PlayerData data = ac.data(player);
        boolean bow = e.getBow() != null && e.getBow().getType() == Material.BOW;
        if (data != null) data.bow.shot(arrow, bow ? e.getForce() : 1);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void on(org.bukkit.event.entity.ProjectileLaunchEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.AbstractArrow arrow) || !(arrow.getShooter() instanceof Player player)) return;
        PlayerData data = ac.data(player);
        if (data != null) data.bow.shot(arrow, 1);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChestTake(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player) || !e.isShiftClick() || e.getClickedInventory() == null
                || e.getClickedInventory() != e.getInventory() || e.getCurrentItem() == null) return;
        PlayerData data = ac.data(player);
        if (data == null) return;
        ArrayDeque<int[]> takes = chestTakes.computeIfAbsent(player.getUniqueId(), id -> new ArrayDeque<>());
        takes.addLast(new int[]{ac.tick(), e.getSlot()});
        while (ac.tick() - takes.peekFirst()[0] > 3) takes.removeFirst();
        if (takes.size() < 8) return;
        int jumps = 0, last = -100;
        for (int[] take : takes) {
            int step = Math.abs(take[1] - last);
            if (step != 1 && step != 9) jumps++;
            last = take[1];
        }
        if (jumps >= 4) {
            takes.clear();
            ac.flag(data, "ChestStealer", "забирает содержимое сундука быстрее руки");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(EntityResurrectEvent e) {
        PlayerData data = e.getEntity() instanceof Player player ? ac.data(player) : null;
        if (data != null) data.totems.popped();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void on(PlayerSwapHandItemsEvent e) {
        if (totem(e.getOffHandItem())) totemPlaced(e.getPlayer(), TotemCheck.Way.SWAP);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTotemClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player)) return;
        boolean toHand = e.getClickedInventory() instanceof PlayerInventory && e.getSlot() == 40 && totem(e.getCursor());
        if (toHand) totemPlaced(player, TotemCheck.Way.CLICK);
        else if (e.getClick() == ClickType.SWAP_OFFHAND && totem(e.getCurrentItem())) totemPlaced(player, TotemCheck.Way.BUTTON);
    }

    private static boolean totem(ItemStack item) {
        return item != null && item.getType() == Material.TOTEM_OF_UNDYING;
    }

    private void totemPlaced(Player player, TotemCheck.Way way) {
        PlayerData data = ac.data(player);
        if (data != null) data.totems.placed(way);
    }

    private void mined(Player player, Block block) {
        Material type = block.getType();
        if (valuable(type)) {
            if (placedOres.remove(where(block))) return;
            Ores o = ores.computeIfAbsent(player.getUniqueId(), id -> new Ores());
            Location at = block.getLocation();
            boolean known = o.veins.stream().anyMatch(v -> v.getWorld() == at.getWorld() && v.distanceSquared(at) < 36);
            o.veins.add(at);
            if (o.veins.size() > 200) o.veins.remove(0);
            if (known) return;
            int open = 0;
            for (BlockFace face : FACES) if (!block.getRelative(face).getType().isOccluding()) open++;
            if (open > 2) return;
            o.hidden++;
            int min = ac.getConfig().getInt("xray.min-veins", 6);
            double perVein = (double) o.stone / o.hidden;
            if (o.hidden >= min && o.hidden >= o.reportedAt + 3
                    && perVein < ac.getConfig().getDouble("xray.blocks-per-vein", 22)) {
                o.reportedAt = o.hidden;
                PlayerData data = ac.data(player);
                if (data != null) {
                    ac.flag(data, "XRay", o.hidden + " скрытых жил на " + o.stone + " блоков породы");
                }
            }
        } else if (type.isOccluding() && (block.getY() < 20 || block.getWorld().getEnvironment() == World.Environment.NETHER)) {
            ores.computeIfAbsent(player.getUniqueId(), id -> new Ores()).stone++;
        }
    }

    private static boolean valuable(Material type) {
        return type == Material.DIAMOND_ORE || type == Material.DEEPSLATE_DIAMOND_ORE || type == Material.ANCIENT_DEBRIS;
    }

    private static String where(Block block) {
        return block.getWorld().getName() + ' ' + block.getX() + ' ' + block.getY() + ' ' + block.getZ();
    }
}
