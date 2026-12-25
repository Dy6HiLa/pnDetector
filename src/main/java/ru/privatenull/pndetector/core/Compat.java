package ru.privatenull.pndetector.core;

import org.bukkit.BanList;
import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

public final class Compat {
    public static final boolean HAS_INPUT = exists("org.bukkit.Input");
    private static final boolean HAS_TICK_MANAGER = exists("org.bukkit.ServerTickManager");
    private static final boolean HAS_PROFILE_BANS = exists("io.papermc.paper.ban.BanListType");

    public static final PotionEffectType JUMP_BOOST = effect("JUMP_BOOST", "JUMP");

    private static final Map<String, Optional<Attribute>> ATTRIBUTES = new HashMap<>();

    private Compat() {}

    public static double value(org.bukkit.entity.LivingEntity player, String name, double fallback) {
        Attribute attribute = ATTRIBUTES.computeIfAbsent(name, Compat::attribute).orElse(null);
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        return instance == null ? fallback : instance.getValue();
    }

    private static Optional<Attribute> attribute(String name) {
        for (String prefix : new String[]{"", "GENERIC_", "PLAYER_"}) {
            try {
                return Optional.of((Attribute) Attribute.class.getField(prefix + name).get(null));
            } catch (ReflectiveOperationException ignored) {
            }
        }
        return Optional.empty();
    }

    private static PotionEffectType effect(String... names) {
        for (String name : names) {
            try {
                return (PotionEffectType) PotionEffectType.class.getField(name).get(null);
            } catch (ReflectiveOperationException ignored) {
            }
        }
        throw new IllegalStateException("нет эффекта " + names[0]);
    }

    public static boolean normalTickRate() {
        return !HAS_TICK_MANAGER || Ticks.normal();
    }

    public static boolean sprintingAside(Player player) {
        return HAS_INPUT && player.isSprinting() && !player.isInWater() && !player.isGliding() && !player.isFlying()
                && !player.isInsideVehicle() && !Keys.forward(player);
    }

    public static boolean movingKeys(Player player) {
        return HAS_INPUT && Keys.moving(player);
    }

    private static final Set<Material> NEW_BLOCKS = newBlocks();

    private static Set<Material> newBlocks() {
        Pattern names = Pattern.compile("AMETHYST|CALCITE|TUFF|TINTED_GLASS|POWDER_SNOW|COPPER|LIGHTNING_ROD|DRIPSTONE|AZALEA"
                + "|CAVE_VINES|SPORE_BLOSSOM|GLOW_LICHEN|MOSS_|DRIPLEAF|HANGING_ROOTS|ROOTED_DIRT|DEEPSLATE|RAW_\\w+_BLOCK|CANDLE"
                + "|SCULK|^LIGHT$|MUD|MANGROVE|FROGLIGHT|FROGSPAWN|REINFORCED|BAMBOO_(?!SAPLING)|CHISELED_BOOKSHELF|CHERRY|PINK_PETALS"
                + "|TORCHFLOWER|PITCHER|SUSPICIOUS_(SAND|GRAVEL)|DECORATED_POT|SNIFFER|PIGLIN|HANGING_SIGN|CRAFTER|TRIAL_SPAWNER"
                + "|VAULT|HEAVY_CORE|PALE_|RESIN|CREAKING|EYEBLOSSOM|LEAF_LITTER|FIREFLY|WILDFLOWERS|DRY_GRASS|CACTUS_FLOWER"
                + "|^BUSH$|GHAST|_SHELF$|SULFUR|CINNABAR");
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (Material type : Material.values()) {
            if (!type.name().startsWith("LEGACY_") && type.isBlock() && names.matcher(type.name()).find()) out.add(type);
        }
        return out;
    }

    public static boolean newerThan116(Material type) {
        return NEW_BLOCKS.contains(type);
    }

    private static Class<?> via(String plugin, String name) throws ClassNotFoundException {
        org.bukkit.plugin.Plugin owner = Bukkit.getPluginManager().getPlugin(plugin);
        if (owner == null) throw new ClassNotFoundException(name);
        return Class.forName(name, true, owner.getClass().getClassLoader());
    }

