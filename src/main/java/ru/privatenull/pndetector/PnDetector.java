package ru.privatenull.pndetector;

import ru.privatenull.pndetector.check.combat.ActionCheck;
import ru.privatenull.pndetector.check.inventory.ChestSwapCheck;
import ru.privatenull.pndetector.check.inventory.TotemCheck;
import ru.privatenull.pndetector.check.movement.GhostClimb;
import ru.privatenull.pndetector.check.movement.LagCheck;
import ru.privatenull.pndetector.check.movement.MovementCheck;
import ru.privatenull.pndetector.check.movement.Setback;
import ru.privatenull.pndetector.check.movement.TimerCheck;
import ru.privatenull.pndetector.core.Agent;
import ru.privatenull.pndetector.core.ClientLoop;
import ru.privatenull.pndetector.core.Compat;
import ru.privatenull.pndetector.core.EntityHistory;
import ru.privatenull.pndetector.core.PlayerData;
import ru.privatenull.pndetector.core.Violations;
import ru.privatenull.pndetector.core.WorldListener;
import ru.privatenull.pndetector.net.Ev;
import ru.privatenull.pndetector.net.PacketTap;
import ru.privatenull.pndetector.ui.Commands;
import ru.privatenull.pndetector.ui.Messages;
import ru.privatenull.pndetector.ui.Tags;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class PnDetector extends JavaPlugin implements Listener {
    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<>();
    private final Map<UUID, PermissionAttachment> granted = new HashMap<>();
    private final EntityHistory history = new EntityHistory();
    private final Violations violations = new Violations(this);
    private final ClientLoop loop = new ClientLoop(this);
    private WorldListener world;
    private PacketTap tap;
    private Agent agent;
    private Tags tags;
    private Messages messages;
    private ru.privatenull.pndetector.ui.Menu menu;
    private ru.privatenull.pndetector.ui.Watch watch;
    private ru.privatenull.pndetector.core.Session session;
    private ru.privatenull.pndetector.storage.Database database;
    private ru.privatenull.pndetector.storage.Disk disk;
    private java.time.ZoneId zone = java.time.ZoneId.systemDefault();
    private final ArrayDeque<String> visitors = new ArrayDeque<>();
    private ru.privatenull.pndetector.core.Recorder recorder;
    private ru.privatenull.pndetector.core.DayStats stats;
    private ru.privatenull.pndetector.ui.Replay replay;
    private final Set<UUID> firstRunTold = new HashSet<>();
    private long lastTickNanos;
    private int stallTick = -1000;
    private volatile int tick;
    private boolean libraryReady;
    private AutoCloseable updates;

    @Override
    public void onLoad() {
        try {
            libraryReady = org.pnfolder.pnlibrary.bukkit.bootstrap.PnLibraryBootstrap.ensureInstalled(this, "0.1.0-dev.10");
        } catch (Exception | LinkageError ex) {
            getLogger().log(java.util.logging.Level.WARNING, "pnLibrary не подготовлена", ex);
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        upgradeConfig();
        try {
            tap = new PacketTap(getLogger());
        } catch (ReflectiveOperationException | RuntimeException ex) {
            getLogger().log(java.util.logging.Level.SEVERE, "Версия сервера " + Bukkit.getVersion() + " не поддерживается", ex);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        prepareVia();
        applyDisguise();
        String place = getConfig().getString("timezone", "");
        if (!place.isBlank()) {
            try {
                zone = java.time.ZoneId.of(place.strip());
            } catch (java.time.DateTimeException ex) {
                getLogger().warning("Часовой пояс " + place + " не найден, используется " + zone);
            }
        }
        disk = new ru.privatenull.pndetector.storage.Disk(getDataFolder().toPath(), zone, getConfig().getInt("log-days", 30), getLogger());
        database = new ru.privatenull.pndetector.storage.Database(getConfig(), getDataFolder().toPath(), getLogger());
        world = new WorldListener(this);
        agent = new Agent(this);
        messages = new Messages(this);
        tags = new Tags(this, tap);
        recorder = new ru.privatenull.pndetector.core.Recorder(this);
        stats = new ru.privatenull.pndetector.core.DayStats(this);
        replay = new ru.privatenull.pndetector.ui.Replay(this, tap.fake);
        menu = new ru.privatenull.pndetector.ui.Menu(this);
        watch = new ru.privatenull.pndetector.ui.Watch(this);
        Commands commands = new Commands(this);
        getCommand("pndetector").setExecutor(commands);
        getCommand("pndetector").setTabCompleter(commands);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(world, this);
        getServer().getPluginManager().registerEvents(menu, this);
        getServer().getPluginManager().registerEvents(watch, this);
        getServer().getPluginManager().registerEvents(recorder, this);
        session = new ru.privatenull.pndetector.core.Session(this);
        session.load();
        Bukkit.getOnlinePlayers().forEach(this::track);
        if (!Bukkit.getOnlinePlayers().isEmpty()) {
            getLogger().info("Проверяю игроков: " + players.size() + " из " + Bukkit.getOnlinePlayers().size());
        }
        firstRunNotice(null);
        getServer().getScheduler().runTaskTimer(this, this::serverTick, 1, 1);
        getServer().getScheduler().runTaskTimer(this, this::minute, 1200, 1200);
        connectUpdates();
    }

    private void connectUpdates() {
        if (libraryReady) {
            try {
                updates = ru.privatenull.pndetector.core.Updates.register(this);
                return;
            } catch (RuntimeException | LinkageError ex) {
                getLogger().log(java.util.logging.Level.WARNING, "Не удалось подключиться к pnLibrary", ex);
            }
        }
        getLogger().warning("Автообновление выключено, античит работает без него.");
    }

    private void upgradeConfig() {
        var config = getConfig();
        var defaults = config.getDefaults();
        if (defaults == null) return;
        List<String> added = new ArrayList<>();
        for (String check : defaults.getConfigurationSection("checks").getKeys(false)) {
            if (!config.isSet("checks." + check)) added.add(check);
        }
        boolean listed = config.isSet("agent.indirect-checks");
        if (defaults.getKeys(true).stream().allMatch(config::isSet)) return;
        if (listed) {
            List<String> indirect = new ArrayList<>(config.getStringList("agent.indirect-checks"));
            for (String check : defaults.getStringList("agent.indirect-checks")) {
                if (added.contains(check) && !indirect.contains(check)) indirect.add(check);
            }
            config.set("agent.indirect-checks", indirect);
        }
        config.options().copyDefaults(true);
        saveConfig();
        reloadConfig();
    }

    public void applyDisguise() {
        tap.fake.fakeHealth = getConfig().getBoolean("decoy.fake-health", true);
        tap.fake.fakeItems = getConfig().getBoolean("decoy.fake-items", true);
    }

    private void prepareVia() {
        if (!getConfig().getBoolean("via-pings", true) || !Bukkit.getPluginManager().isPluginEnabled("ViaBackwards")
                || Compat.pingsReachOldClients()) return;
        if (Compat.enableOldPings()) getLogger().info("В ViaBackwards включено handle-pings-as-inv-acknowledgements: клиенты 1.16 проверяются полностью.");
    }

    @Override
    public void onDisable() {
        if (updates != null) {
            try {
                updates.close();
            } catch (Exception | LinkageError ex) {
                getLogger().log(java.util.logging.Level.FINE, "pnLibrary уже отключена", ex);
            }
            updates = null;
        }
        if (menu != null) menu.closeAll();
        if (replay != null) replay.stopAll();
        if (watch != null) watch.stopAll();
        if (stats != null) stats.save();
        if (session != null) session.save(players.values());
        for (PlayerData data : players.values()) {
            data.decoy.remove();
            if (data.fooled) data.decoy.reset();
        }
        players.values().forEach(PacketTap::eject);
        players.clear();
        granted.forEach((id, rights) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.removeAttachment(rights);
        });
        granted.clear();
        if (tags != null) tags.clear();
        if (agent != null) agent.save();
        if (database != null) database.close();
        if (disk != null) disk.close();
    }

    public boolean stalledRecently() {
        return tick - stallTick < 100;
    }

    public int tick() {
        return tick;
    }

    public EntityHistory history() {
        return history;
    }

    public Tags tags() {
        return tags;
    }

    public Agent agent() {
        return agent;
    }

    public ru.privatenull.pndetector.core.Recorder recorder() {
        return recorder;
    }

    public ru.privatenull.pndetector.core.DayStats stats() {
        return stats;
    }

    public ru.privatenull.pndetector.ui.Replay replay() {
        return replay;
    }

    public ru.privatenull.pndetector.storage.Disk disk() {
        return disk;
    }

    public java.time.ZoneId zone() {
        return zone;
    }

    public String date(String pattern, long millis) {
        return java.time.Instant.ofEpochMilli(millis).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern(pattern, Locale.ROOT));
    }

    public Collection<String> visitors() {
        return visitors;
    }

    public ru.privatenull.pndetector.storage.Database database() {
        return database;
    }

    public ru.privatenull.pndetector.core.Session session() {
        return session;
    }

    public ru.privatenull.pndetector.ui.Menu menu() {
        return menu;
    }

    public ru.privatenull.pndetector.ui.Watch watch() {
        return watch;
    }

    public Messages messages() {
        return messages;
    }

    public WorldListener world() {
        return world;
    }

    public Violations violations() {
        return violations;
    }

    public void flag(PlayerData data, String check, String detail) {
        violations.flag(data, check, detail);
    }

    public boolean notified(Player player) {
        return violations.notified(player);
    }

    public void staff(String text) {
        violations.staff(text);
    }

    public void staff(net.kyori.adventure.text.Component message, String plain) {
        violations.staff(message, plain);
    }

    public void writeLog(String line) {
        violations.writeLog(line);
    }

    private void minute() {
        agent.minute();
        stats.minute();
        session.save(players.values());
        violations.decay();
    }

    public int percent(Player player) {
        PlayerData data = data(player);
        if (data == null) return computePercent(player);
        if (tick - data.percentAt >= 10 || tick < data.percentAt) {
            data.percent = computePercent(player);
            data.percentAt = tick;
        }
        return data.percent;
    }

    private int computePercent(Player player) {
        Agent.Dossier dossier = agent.get(player.getUniqueId());
        double proven = 0;
        if (dossier != null) {
            Agent.Verdict verdict = agent.judge(dossier);
            if (verdict.ban()) return 100;
            proven = Math.min(1, verdict.score() / getConfig().getDouble("agent.ban-score", 60));
        }
        PlayerData data = data(player);
        double now = data == null ? 0 : 0.5 * Math.max(data.actions.heat(), data.actions.neuro.heat());
        now += 0.1 * violations.heat(player.getUniqueId());
        return (int) Math.round(Math.min(0.99, 1 - (1 - proven) * (1 - Math.min(0.6, now))) * 100);
    }

    public PlayerData data(Player player) {
        return players.get(player.getUniqueId());
    }

    public boolean changedRecently(World w, int x, int y, int z) {
        return world.changedRecently(w, x, y, z);
    }

    public boolean normalTickRate() {
        return Compat.normalTickRate();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPreLogin(org.bukkit.event.player.AsyncPlayerPreLoginEvent e) {
        org.bukkit.BanEntry<?> ban = Compat.ownBan(e.getPlayerProfile(), e.getName());
        if (ban == null) return;
        e.disallow(org.bukkit.event.player.AsyncPlayerPreLoginEvent.Result.KICK_BANNED,
                messages.ban(e.getName(), ban.getReason() == null ? "" : ban.getReason(), ban.getExpiration()));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        track(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        players.remove(e.getPlayer().getUniqueId());
        tap.fake.bodies.remove(e.getPlayer().getEntityId());
        tap.forget(e.getPlayer().getUniqueId());
        granted.remove(e.getPlayer().getUniqueId());
        agent.save(e.getPlayer().getUniqueId());
        if (e.getPlayer().getName().matches("[A-Za-z0-9_]{3,16}")) {
            String visitor = e.getPlayer().getUniqueId() + " " + e.getPlayer().getName();
            visitors.remove(visitor);
            visitors.addFirst(visitor);
            if (visitors.size() > 40) visitors.removeLast();
        }
    }

    public void grant(Player player) {
        boolean listed = staff(player);
        PermissionAttachment old = granted.remove(player.getUniqueId());
        if (old != null) player.removeAttachment(old);
        if (listed) {
            PermissionAttachment rights = player.addAttachment(this, "pndetector.staff", true);
            rights.setPermission("pndetector.notify", true);
            rights.setPermission("pndetector.admin", true);
            granted.put(player.getUniqueId(), rights);
        }
        if (listed || old != null) player.updateCommands();
    }

    public boolean staff(Player player) {
        return getConfig().getStringList("staff").stream().anyMatch(player.getName()::equalsIgnoreCase);
    }

    public boolean exempt(Player player) {
        return getConfig().getStringList("exempt").stream().anyMatch(player.getName()::equalsIgnoreCase);
    }

    public Collection<PlayerData> tracked() {
        return players.values();
    }

    public void refresh() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            PlayerData data = data(player);
            if (data == null) {
                if (!exempt(player) && player.getUniqueId().getMostSignificantBits() != 0) track(player);
            } else if (exempt(player)) {
                data.decoy.reset();
                PacketTap.eject(data);
                players.remove(player.getUniqueId());
            } else if (data.player != player || !PacketTap.listening(data)) {
                track(player);
            }
        }
    }

    private void firstRunNotice(Player only) {
        if (!getConfig().getBoolean("first-run-notice", true)) return;
        var message = messages.firstRun();
        if (message == null) return;
        if (only == null) {
            getLogger().info("pnDetector " + getDescription().getVersion()
                    + ": первая версия плагина. Нашли баг или есть идея - напишите нам в Discord: " + getConfig().getString("messages.discord", "").strip());
            for (Player staff : Bukkit.getOnlinePlayers()) if (staff(staff) && firstRunTold.add(staff.getUniqueId())) staff.sendMessage(message);
        } else if (firstRunTold.add(only.getUniqueId())) {
            only.sendMessage(message);
        }
    }

    private void track(Player player) {
        grant(player);
        if (staff(player)) firstRunNotice(player);
        if (exempt(player)) return;
        if (player.getUniqueId().getMostSignificantBits() == 0) return;
        PlayerData data = new PlayerData(player, Compat.protocol(player), tap.hasTickEnd(), Compat.pingsReachOldClients());
        if (data.shortPing() && data.protocol >= PlayerData.V1_16_4 && data.basicOnly()) {
            getLogger().warning(player.getName() + " играет со старой версии, проверки урезаны. Для полных включите "
                    + "handle-pings-as-inv-acknowledgements в plugins/ViaBackwards/config.yml и перезапустите сервер.");
        }
        data.setback = new Setback(this, data);
        data.lag = new LagCheck(this, data);
        tap.fake.bodies.add(player.getEntityId());
        data.climb = new GhostClimb(this, data);
        data.decoy = new ru.privatenull.pndetector.check.combat.DecoyCheck(this, data, tap.fake);
        data.bow = new ru.privatenull.pndetector.check.combat.BowGuard(this, data);
        data.movement = new MovementCheck(this, data);
        data.actions = new ActionCheck(this, data);
        data.timer = new TimerCheck(this, data);
        data.totems = new TotemCheck(this, data);
        data.chest = new ChestSwapCheck(this, data);
        try {
            tap.inject(data);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            getLogger().log(java.util.logging.Level.WARNING, "Не удалось подключиться к " + player.getName(), ex);
            return;
        }
        data.sprinting = player.isSprinting();
        players.put(player.getUniqueId(), data);
        session.restore(data);
        agent.seen(player);
    }

    private void serverTick() {
        tick++;
        long now = System.nanoTime();
        if (lastTickNanos != 0 && now - lastTickNanos > 400_000_000L) stallTick = tick;
        lastTickNanos = now;
        history.record(tick, player -> {
            PlayerData data = players.get(player.getUniqueId());
            return data != null && data.actions.sinceHit() < 200;
        });
        loop.pingSent(tick);
        for (PlayerData data : players.values()) {
            if (!data.player.isOnline()) continue;
            try {
                tap.ping(data, tick);
                for (Ev event; (event = data.queue.poll()) != null; ) loop.handle(data, event);
                data.movement.vehicle();
                data.totems.resolve();
                data.chest.resolve();
                data.climb.tick();
                data.decoy.tick();
                data.bow.tick();
                data.film.tick(tick);
                data.setback.apply();
            } catch (ReflectiveOperationException | RuntimeException ex) {
                getLogger().log(java.util.logging.Level.WARNING, "Ошибка проверки " + data.player.getName(), ex);
                data.grace(40);
            }
        }
        tags.tick();
        recorder.tick();
        replay.tick();
        if (tick % 20 == 0) {
            world.cleanup(tick);
            refresh();
        }
        if (tick % 10 == 0) {
            watch.tick();
            menu.tick();
        }
    }
}
