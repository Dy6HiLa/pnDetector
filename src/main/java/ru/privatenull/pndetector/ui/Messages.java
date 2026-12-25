package ru.privatenull.pndetector.ui;

import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.Agent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class Messages {
    private static final MiniMessage MINI = MiniMessage.miniMessage();

    private static final Map<String, String> TITLES = new HashMap<>();

    static {
        for (String line : """
                SilentAim|Подмена взгляда
                KeepSprint|Удар без потери скорости
                PostHit|Удар не в свой момент тика
                SameLook|Повтор одного взгляда
                AimWrap|Скачок взгляда через круг
                FlickAim|Рывки точно в центр цели
                UseHit|Удар с поднятым щитом
                AimLock|Прицел приклеен к цели
                AimSnap|Рывок к цели и обратно
                NeuroAura|Умная киллаура
                AutoClicker|Автокликер
                Reach|Удар дальше возможного
                HitBox|Удар мимо взгляда
                MultiAura|Несколько целей сразу
                NoSwing|Удар без взмаха
                WallHit|Удар сквозь стену
                Fly|Полёт
                Speed|Скорость
                KillAura|Киллаура: бьёт программа
                AutoWeapon|Оружие на миг удара
                SuperKnockback|Сброс спринта
                AutoBlock|Бьёт и держит щит сразу
                Blink|Придерживает движения
                FakeLag|Поддельный ping в бою
                Criticals|Криты без прыжка
                LowHop|Слишком низкий прыжок
                FastFall|Слишком быстрое падение
                NoWeb|Нет замедления в паутине
                NoFall|Нет урона от падения
                NoSlow|Нет замедления
                Timer|Ускорение игры
                Velocity|Нет отбрасывания вверх
                AntiKB|Нет отбрасывания в сторону
                Strafe|Разворот в воздухе
                FastClimb|Быстрый подъём
                Jesus|Ходьба по воде
                CrawlSpeed|Быстро ползёт
                OmniSprint|Спринт боком
                PacketMove|Лишние движения за тик
                BoatFly|Полёт на транспорте
                AutoTotem|Автототем
                ElytraSwap|Мгновенная смена элитры
                ElytraAura|Киллаура на элитре
                ElytraFly|Полёт на элитре не по физике
                GhostClimb|Лезет по непоставленным блокам
                Phase|Проход сквозь блоки
                Step|Взбирается без прыжка
                Scaffold|Ставит на невидимую грань
                AirPlace|Ставит блоки в воздух
                FastPlace|Быстрая установка
                Nuker|Ломает много блоков сразу
                AimJitter|Голова дрожит случайным шумом
                HitTiming|Бьёт в один и тот же тик прыжка
                AuraRotation|Киллаура водит прицел
                Decoy|Бьёт приманку, которую видит только чит
                TpAura|Прыгает к цели пакетами и бьёт
                AnchorAura|Мгновенно взрывает якоря
                AttributeSwap|Меняет оружие в тик удара
                MultiActions|Ставит и ломает одновременно
                SilentUse|Бросок с поддельным взглядом
                Disabler|Прячется от проверок
                TridentBoost|Усиленный рывок трезубцем
                ElytraBoost|Разгон без фейерверка
                SuperBow|Разгон стрелы для убийства с одного выстрела
                MaceKill|Подделка высоты для булавы
                CrystalAura|Взрывает кристаллы мгновенно
                TriggerBot|Бьёт при касании прицела
                ChestStealer|Мгновенно чистит сундуки
                FastBreak|Быстрое ломание
                BlockAim|Блоки не глядя
                InvMove|Клики в инвентаре на бегу
                XRay|Поиск руды сквозь блоки
                BadPackets|Невозможные пакеты
                """.split("\n")) {
            String[] pair = line.strip().split("\\|");
            if (pair.length == 2) TITLES.put(pair[0], pair[1]);
        }
    }

    private final PnDetector ac;

    public Messages(PnDetector ac) {
        this.ac = ac;
    }

    public static String title(String check) {
        return TITLES.getOrDefault(check, check);
    }

    public static TextColor danger(double value) {
        double v = Math.max(0, Math.min(1, value));
        int[] from = v < 0.5 ? new int[]{85, 239, 140} : new int[]{255, 211, 77}, to = v < 0.5 ? new int[]{255, 211, 77} : new int[]{255, 66, 92};
        double part = v < 0.5 ? v * 2 : v * 2 - 1;
        return TextColor.color((int) (from[0] + (to[0] - from[0]) * part), (int) (from[1] + (to[1] - from[1]) * part),
                (int) (from[2] + (to[2] - from[2]) * part));
    }

    private String text(String key) {
        FileConfiguration config = ac.getConfig();
        Object value = config.get("messages." + key);
        if (value instanceof List<?> lines) return String.join("<newline>", lines.stream().map(String::valueOf).toList());
        return value == null ? "" : value.toString();
    }

    private static Component parse(String text, TagResolver... tags) {
        try {
            return MINI.deserialize(text, tags);
        } catch (RuntimeException ex) {
            return Component.text(MINI.stripTags(text));
        }
    }

    public Component prefix() {
        return parse(text("prefix"));
    }

    public Component line(String text, String... values) {
        TagResolver.Builder tags = TagResolver.builder().resolver(Placeholder.component("prefix", prefix()));
        for (int i = 0; i + 1 < values.length; i += 2) tags.resolver(Placeholder.unparsed(values[i], values[i + 1]));
        return parse(text, tags.build());
    }

    public Component line(String text, Map<String, Component> parts, String... values) {
        TagResolver.Builder tags = TagResolver.builder().resolver(Placeholder.component("prefix", prefix()));
        parts.forEach((name, part) -> tags.resolver(Placeholder.component(name, part)));
        for (int i = 0; i + 1 < values.length; i += 2) tags.resolver(Placeholder.unparsed(values[i], values[i + 1]));
        return parse(text, tags.build());
    }

    public Component alert(String player, String check, double level, String detail, int ping, double tps, String client, String place, int percent) {
        String style = text("colors." + Agent.style(check));
        TagResolver tags = TagResolver.resolver(
                Placeholder.component("prefix", prefix()),
                Placeholder.unparsed("player", player),
                Placeholder.unparsed("check", check),
                Placeholder.unparsed("title", title(check)),
                Placeholder.unparsed("detail", detail),
                Placeholder.unparsed("count", String.format(Locale.ROOT, "%.0f", level)),
                Placeholder.unparsed("ping", String.valueOf(ping)),
                Placeholder.unparsed("tps", String.format(Locale.ROOT, "%.1f", tps)),
                Placeholder.unparsed("client", client),
                Placeholder.unparsed("place", place),
                Placeholder.component("percent", Component.text(percent + "%", danger(percent / 100.0))),
                Placeholder.component("bar", bar(percent / 100.0)));
        Component message = parse(styled(text("alert"), style), tags);
        String click = text("click").replace("<player>", player);
        if (!click.isEmpty()) message = message.clickEvent(ClickEvent.runCommand(click));
        String hover = text("hover");
        return hover.isEmpty() ? message : message.hoverEvent(parse(styled(hover, style), tags));
    }

    public Component agent(String key, Agent.Dossier d, int percent, String note, String by) {
        org.bukkit.entity.Player online = org.bukkit.Bukkit.getPlayer(d.id);
        ru.privatenull.pndetector.core.PlayerData data = online == null ? null : ac.data(online);
        double average = data == null ? -1 : data.actions.average();
        List<String> reasons = Agent.reasons(d, 3);
        return parse(text(key), Placeholder.component("prefix", prefix()), Placeholder.unparsed("player", d.name),
                Placeholder.component("percent", Component.text(percent + "%", danger(percent / 100.0))),
                Placeholder.component("avg", average < 0 ? Component.text("нет") : Component.text(String.format(Locale.ROOT, "%.2f", average), danger(average))),
                Placeholder.unparsed("reasons", reasons.isEmpty() ? "решение персонала" : String.join(", ", reasons)),
                Placeholder.unparsed("note", note), Placeholder.unparsed("by", by == null ? "агент" : by),
                Placeholder.component("watch", button("Наблюдать", "#55ef8c", "GM3 и телепорт к игроку", "/pndetector watch " + d.name)),
                Placeholder.component("replay", button("Повтор", "#b06bff", "Последние секунды перед срабатыванием", "/pndetector replay " + d.name)),
                Placeholder.component("card", button("Карточка", "#ffd34d", "Нарушения, бан, очистка", "/pndetector agent " + d.name)),
                Placeholder.component("unban", button("Разбанить", "#4facfe", "Снять бан и очистить нарушения", "/pndetector unban " + d.name)));
    }

    static Component button(String text, String color, String hint, String command) {
        return Component.text("[" + text + "]", TextColor.fromHexString(color)).clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(Component.text(hint, TextColor.fromHexString(color)));
    }

    public Component firstRun() {
        String discord = text("discord").strip();
        if (discord.isEmpty()) return null;
        return parse(text("first-run"), Placeholder.component("prefix", prefix()), Placeholder.unparsed("discord", discord));
    }

    public Component ban(String player, String reason, java.util.Date until) {
        String discord = text("discord").strip();
        String screen = text("ban") + (discord.isEmpty() ? "" : "<newline>" + text("ban-appeal"));
        String term = "навсегда";
        if (until != null) {
            long minutes = Math.max(1, (until.getTime() - System.currentTimeMillis()) / 60_000);
            String left = minutes >= 1440 ? minutes / 1440 + " дн. " + minutes % 1440 / 60 + " ч" : minutes >= 60 ? minutes / 60 + " ч " + minutes % 60 + " мин"
                    : minutes + " мин";
            term = "до " + ac.date("dd.MM.yyyy HH:mm", until.getTime()) + ", осталось " + left;
        }
        return parse(screen, Placeholder.unparsed("player", player), Placeholder.unparsed("reason", reason),
                Placeholder.unparsed("term", term), Placeholder.unparsed("discord", discord));
    }

    private static String styled(String text, String style) {
        return text.replace("<style>", "<gradient:" + style + ">").replace("</style>", "</gradient>");
    }

    public static Component bar(double value) {
        int size = 20, full = (int) Math.round(Math.max(0, Math.min(1, value)) * size);
        Component out = Component.empty();
        for (int i = 0; i < size; i++) {
            out = out.append(Component.text("|", i < full ? danger((i + 1.0) / size) : TextColor.color(70, 70, 78)));
        }
        return out;
    }
}