    public static boolean pingsReachOldClients() {
        try {
            Object config = via("ViaBackwards", "com.viaversion.viabackwards.ViaBackwards").getMethod("getConfig").invoke(null);
            return (boolean) via("ViaBackwards", "com.viaversion.viabackwards.api.ViaBackwardsConfig")
                    .getMethod("handlePingsAsInvAcknowledgements").invoke(config);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
    }

    public static boolean enableOldPings() {
        try {
            Object config = via("ViaBackwards", "com.viaversion.viabackwards.ViaBackwards").getMethod("getConfig").invoke(null);
            Class<?> type = via("ViaVersion", "com.viaversion.viaversion.api.configuration.Config");
            type.getMethod("reload").invoke(config);
            if (pingsReachOldClients()) return true;
            type.getMethod("set", String.class, Object.class).invoke(config, "handle-pings-as-inv-acknowledgements", true);
            type.getMethod("save").invoke(config);
            type.getMethod("reload").invoke(config);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            return false;
        }
        return pingsReachOldClients();
    }

    public static int protocol(Player player) {
        if (Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) {
            try {
                Object api = via("ViaVersion", "com.viaversion.viaversion.api.Via").getMethod("getAPI").invoke(null);
                Method method = via("ViaVersion", "com.viaversion.viaversion.api.ViaAPI").getMethod("getPlayerVersion", UUID.class);
                int version = ((Number) method.invoke(api, player.getUniqueId())).intValue();
                if (version > 0) return version;
            } catch (ReflectiveOperationException | LinkageError ignored) {
                return 0;
            }
        }
        return player.getProtocolVersion();
    }

    public static void ban(OfflinePlayer player, String name, String reason, int days, boolean ip) {
        if (HAS_PROFILE_BANS) Modern.ban(player, reason, days, ip);
        else legacyBan(player, name, reason, days, ip);
    }

    @SuppressWarnings({"deprecation", "rawtypes"})
    public static org.bukkit.BanEntry ownBan(com.destroystokyo.paper.profile.PlayerProfile profile, String name) {
        org.bukkit.BanEntry entry = HAS_PROFILE_BANS ? Modern.entry(profile) : Bukkit.getBanList(BanList.Type.NAME).getBanEntry(name);
        if (entry == null || !"pnDetector".equals(entry.getSource())) return null;
        return entry.getExpiration() != null && entry.getExpiration().before(new Date()) ? null : entry;
    }

    @SuppressWarnings("deprecation")
    private static void legacyBan(OfflinePlayer player, String name, String reason, int days, boolean ip) {
        Date until = days > 0 ? Date.from(Instant.now().plus(Duration.ofDays(days))) : null;
        Bukkit.getBanList(BanList.Type.NAME).addBan(name, reason, until, "pnDetector");
        if (ip && player instanceof Player online && online.getAddress() != null) {
            Bukkit.getBanList(BanList.Type.IP).addBan(online.getAddress().getAddress().getHostAddress(), reason, until, "pnDetector");
        }
    }

    @SuppressWarnings("deprecation")
    public static void pardon(OfflinePlayer player, String name) {
        if (HAS_PROFILE_BANS) Modern.pardon(player);
        else Bukkit.getBanList(BanList.Type.NAME).pardon(name);
    }

    public static String upper(String text) {
        return text.toUpperCase(Locale.ROOT);
    }

    private static boolean exists(String name) {
        try {
            Class.forName(name, false, Bukkit.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ex) {
            return false;
        }
    }

    private static final class Ticks {
        public static boolean normal() {
            var manager = Bukkit.getServer().getServerTickManager();
            return manager.isRunningNormally() && manager.getTickRate() == 20f;
        }
    }

    private static final class Keys {
        public static boolean forward(Player player) {
            return player.getCurrentInput().isForward();
        }

        public static boolean moving(Player player) {
            Input input = player.getCurrentInput();
            return input.isForward() || input.isBackward() || input.isLeft() || input.isRight() || input.isJump();
        }
    }

    private static final class Modern {
        public static void ban(OfflinePlayer player, String reason, int days, boolean ip) {
            Duration length = days > 0 ? Duration.ofDays(days) : null;
            if (player instanceof Player online) {
                if (ip && online.getAddress() != null) online.banIp(reason, length, "pnDetector", false);
                online.ban(reason, length, "pnDetector", false);
            } else {
                player.ban(reason, length, "pnDetector");
            }
        }

        public static org.bukkit.BanEntry<?> entry(com.destroystokyo.paper.profile.PlayerProfile profile) {
            return Bukkit.getBanList(io.papermc.paper.ban.BanListType.PROFILE).getBanEntry(profile);
        }

        public static void pardon(OfflinePlayer player) {
            Bukkit.getBanList(io.papermc.paper.ban.BanListType.PROFILE).pardon(player.getPlayerProfile());
        }
    }
}
