package ru.privatenull.pndetector.ui;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.PlayerData;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public final class Watch implements Listener {
    private final PnDetector ac;
    private final NamespacedKey key;
    private final Map<UUID, UUID> targets = new HashMap<>();

    public Watch(PnDetector ac) {
        this.ac = ac;
        this.key = new NamespacedKey(ac, "watch");
    }

    public void start(Player staff, Player target) {
        if (staff == target) {
            say(staff, "<gray>За собой наблюдать нельзя.");
            return;
        }
        ac.replay().stop(staff);
        enter(staff);
        targets.put(staff.getUniqueId(), target.getUniqueId());
        staff.teleport(near(target));
        say(staff, "<gray>Вы наблюдаете за <white><player></white>. Вернуться обратно: <#55ef8c><click:run_command:'/pndetector back'>/pndetector back</click>", "player", target.getName());
    }

    public UUID target(Player staff) {
        return targets.get(staff.getUniqueId());
    }

    public void enter(Player staff) {
        targets.remove(staff.getUniqueId());
        var saved = staff.getPersistentDataContainer();
        if (!saved.has(key, PersistentDataType.STRING)) {
            Location at = staff.getLocation();
            saved.set(key, PersistentDataType.STRING, String.format(Locale.ROOT, "%s;%f;%f;%f;%f;%f;%s", at.getWorld().getUID(),
                    at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch(), staff.getGameMode()));
        }
        staff.setGameMode(GameMode.SPECTATOR);
    }

    private static Location near(Player target) {
        Location at = target.getLocation();
        at.setPitch(0);
        Location spot = at.clone().subtract(at.getDirection().multiply(3)).add(0, 1, 0);
        spot.setPitch(15);
        return spot;
    }

    public boolean stop(Player staff) {
        targets.remove(staff.getUniqueId());
        var saved = staff.getPersistentDataContainer();
        String text = saved.get(key, PersistentDataType.STRING);
        if (text == null) return false;
        saved.remove(key);
        String[] v = text.split(";");
        World world = Bukkit.getWorld(UUID.fromString(v[0]));
        if (world != null) staff.teleport(new Location(world, Double.parseDouble(v[1]), Double.parseDouble(v[2]), Double.parseDouble(v[3]),
                Float.parseFloat(v[4]), Float.parseFloat(v[5])));
        staff.setGameMode(GameMode.valueOf(v[6]));
        return true;
    }

    public void stopAll() {
        for (Player staff : Bukkit.getOnlinePlayers()) stop(staff);
    }

    public void tick() {
        for (UUID id : List.copyOf(targets.keySet())) {
            Player staff = Bukkit.getPlayer(id), target = Bukkit.getPlayer(targets.get(id));
            if (staff == null || staff.getGameMode() != GameMode.SPECTATOR) {
                targets.remove(id);
                if (staff != null) staff.getPersistentDataContainer().remove(key);
                continue;
            }
            if (target == null) {
                staff.sendActionBar(Component.text("Игрок вышел. Вернуться: /pndetector back", NamedTextColor.GRAY));
                continue;
            }
            if (target.getWorld() != staff.getWorld() || target.getLocation().distanceSquared(staff.getLocation()) > 100 * 100) staff.teleport(near(target));
            PlayerData data = ac.data(target);
            int percent = ac.percent(target);
            double average = data == null ? -1 : data.actions.average();
            Component line = Component.text(target.getName(), NamedTextColor.WHITE)
                    .append(Component.text("  Подозрение ", NamedTextColor.GRAY)).append(Component.text(percent + "%", Messages.danger(percent / 100.0)))
                    .append(Component.text("  Удары ", NamedTextColor.GRAY))
                    .append(average < 0 ? Component.text("ещё не было", NamedTextColor.DARK_GRAY)
                            : Component.text(String.format(Locale.ROOT, "%.2f", average), Messages.danger(average)))
                    .append(Component.text("  Ping ", NamedTextColor.GRAY)).append(Component.text(target.getPing(), NamedTextColor.WHITE));
            staff.sendActionBar(line);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTask(ac, () -> {
            if (e.getPlayer().isOnline() && !targets.containsKey(e.getPlayer().getUniqueId())) stop(e.getPlayer());
        });
    }

    private void say(Player player, String text, String... values) {
        player.sendMessage(ac.messages().line("<prefix>" + text, values));
    }
}
