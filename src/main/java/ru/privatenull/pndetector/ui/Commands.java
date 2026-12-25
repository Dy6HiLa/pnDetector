package ru.privatenull.pndetector.ui;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.Agent;
import ru.privatenull.pndetector.core.Compat;
import ru.privatenull.pndetector.core.PlayerData;
import ru.privatenull.pndetector.core.Violations;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

public final class Commands implements TabExecutor {
    private final PnDetector ac;

    public Commands(PnDetector ac) {
        this.ac = ac;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String name = args.length > 1 ? args[1] : null;
        switch (args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT)) {
            case "agent", "menu" -> {
                if (!(sender instanceof Player player)) return say(sender, "<gray>Меню открывается только в игре.");
                if (name == null) ac.menu().players(player);
                else if (!ac.menu().card(player, name)) say(sender, "<gray>За <white><player></white> ничего не замечено.", "player", name);
            }
            case "watch" -> {
                if (!(sender instanceof Player player)) return say(sender, "<gray>Эта команда работает только в игре.");
                Player target = name == null ? null : Bukkit.getPlayerExact(name);
                if (target == null) return say(sender, name == null ? "<gray>Напишите ник: <white>/pndetector watch <player>" : "<gray>Игрока <white><player></white> нет в сети.",
                        "player", name == null ? "<ник>" : name);
                ac.watch().start(player, target);
            }
            case "back" -> {
                if (!(sender instanceof Player player)) return say(sender, "<gray>Эта команда работает только в игре.");
                ac.replay().stop(player);
                say(sender, ac.watch().stop(player) ? "<gray>Наблюдение закончено, вы вернулись на своё место." : "<gray>Вы ни за кем не наблюдаете.");
            }
            case "replay" -> {
                if (!(sender instanceof Player player)) return say(sender, "<gray>Повтор можно посмотреть только в игре.");
                Agent.Dossier d = name == null ? null : ac.agent().find(name);
                OfflinePlayer who = name == null ? null : d != null ? Bukkit.getOfflinePlayer(d.id) : Bukkit.getPlayerExact(name);
                if (who == null) return say(sender, name == null ? "<gray>Напишите ник: <white>/pndetector replay <player>" : "<gray>За <white><player></white> ничего не замечено.",
                        "player", name == null ? "<ник>" : name);
                int number = args.length > 2 && args[2].matches("\\d{1,3}") ? Integer.parseInt(args[2]) : 1;
                ac.replay().start(player, name, who.getUniqueId(), number, List.of(args).contains("slow"), List.of(args).contains("full"));
            }
            case "stats" -> {
                int ago = name != null && name.matches("\\d{1,2}") ? Integer.parseInt(name) : 0;
                ac.stats().send(sender, java.time.LocalDate.now(ac.zone()).minusDays(ago));
            }
            case "info" -> info(sender, name == null && sender instanceof Player ? sender.getName() : name);
            case "alerts" -> {
                if (!(sender instanceof Player player)) return say(sender, "<red>Только для игрока.");
                boolean on = name == null ? !ac.violations().alerts(player) : name.equalsIgnoreCase("on");
                ac.violations().alerts(player, on);
                toggled(player, "Уведомления", on);
            }
            case "tags" -> {
                if (!(sender instanceof Player player)) return say(sender, "<red>Только для игрока.");
                boolean on = name == null ? !ac.tags().shown(player) : name.equalsIgnoreCase("on");
                ac.tags().show(player, on);
                toggled(player, "Оценки над никами", on);
            }
            case "reset" -> {
                if (name == null) return say(sender, "<gray>Напишите ник: <white>/pndetector reset <player>", "player", "<ник>");
                boolean removed = ac.violations().forget(name);
                Player online = Bukkit.getPlayerExact(name);
                if (online != null && ac.data(online) != null) ac.data(online).actions.jitter.pardon();
                if (online != null) ac.session().forget(online.getUniqueId());
                if (online != null && ac.data(online) != null) ac.data(online).decoy.reset();
                Agent.Dossier d = ac.agent().find(name);
                if (d != null) ac.agent().forgive(d, false);
                say(sender, removed || d != null ? "<gray>Нарушения <white><player></white> очищены." : "<gray>У <white><player></white> нет нарушений.", "player", name);
            }
            case "unban" -> {
                Agent.Dossier d = name == null ? null : ac.agent().find(name);
                if (d == null) return say(sender, "<gray>Напишите ник забаненного: <white>/pndetector unban <player>", "player", "<ник>");
                OfflinePlayer target = Bukkit.getOfflinePlayer(d.id);
                boolean banned = target.isBanned();
                if (banned) Compat.pardon(target, d.name);
                ac.agent().forgive(d, banned);
                ac.violations().forget(d.name);
                if (banned) ac.stats().unban(d.name);
                ac.writeLog("РАЗБАН " + d.name + ", снял " + sender.getName());
                say(sender, banned ? "<white><player></white> <gray>разбанен, нарушения очищены." : "<white><player></white> <gray>не был забанен, нарушения очищены.", "player", d.name);
            }
            case "reload" -> {
                ac.reloadConfig();
                ac.applyDisguise();
                ac.agent().reload();
                Bukkit.getOnlinePlayers().forEach(ac::grant);
                ac.refresh();
                say(sender, "<gray>Настройки перечитаны. Проверяется игроков: <white><count></white>", "count", ac.tracked().size() + " из " + Bukkit.getOnlinePlayers().size());
            }
            default -> help(sender);
        }
        return true;
    }

    private void toggled(Player player, String what, boolean on) {
        say(player, "<gray><what>: " + (on ? "<#55ef8c>включены" : "<#ff425c>выключены"), "what", what);
        if (!ac.notified(player)) say(player, "<gray>Но вашего ника нет в списке <white>staff</white> в config.yml, поэтому вы их не увидите.");
    }

    private void help(CommandSender sender) {
        say(sender, "<gray>Античит, версия <white><version>", "version", ac.getDescription().getVersion());
        String[][] lines = {{"agent [ник]", "меню: игроки на учёте, наблюдение, настройки"}, {"watch <ник>", "наблюдать за игроком в GM3"},
                {"replay <ник> [номер] [slow] [full]", "повтор боя: медленно, целиком"}, {"back", "вернуться после наблюдения или повтора"},
                {"stats [дней назад]", "сводка за день"}, {"info [ник]", "что замечено за игроком"}, {"alerts on|off", "уведомления в чате"}, {"tags on|off", "оценки ударов над никами"},
                {"reset <ник>", "очистить нарушения"}, {"unban <ник>", "снять бан античита"}, {"reload", "перечитать config.yml"}};
        for (String[] line : lines) {
            sender.sendMessage(ac.messages().line(" <dark_gray>•</dark_gray> <gradient:#ff3d6e:#ff9f43>/pndetector <use></gradient> <dark_gray>-</dark_gray> <gray><what>",
                    "use", line[0], "what", line[1]).clickEvent(ClickEvent.suggestCommand("/pndetector " + line[0].split(" ")[0] + " ")));
        }
    }

    private void info(CommandSender sender, String name) {
        if (name == null) {
            say(sender, "<gray>Напишите ник: <white>/pndetector info <player>", "player", "<ник>");
            return;
        }
        Player online = Bukkit.getPlayerExact(name);
        PlayerData data = online == null ? null : ac.data(online);
        Agent.Dossier d = ac.agent().find(name);
        if (online == null && d == null) {
            say(sender, "<gray>За <white><player></white> ничего не замечено.", "player", name);
            return;
        }
        Agent.Verdict v = d == null ? null : ac.agent().judge(d);
        say(sender, "<white><b><player></b></white> <dark_gray>•</dark_gray> <gray><verdict>", "player", online == null ? d.name : online.getName(),
                "verdict", v == null ? "ЧИСТ" : v.title());
        if (online != null && data == null) say(sender, "<gray>Не проверяется: ник в списке exempt или клиент Bedrock.");
        if (data != null) {
            var mode = online.getGameMode();
            if (mode != org.bukkit.GameMode.SURVIVAL && mode != org.bukkit.GameMode.ADVENTURE) {
                say(sender, "<#ffd34d>Сейчас не проверяется: режим <white><mode></white>. Нужно выживание (GM0).", "mode", mode.name().toLowerCase(Locale.ROOT));
            }
            int percent = ac.percent(online);
            sender.sendMessage(Component.text(" ").append(Messages.bar(percent / 100.0)).append(Component.text(" " + percent + "%", Messages.danger(percent / 100.0))));
            double average = data.actions.average();
            row(sender, "Удары", average < 0 ? "ещё не было" : String.format(Locale.ROOT, "AVG %.4f за последние %d", average, data.actions.hits().size()));
            row(sender, "Киллаура", data.actions.neuro.describe());
            data.actions.profile.describe().forEach(line -> row(sender, line[0], line[1]));
            row(sender, "Клиент", online.getClientBrandName() + ", ping ~" + data.pingTicks(ac.tick()) * 50 + " мс"
                    + (data.basicOnly() ? ", старый: только базовые проверки" : ""));
            row(sender, "Добыча", ac.world().mining(online.getUniqueId()));
        }
        if (v != null) row(sender, "До бана", String.format(Locale.ROOT, "%.0f из %.0f счёт, %s", v.score(), ac.getConfig().getDouble("agent.ban-score", 60), v.reason())
                + (d.bans > 0 ? ", банов: " + d.bans : ""));

        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> details = new HashMap<>();
        if (d != null) for (Agent.Episode e : d.episodes) {
            counts.merge(e.check, e.count, Integer::sum);
            details.put(e.check, e.detail);
        }
        Violations.Record record = ac.violations().find(name);
        if (record != null) record.levels.forEach((check, level) -> {
            counts.putIfAbsent(check, (int) Math.ceil(level));
            details.put(check, record.details.get(check));
        });
        if (counts.isEmpty()) {
            row(sender, "Нарушения", "нет");
            return;
        }
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(12).forEach(e ->
                sender.sendMessage(ac.messages().line(" <dark_gray>•</dark_gray> <gradient:#ff3d6e:#ff9f43><check></gradient> <white>x<count></white> <gray><title></gray>",
                        "check", e.getKey(), "count", String.valueOf(e.getValue()), "title", Messages.title(e.getKey()))
                        .hoverEvent(Component.text(String.valueOf(details.get(e.getKey())), NamedTextColor.GRAY))));
    }

    private void row(CommandSender sender, String name, String value) {
        sender.sendMessage(ac.messages().line(" <dark_gray><name>:</dark_gray> <gray><value>", "name", name, "value", value));
    }

    private boolean say(CommandSender sender, String text, String... values) {
        sender.sendMessage(ac.messages().line("<prefix>" + text, values));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options;
        String first = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 1) options = List.of("agent", "watch", "replay", "back", "stats", "info", "alerts", "tags", "reset", "unban", "reload");
        else if (args.length == 2 && (first.equals("alerts") || first.equals("tags"))) options = List.of("on", "off");
        else if (args.length == 2 && first.equals("unban")) options = ac.agent().all().stream().filter(d -> d.bans > 0).map(d -> d.name).toList();
        else if (args.length == 2 && List.of("info", "reset", "watch", "agent", "replay").contains(first)) {
            options = Bukkit.getOnlinePlayers().stream().map(OfflinePlayer::getName).toList();
        } else return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
