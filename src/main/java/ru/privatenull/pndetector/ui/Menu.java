package ru.privatenull.pndetector.ui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import ru.privatenull.pndetector.PnDetector;
import ru.privatenull.pndetector.core.Agent;
import ru.privatenull.pndetector.core.PlayerData;
import ru.privatenull.pndetector.core.Recorder;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

public final class Menu implements Listener {
    private enum Filter {
        SUSPECTS("Нарушители в сети", Material.BLAZE_POWDER, 47), ONLINE("Все, кто в сети", Material.EMERALD, 48),
        ALL("Все с нарушениями", Material.CHEST, 50), BANNED("Забаненные", Material.BARRIER, 51);

        private final String title;
        private final Material icon;
        private final int slot;

        Filter(String title, Material icon, int slot) {
            this.title = title;
            this.icon = icon;
            this.slot = slot;
        }
    }

    private enum Kind {
        ALL("Все проверки", "", Material.BOOKSHELF, 47), COMBAT("Бой", "combat", Material.TARGET, 48),
        MOVEMENT("Движение", "movement", Material.FEATHER, 50), OTHER("Блоки и инвентарь", "other", Material.CHEST, 51);

        private final String title, style;
        private final Material icon;
        private final int slot;

        Kind(String title, String style, Material icon, int slot) {
            this.title = title;
            this.style = style;
            this.icon = icon;
            this.slot = slot;
        }
    }

    private enum Tab {
        PLAYERS("Игроки", "Кто нарушает, наблюдение и баны", Material.PLAYER_HEAD, Material.RED_STAINED_GLASS_PANE),
        REPLAYS("Повторы", "Записи боёв, где сработала проверка", Material.SPYGLASS, Material.PURPLE_STAINED_GLASS_PANE),
        DAYS("Сводки", "Что было сегодня и раньше", Material.CLOCK, Material.ORANGE_STAINED_GLASS_PANE),
        CHECKS("Проверки", "Включить, выключить, изменить вес", Material.BOOKSHELF, Material.LIME_STAINED_GLASS_PANE),
        SETTINGS("Настройки", "Баны, улики, приманка и прочее", Material.COMPARATOR, Material.LIGHT_BLUE_STAINED_GLASS_PANE);

        private final String title, about;
        private final Material icon, glass;

        Tab(String title, String about, Material icon, Material glass) {
            this.title = title;
            this.about = about;
            this.icon = icon;
            this.glass = glass;
        }
    }

    private enum Section {
        BAN("Баны", "Когда и на сколько банить", Material.ANVIL), EVIDENCE("Улики", "Что и сколько засчитывать", Material.MAP),
        DECOY("Приманка", "Копии и подмена для читеров", Material.ARMOR_STAND), OTHER("Остальное", "Возврат, записи, оценки над никами", Material.REDSTONE);

        private final String title, about;
        private final Material icon;

        Section(String title, String about, Material icon) {
            this.title = title;
            this.about = about;
            this.icon = icon;
        }
    }

    private record View(Filter filter, int page, String query) {}

    private record Click(boolean right, boolean shift) {}

    private record Row(Agent.Dossier dossier, boolean online, int percent) {}

    private static final class Window implements InventoryHolder {
        private Inventory inventory;
        private Tab tab;
        private int filled;
        private String title;
        private ItemStack[] next = new ItemStack[SIZE];
        private ItemStack[] shown = new ItemStack[SIZE];
        private Player viewer;
        private Consumer<Window> draw;
        private final Map<Integer, Consumer<Click>> clicks = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final int SIZE = 54;
    private static final int[] INNER = java.util.stream.IntStream.range(9, 45).filter(slot -> slot % 9 != 0 && slot % 9 != 8).toArray();
    private static final String NAME = "<#9aa3b2>", GOLD = "<gradient:#ffe259:#ff9f43>", GOOD = "<gradient:#55ef8c:#00d2a8>", BAD = "<gradient:#ff7b7b:#ff2d55>",
            BLUE = "<gradient:#4facfe:#00e0f2>", VIOLET = "<gradient:#7289ff:#c471ed>";
    private static final String LEFT = "<#55ef8c>Левая кнопка: <white>", RIGHT = "<#ffd34d>Правая кнопка: <white>", SHIFT = "<#4facfe>С зажатым Shift: <white>";
    private static final long CONFIRM = 5000, TOO_FAST = 400, SEARCH = 30_000;
    private static final String HEAD = "<gradient:#ff3d6e:#ff9f43>Агент</gradient> <dark_gray>|</dark_gray> <#5b6170>";

    private final PnDetector ac;
    private final Map<UUID, Window> open = new HashMap<>();
    private final Map<String, Long> confirm = new HashMap<>();
    private final Map<UUID, View> views = new HashMap<>();
    private final Map<UUID, Long> searching = new ConcurrentHashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<Material, ItemStack> panes = new HashMap<>();
    private final Map<String, Component> parsed = new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Component> eldest) {
            return size() > 3000;
        }
    };

    public Menu(PnDetector ac) {
        this.ac = ac;
    }

    public void players(Player viewer) {
        players(viewer, new View(Filter.SUSPECTS, 0, null));
    }

    private void back(Player viewer) {
        players(viewer, views.getOrDefault(viewer.getUniqueId(), new View(Filter.SUSPECTS, 0, null)));
    }

    private void players(Player viewer, View view) {
        views.put(viewer.getUniqueId(), view);
        show(viewer, Tab.PLAYERS, 0, "игроки", window -> {
            List<Row> found = find(view);
            int now = pages(window, found.size(), view.page, page -> players(viewer, new View(view.filter, page, view.query)));
            for (int i = 0; i < INNER.length && now * INNER.length + i < found.size(); i++) {
                Agent.Dossier d = found.get(now * INNER.length + i).dossier;
                boolean other = Bukkit.getPlayer(d.id) != null && !d.id.equals(viewer.getUniqueId());
                List<Component> lore = summary(d);
                lore.add(Component.empty());
                lore.add(text(LEFT + "открыть карточку"));
                if (other) lore.add(text(RIGHT + "наблюдать в GM3"));
                put(window, INNER[i], head(d, lore), click -> {
                    if (click.right && other) watch(viewer, d.id);
                    else card(viewer, d.id, d.name);
                });
            }
            if (found.isEmpty()) {
                put(window, 31, item(Material.LIME_STAINED_GLASS_PANE, GOOD + "Здесь никого нет</gradient>",
                        view.query == null ? NAME + "Список: <white>" + view.filter.title : NAME + "Поиск: <white>" + safe(view.query)), null);
            }
            put(window, 46, item(Material.NAME_TAG, view.query == null ? GOLD + "Найти игрока</gradient>" : GOLD + "Поиск:</gradient> <white>" + safe(view.query),
                    NAME + "Ник или его часть пишется в чат,", NAME + "другие игроки этого не увидят", "", LEFT + "искать",
                    view.query == null ? "" : RIGHT + "убрать поиск"), click -> {
                if (click.right) players(viewer, new View(view.filter, 0, null));
                else ask(viewer);
            });
            for (Filter filter : Filter.values()) {
                boolean chosen = view.query == null && filter == view.filter;
                put(window, filter.slot, item(chosen ? Material.LIME_CONCRETE : filter.icon, (chosen ? GOOD : GOLD) + filter.title + "</gradient>", chosen ? "<#55ef8c>Открыт сейчас" : LEFT + "показать"),
                        click -> players(viewer, new View(filter, 0, null)));
            }
            boolean alerts = ac.violations().alerts(viewer), tags = ac.tags().shown(viewer);
            put(window, 52, item(Material.BELL, BLUE + "Что вижу я</gradient>", NAME + "Уведомления в чате: " + state(alerts), NAME + "Оценки над никами: " + state(tags), "",
                    LEFT + "уведомления", RIGHT + "оценки", ac.notified(viewer) ? "" : "<#ff425c>Вашего ника нет в списке staff, вы их не увидите"), click -> {
                if (click.right) ac.tags().show(viewer, !tags);
                else ac.violations().alerts(viewer, !alerts);
                redraw(window);
            });
        });
    }

    public boolean card(Player viewer, String name) {
        Agent.Dossier d = ac.agent().find(name);
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) card(viewer, online.getUniqueId(), online.getName());
        else if (d != null) card(viewer, d.id, d.name);
        else return false;
        return true;
    }

    private Agent.Dossier dossier(UUID id, String name) {
        Agent.Dossier d = ac.agent().get(id);
        return d != null ? d : new Agent.Dossier(id, name);
    }

    private void card(Player viewer, UUID id, String name) {
        show(viewer, Tab.PLAYERS, 27, safe(name), window -> {
            Agent.Dossier d = dossier(id, name);
            Player online = Bukkit.getPlayer(id);
            boolean self = id.equals(viewer.getUniqueId()), banned = Bukkit.getOfflinePlayer(id).isBanned();
            put(window, 11, verdict(d), null);
            put(window, 13, head(d, summary(d)), null);
            put(window, 15, live(online), null);

            if (id.equals(ac.watch().target(viewer))) {
                put(window, 19, item(Material.ENDER_PEARL, GOLD + "Закончить наблюдение</gradient>", NAME + "Вы вернётесь на своё место", "", LEFT + "вернуться"), click -> {
                    viewer.closeInventory();
                    run(viewer, "back");
                });
            } else if (online != null && !self) {
                put(window, 19, item(Material.ENDER_EYE, GOOD + "Наблюдать</gradient>", NAME + "GM3 и телепорт к игроку", NAME + "Обратно: <white>/pndetector back", "", LEFT + "начать"),
                        click -> watch(viewer, id));
            } else {
                put(window, 19, item(Material.GRAY_DYE, self ? "<#5b6170>Это вы" : "<#5b6170>Игрок не в сети", NAME + "Наблюдать нельзя"), null);
            }
            sure(window, viewer, 21, "reset " + id, Material.WATER_BUCKET, BLUE + "Очистить нарушения</gradient>", () -> {
                run(viewer, "reset " + d.name);
                redraw(window);
            }, NAME + "Все улики сотрутся,", NAME + "подозрение станет 0%", "", LEFT + "очистить");
            if (banned) {
                sure(window, viewer, 23, "unban " + id, Material.LIME_DYE, GOOD + "Разбанить</gradient>", () -> {
                    run(viewer, "unban " + d.name);
                    redraw(window);
                }, NAME + "Нарушения тоже очистятся", "", LEFT + "разбанить");
            } else if (self) {
                put(window, 23, item(Material.GRAY_DYE, "<#5b6170>Себя забанить нельзя"), null);
            } else {
                sure(window, viewer, 23, "ban " + id, Material.BARRIER, BAD + "Забанить</gradient>", () -> {
                    ac.agent().ban(id, d.name, viewer.getName());
                    redraw(window);
                }, NAME + "Срок: <white>" + term(ac.agent().nextBan(d)), NAME + "Прошлых банов: <white>" + d.bans,
                        online == null ? "<#ffd34d>Не в сети: увидит бан при входе" : "<#ffd34d>Сразу отключит от сервера", "", LEFT + "забанить");
            }
            boolean skipped = ac.getConfig().getStringList("exempt").stream().anyMatch(d.name::equalsIgnoreCase);
            put(window, 25, item(skipped ? Material.GRAY_DYE : Material.SHIELD, skipped ? GOLD + "Античит не следит</gradient>" : GOOD + "Античит следит</gradient>",
                    skipped ? NAME + "Игрок в списке exempt" : NAME + "Игрок проверяется как все", "", LEFT + (skipped ? "снова проверять" : "больше не проверять")), click -> {
                List<String> list = new ArrayList<>(ac.getConfig().getStringList("exempt"));
                if (skipped) list.removeIf(d.name::equalsIgnoreCase);
                else list.add(d.name);
                change(window, viewer, "exempt", list);
            });

            Map<String, Integer> counts = new HashMap<>();
            Map<String, Agent.Episode> last = new HashMap<>();
            for (Agent.Episode e : d.episodes) {
                counts.merge(e.check, e.count, Integer::sum);
                last.merge(e.check, e, (a, b) -> b.last >= a.last ? b : a);
            }
            List<String> sorted = counts.keySet().stream().sorted(Comparator.comparing((String c) -> counts.get(c)).reversed().thenComparing(c -> c)).toList();
            for (int i = 0; i < Math.min(14, sorted.size()); i++) {
                String check = sorted.get(i);
                evidence(window, viewer, INNER[14 + i], id, d.name, last.get(check), counts.get(check), "drop ", NAME + "Последний раз: <white>" + ago(last.get(check).last));
            }
            if (counts.isEmpty()) put(window, 31, item(Material.LIME_STAINED_GLASS_PANE, GOOD + "Нарушений нет</gradient>", NAME + "За игроком ничего не замечено"), null);

            put(window, 45, item(Material.ARROW, "<white>К списку"), click -> back(viewer));
            List<Recorder.Record> clips = ac.recorder().of(id);
            for (int i = 0; i < Math.min(5, clips.size()); i++) clip(window, viewer, 47 + i, clips.get(i), d.name, i + 1, false);
            if (clips.isEmpty()) put(window, 49, item(Material.GRAY_DYE, "<#5b6170>Повторов нет", NAME + "Бой записывается,", NAME + "когда срабатывает проверка"), null);
            put(window, 53, item(Material.WRITABLE_BOOK, GOLD + "История</gradient>", NAME + "Эпизодов: <white>" + d.episodes.size(),
                    sorted.size() > 14 ? NAME + "Видов нарушений ещё: <white>" + (sorted.size() - 14) : "", "", LEFT + "открыть"), click -> history(viewer, id, name, 0));
        });
    }

    private void evidence(Window window, Player viewer, int slot, UUID id, String name, Agent.Episode e, int count, String action, String... about) {
        boolean soft = ac.getConfig().getStringList("agent.indirect-checks").contains(e.check);
        List<String> lore = new ArrayList<>();
        lore.add("<white>" + Messages.title(e.check));
        lore.add(NAME + safe(e.detail));
        lore.add("");
        lore.addAll(List.of(about));
        lore.add(NAME + "Улика: " + (soft ? "<#ffd34d>косвенная" : "<#ff7b7b>надёжная"));
        lore.add("");
        lore.add(LEFT + "это ошибка, снять все " + e.check);
        String style = ac.getConfig().getString("messages.colors." + Agent.style(e.check), "#ffb347:#ff5e62");
        sure(window, viewer, slot, action + e.check + " " + e.start + " " + id, soft ? Material.PAPER : Material.MAP,
                "<gradient:" + style + ">" + e.check + "</gradient> <white>x" + count, () -> {
                    ac.agent().drop(dossier(id, name), e.check);
                    ac.violations().forget(id, e.check);
                    ac.writeLog("УЛИКИ " + e.check + " сняты с " + name + ", снял " + viewer.getName());
                    redraw(window);
                }, lore.toArray(String[]::new));
    }

    private ItemStack verdict(Agent.Dossier d) {
        Agent.Verdict v = ac.agent().judge(d);
        double need = ac.getConfig().getDouble("agent.ban-score", 60);
        return item(Material.BOOK, GOLD + "Вердикт:</gradient> <white>" + v.title().toLowerCase(Locale.ROOT),
                gauge(v.score() / need, "#ff5e62"),
                String.format(Locale.ROOT, NAME + "Счёт: <white>%.0f из %.0f", v.score(), need),
                String.format(Locale.ROOT, NAME + "Надёжных улик: <white>%.0f из %.0f", v.hard(), need * 0.8), "",
                v.ban() ? "<#ff425c>Улик хватает на бан" : NAME + "Почему не бан: <white>" + v.reason(),
                NAME + "Автобан: " + state(ac.getConfig().getBoolean("agent.auto-ban")),
                String.format(Locale.ROOT, NAME + "Под наблюдением: <white>%.1f ч", d.playedMinutes / 60));
    }

    private ItemStack live(Player online) {
        if (online == null) return item(Material.GRAY_DYE, "<#5b6170>Сейчас не в сети");
        PlayerData data = ac.data(online);
        List<String> lore = new ArrayList<>();
        lore.add(NAME + "Клиент: <white>" + safe(String.valueOf(online.getClientBrandName())));
        lore.add(NAME + "Режим: <white>" + online.getGameMode().name().toLowerCase(Locale.ROOT));
        var at = online.getLocation();
        lore.add(NAME + "Место: <white>" + safe(at.getWorld().getName()) + " " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ());
        lore.add("");
        if (data == null) {
            lore.add("<#ffd34d>Не проверяется");
        } else {
            if (data.basicOnly()) lore.add("<#ffd34d>Старый клиент, только базовые проверки");
            lore.add(NAME + "Киллаура: <white>" + safe(data.actions.neuro.describe()));
            for (String[] line : data.actions.profile.describe()) lore.add(NAME + safe(line[0]) + ": <white>" + safe(line[1]));
            lore.add(NAME + "Добыча: <white>" + safe(ac.world().mining(online.getUniqueId())));
        }
        return item(Material.COMPASS, BLUE + "Что делает сейчас</gradient>", lore.toArray(String[]::new));
    }

    private void history(Player viewer, UUID id, String name, int page) {
        show(viewer, Tab.PLAYERS, 0, safe(name) + ", история", window -> {
            Agent.Dossier d = dossier(id, name);
            List<Agent.Episode> all = d.episodes.stream().sorted(Comparator.comparingLong((Agent.Episode e) -> e.last).reversed()).toList();
            int now = pages(window, all.size(), page, next -> history(viewer, id, name, next));
            for (int i = 0; i < INNER.length && now * INNER.length + i < all.size(); i++) {
                Agent.Episode e = all.get(now * INNER.length + i);
                evidence(window, viewer, INNER[i], id, d.name, e, e.count, "episode ", NAME + "Когда: <white>" + ac.date("dd.MM HH:mm:ss", e.start),
                        NAME + "Где: <white>" + place(e.place), String.format(Locale.ROOT, NAME + "Сила: <white>%.0f%%", e.worth * 100));
            }
            if (all.isEmpty()) put(window, 31, item(Material.LIME_STAINED_GLASS_PANE, GOOD + "Нарушений нет</gradient>"), null);
            put(window, 47, item(Material.PLAYER_HEAD, "<white>К карточке"), click -> card(viewer, id, name));
        });
    }

    private void days(Player viewer) {
        show(viewer, Tab.DAYS, 0, "сводки по дням", window -> {
            List<LocalDate> known = ac.stats().known();
            for (int i = 0; i < Math.min(INNER.length, known.size()); i++) {
                LocalDate day = known.get(i);
                boolean today = day.equals(LocalDate.now(ac.zone()));
                put(window, INNER[i], item(today ? Material.CLOCK : Material.PAPER, GOLD + (today ? "Сегодня" : day.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")))
                        + "</gradient>", ac.stats().lines(day).toArray(String[]::new)), null);
            }
        });
    }

    private void replays(Player viewer, int page) {
        show(viewer, Tab.REPLAYS, 0, "повторы боёв", window -> {
            List<Recorder.Record> all = ac.recorder().all();
            int now = pages(window, all.size(), page, next -> replays(viewer, next));
            Map<UUID, Integer> seen = new HashMap<>();
            for (int i = 0; i < all.size() && i < (now + 1) * INNER.length; i++) {
                Recorder.Record clip = all.get(i);
                int number = seen.merge(clip.suspect, 1, Integer::sum);
                if (i >= now * INNER.length) clip(window, viewer, INNER[i - now * INNER.length], clip, name(clip.suspect), number, true);
            }
            if (all.isEmpty()) {
                put(window, 31, item(Material.GRAY_DYE, "<#5b6170>Повторов нет", NAME + "Бой записывается,", NAME + "когда срабатывает проверка", "",
                        NAME + "Запись боёв: " + state(ac.getConfig().getBoolean("replays"))), null);
            }
        });
    }

    private void clip(Window window, Player viewer, int slot, Recorder.Record clip, String name, int number, boolean named) {
        put(window, slot, item(Material.SPYGLASS, named ? VIOLET + safe(name) + "</gradient> <white>бой " + number : VIOLET + "Повтор боя</gradient> <white>" + number,
                "<white>" + Messages.title(clip.check), NAME + "Когда: <white>" + ago(clip.time), NAME + "Бой: <white>" + (clip.length - clip.begin) / 20
                        + " с" + NAME + ", вся запись: <white>" + clip.length / 20 + " с", NAME + "Участников: <white>" + clip.actors, "",
                LEFT + "с начала драки", RIGHT + "вся запись", SHIFT + "медленно"), click -> {
            int current = ac.recorder().of(clip.suspect).indexOf(clip) + 1;
            if (current == 0) {
                redraw(window);
                return;
            }
            viewer.closeInventory();
            ac.replay().start(viewer, name, clip.suspect, current, click.shift, click.right);
        });
    }

    private String name(UUID id) {
        Agent.Dossier d = ac.agent().get(id);
        if (d != null) return d.name;
        return names.computeIfAbsent(id, key -> {
            String known = Bukkit.getOfflinePlayer(key).getName();
            return known == null ? "?" : known;
        });
    }

    private void settings(Player viewer, Section section) {
        show(viewer, Tab.SETTINGS, 45, "настройки", window -> {
            for (Section other : Section.values()) {
                boolean chosen = other == section;
                if (chosen) mark(window, 10 + other.ordinal() * 2);
                put(window, 10 + other.ordinal() * 2, item(other.icon, (chosen ? GOOD : GOLD) + other.title + "</gradient>", NAME + other.about, "",
                        chosen ? "<#55ef8c>Открыто сейчас" : LEFT + "открыть"), click -> settings(viewer, other));
            }
            switch (section) {
                case BAN -> {
                    toggle(window, viewer, 28, "agent.auto-ban", "Автобан", "Банить самому, когда улик достаточно");
                    toggle(window, viewer, 30, "agent.staff-immune", "Не банить персонал", "Ники из списка staff не банятся");
                    toggle(window, viewer, 32, "agent.ban-ip", "Бан и по IP", "Под одним IP могут играть несколько человек");
                    number(window, viewer, 34, "agent.ban-score", "Счёт для бана", 5, 20, 300, "Чем больше, тем позже бан");
                    number(window, viewer, 37, "agent.min-span-minutes", "Минут до бана", 1, 0, 120, "Сколько минимум проходит между уликами");
                    term(window, viewer, 39, 0, "Первый бан");
                    term(window, viewer, 41, 1, "Второй бан");
                    term(window, viewer, 43, 2, "Третий и дальше");
                }
                case EVIDENCE -> {
                    number(window, viewer, 28, "agent.episode-seconds", "Один эпизод, секунд", 10, 10, 600, "Всё за это время считается одной уликой");
                    number(window, viewer, 30, "agent.single-type-episodes", "Эпизодов одного вида", 1, 2, 50, "Сколько нужно, если вид читов только один");
                    number(window, viewer, 32, "agent.soft-limit", "Предел косвенных улик", 1, 0, 40, "Больше этого к счёту не добавят");
                    number(window, viewer, 34, "agent.half-life-days", "Дней до ослабления", 1, 1, 90, "За это время улика слабеет вдвое");
                    number(window, viewer, 37, "agent.clean-hours-half-life", "Часов честной игры", 1, 1, 100, "За это время без нарушений улика слабеет вдвое");
                    number(window, viewer, 39, "agent.max-ping", "Наибольший пинг", 50, 100, 1000, "При пинге выше улики не засчитываются");
                    number(window, viewer, 41, "agent.min-tps", "Наименьший TPS", 0.5, 10, 20, "При TPS ниже улики не засчитываются");
                }
                case DECOY -> {
                    toggle(window, viewer, 28, "decoy.enabled", "Копии для киллауры", "Боты, которых видит только читер");
                    number(window, viewer, 30, "decoy.min-score", "Копия появляется с", 0.05, 0.05, 1, "Средняя оценка ударов");
                    number(window, viewer, 32, "decoy.trap-score", "Копии летают с", 0.05, 0.05, 1, "Средняя оценка ударов");
                    number(window, viewer, 34, "decoy.copies", "Сколько копий летает", 1, 0, 6, "Рядом с целью");
                    toggle(window, viewer, 37, "decoy.fake-health", "Подмена здоровья", "Читерские метки видят случайное HP");
                    toggle(window, viewer, 39, "decoy.fake-items", "Подмена предметов", "Прочность и зачарования чужих вещей");
                    toggle(window, viewer, 41, "decoy.fake-armor", "Подмена брони", "Пойманный видит на игроках не ту броню");
                }
                case OTHER -> {
                    toggle(window, viewer, 28, "setback.enabled", "Возврат на место", "Отменять полёт, скорость и прочее");
                    number(window, viewer, 30, "setback.max-ping", "Возврат до пинга", 50, 100, 1000, "При пинге выше игрока не возвращаем");
                    toggle(window, viewer, 32, "replays", "Запись боёв", "Повтор боя, где сработала проверка");
                    toggle(window, viewer, 34, "daily-summary", "Сводка в полночь", "Присылать персоналу итоги дня");
                    toggle(window, viewer, 37, "tags.enabled", "Оценки над никами", "Видны только персоналу");
                    toggle(window, viewer, 39, "tags.percent", "Процент у оценки", "Общее подозрение: удары, движение и остальное");
                    number(window, viewer, 41, "tags.hits", "Ударов над ником", 1, 1, 10, "Сколько последних ударов показывать");
                    number(window, viewer, 43, "alerts.cooldown-seconds", "Пауза уведомлений", 1, 0, 120, "Секунд на одну проверку");
                    toggle(window, viewer, 44, "first-run-notice", "Напоминание о версии", "Это первая версия, баги и идеи - в Discord");
                }
            }
            put(window, 49, item(Material.KNOWLEDGE_BOOK, "<white>Перечитать config.yml", NAME + "Если вы меняли файл вручную", "", LEFT + "перечитать"), click -> {
                if (!admin(viewer)) return;
                run(viewer, "reload");
                redraw(window);
            });
        });
    }

    private void checks(Player viewer, Kind kind, int page) {
        show(viewer, Tab.CHECKS, 0, "проверки", window -> {
            var section = ac.getConfig().getConfigurationSection("checks");
            List<String> all = section == null ? List.of() : section.getKeys(false).stream()
                    .filter(check -> kind == Kind.ALL || Agent.style(check).equals(kind.style)).sorted(String.CASE_INSENSITIVE_ORDER).toList();
            List<String> indirect = ac.getConfig().getStringList("agent.indirect-checks");
            Map<String, Integer> caught = caught();
            int now = pages(window, all.size(), page, next -> checks(viewer, kind, next));
            for (int i = 0; i < INNER.length && now * INNER.length + i < all.size(); i++) {
                String check = all.get(now * INNER.length + i), key = "checks." + check + ".";
                boolean on = ac.getConfig().getBoolean(key + "enabled", true);
                put(window, INNER[i], item(on ? Material.LIME_DYE : Material.GRAY_DYE, (on ? GOOD : "<gradient:#7b8190:#5b6170>") + check + "</gradient>",
                        "<white>" + Messages.title(check), "", NAME + "Проверка: " + state(on),
                        NAME + "Улика: " + (indirect.contains(check) ? "<#ffd34d>косвенная" : "<#ff7b7b>надёжная"),
                        NAME + "Вес: <white>" + number(ac.getConfig().getDouble(key + "weight", 3)), NAME + "Попалось игроков: <white>" + caught.getOrDefault(check, 0), "",
                        LEFT + (on ? "выключить" : "включить"), RIGHT + "настроить"), click -> {
                    if (click.right) check(viewer, check, kind, now);
                    else change(window, viewer, key + "enabled", !on);
                });
            }
            for (Kind other : Kind.values()) {
                boolean chosen = other == kind;
                put(window, other.slot, item(chosen ? Material.LIME_CONCRETE : other.icon, (chosen ? GOOD : GOLD) + other.title + "</gradient>", chosen ? "<#55ef8c>Открыто сейчас" : LEFT + "показать"),
                        click -> checks(viewer, other, 0));
            }
        });
    }

    private void check(Player viewer, String check, Kind kind, int page) {
        show(viewer, Tab.CHECKS, 45, check, window -> {
            String key = "checks." + check + ".";
            put(window, 13, item(Material.BOOK, GOLD + check + "</gradient>", "<white>" + Messages.title(check),
                    NAME + "Попалось игроков: <white>" + caught().getOrDefault(check, 0)), null);
            toggle(window, viewer, 29, key + "enabled", "Проверка", "Выключенная ничего не ищет");
            listed(window, viewer, 31, "agent.indirect-checks", check, true, "Ведёт к бану", "Без этого улика только косвенная");
            var defaults = ac.getConfig().getDefaults();
            if (ac.getConfig().getStringList("setback.checks").contains(check) || defaults != null && defaults.getStringList("setback.checks").contains(check)) {
                listed(window, viewer, 33, "setback.checks", check, false, "Возврат на место", "Отменять такое движение");
            } else {
                put(window, 33, item(Material.GRAY_DYE, "<#5b6170>Возврата на место нет", NAME + "Он бывает только у движения"), null);
            }
            number(window, viewer, 39, key + "weight", "Вес улики", 1, 0, 30, "Сколько добавляет к счёту агента");
            number(window, viewer, 41, key + "alert-at", "Срабатываний до улики", 1, 1, 20, "Раньше этого не считается и не пишется");
            put(window, 45, item(Material.ARROW, "<white>К проверкам"), click -> checks(viewer, kind, page));
        });
    }

    private Map<String, Integer> caught() {
        Map<String, Integer> out = new HashMap<>();
        for (Agent.Dossier d : ac.agent().all()) d.episodes.stream().map(e -> e.check).distinct().forEach(check -> out.merge(check, 1, Integer::sum));
        return out;
    }

    private ItemStack switcher(boolean on, String name, String about) {
        return item(on ? Material.LIME_DYE : Material.GRAY_DYE, (on ? GOOD : "<gradient:#7b8190:#5b6170>") + name + "</gradient>",
                NAME + about, "", NAME + "Сейчас: " + state(on), "", LEFT + (on ? "выключить" : "включить"));
    }

    private void toggle(Window window, Player viewer, int slot, String key, String name, String about) {
        boolean on = ac.getConfig().getBoolean(key);
        put(window, slot, switcher(on, name, about), click -> change(window, viewer, key, !on));
    }

    private void listed(Window window, Player viewer, int slot, String key, String check, boolean inverted, String name, String about) {
        boolean has = ac.getConfig().getStringList(key).contains(check);
        put(window, slot, switcher(has != inverted, name, about), click -> {
            List<String> list = new ArrayList<>(ac.getConfig().getStringList(key));
            list.removeIf(check::equals);
            if (!has) list.add(check);
            change(window, viewer, key, list);
        });
    }

    private void number(Window window, Player viewer, int slot, String key, String name, double step, double least, double most, String about) {
        double now = ac.getConfig().getDouble(key);
        put(window, slot, item(Material.REPEATER, BLUE + name + "</gradient> <white>" + number(now), NAME + about, "", gauge((now - least) / (most - least), "#4facfe"),
                NAME + "От <white>" + number(least) + NAME + " до <white>" + number(most), "", LEFT + "прибавить " + number(step), RIGHT + "убавить " + number(step),
                SHIFT + "сразу на " + number(step * 5)), click -> {
            double by = click.shift ? step * 5 : step;
            double next = Math.round(Math.max(least, Math.min(most, now + (click.right ? -by : by))) * 100) / 100.0;
            change(window, viewer, key, next == Math.rint(next) && step >= 1 ? (Object) (int) next : (Object) next);
        });
    }

    private void term(Window window, Player viewer, int slot, int index, String name) {
        List<Integer> days = ac.getConfig().getIntegerList("agent.ban-days");
        int now = days.isEmpty() ? 7 : days.get(Math.min(index, days.size() - 1));
        put(window, slot, item(Material.CLOCK, GOLD + name + "</gradient> <white>" + term(now), NAME + "На сколько дней банить,", NAME + "0 означает навсегда", "",
                LEFT + "прибавить день", RIGHT + "убавить день", SHIFT + "сразу на 10"), click -> {
            int by = click.shift ? 10 : 1;
            List<Integer> next = new ArrayList<>();
            for (int i = 0; i < Math.max(3, days.size()); i++) next.add(days.isEmpty() ? 7 : days.get(Math.min(i, days.size() - 1)));
            int value = Math.max(0, Math.min(3650, now + (click.right ? -by : by)));
            for (int i = index; i < (index == 2 ? next.size() : index + 1); i++) next.set(i, value);
            change(window, viewer, "agent.ban-days", next);
        });
    }

    private static String gauge(double value, String color) {
        int full = (int) Math.round(Math.max(0, Math.min(1, value)) * 30);
        return "<" + color + ">" + "|".repeat(full) + "<#3a3f4b>" + "|".repeat(30 - full);
    }

    private static String term(int days) {
        return days > 0 ? days + " дн." : "навсегда";
    }

    private boolean admin(Player viewer) {
        if (viewer.hasPermission("pndetector.admin")) return true;
        viewer.sendMessage(ac.messages().line("<prefix><gray>Менять настройки может только администратор."));
        return false;
    }

    private void change(Window window, Player viewer, String key, Object value) {
        if (!admin(viewer)) return;
        ac.getConfig().set(key, value);
        ac.saveConfig();
        ac.applyDisguise();
        ac.agent().reload();
        ac.writeLog("НАСТРОЙКА " + key + " = " + value + ", изменил " + viewer.getName());
        redraw(window);
        for (Window other : List.copyOf(open.values())) if (other != window) redraw(other);
    }

    private void sure(Window window, Player viewer, int slot, String what, Material type, String name, Runnable action, String... lore) {
        String key = viewer.getUniqueId() + " " + what;
        boolean asked = confirm.getOrDefault(key, 0L) > System.currentTimeMillis();
        put(window, slot, asked ? item(Material.TNT, BAD + "Точно? Нажмите ещё раз</gradient>", name, "", NAME + "Через 5 секунд кнопка вернётся") : item(type, name, lore), click -> {
            long now = System.currentTimeMillis();
            Long until = confirm.get(key);
            if (until == null || until < now) {
                confirm.put(key, now + CONFIRM);
                redraw(window);
            } else if (until - now < CONFIRM - TOO_FAST) {
                confirm.remove(key);
                action.run();
            }
        });
    }

    private void ask(Player viewer) {
        viewer.closeInventory();
        searching.put(viewer.getUniqueId(), System.currentTimeMillis() + SEARCH);
        viewer.sendMessage(ac.messages().line("<prefix><gray>Напишите в чат ник или его часть. Его увидит только меню. Отмена: <white>-"));
    }

    private void watch(Player viewer, UUID id) {
        Player target = Bukkit.getPlayer(id);
        viewer.closeInventory();
        if (target != null) ac.watch().start(viewer, target);
    }

    private static void run(Player viewer, String command) {
        viewer.performCommand("pndetector " + command);
    }

    private List<Row> find(View view) {
        List<Row> out = new ArrayList<>();
        String query = view.query == null ? null : view.query.toLowerCase(Locale.ROOT);
        for (Agent.Dossier d : ac.agent().all()) {
            boolean online = Bukkit.getPlayer(d.id) != null, noted = !d.episodes.isEmpty();
            if (query != null ? d.name.toLowerCase(Locale.ROOT).contains(query) : switch (view.filter) {
                case SUSPECTS -> online && noted;
                case ONLINE -> online;
                case ALL -> noted || d.bans > 0;
                case BANNED -> d.bans > 0 && Bukkit.getOfflinePlayer(d.id).isBanned();
            }) out.add(new Row(d, online, percent(d)));
        }
        if (query != null || view.filter == Filter.ONLINE) {
            for (Player player : Bukkit.getOnlinePlayers()) {
                if (ac.agent().get(player.getUniqueId()) != null || query != null && !player.getName().toLowerCase(Locale.ROOT).contains(query)) continue;
                out.add(new Row(new Agent.Dossier(player.getUniqueId(), player.getName()), true, ac.percent(player)));
            }
        }
        out.sort(Comparator.comparing((Row row) -> !row.online).thenComparing(Comparator.comparingInt((Row row) -> row.percent / 10).reversed()).thenComparing(row -> row.dossier.name));
        return out;
    }

    private int percent(Agent.Dossier d) {
        Player online = Bukkit.getPlayer(d.id);
        return online != null ? ac.percent(online) : ac.agent().percent(d);
    }

    private List<Component> summary(Agent.Dossier d) {
        List<Component> lore = new ArrayList<>();
        int percent = percent(d);
        Player online = Bukkit.getPlayer(d.id);
        lore.add(flat(Messages.bar(percent / 100.0).append(Component.text(" " + percent + "%", Messages.danger(percent / 100.0)))));
        lore.add(text("<gray>Вердикт: <white>" + ac.agent().judge(d).title().toLowerCase(Locale.ROOT)));
        PlayerData data = online == null ? null : ac.data(online);
        if (data != null) {
            double average = data.actions.average();
            lore.add(text("<gray>Оценка ударов: ").append(average < 0 ? text("<#5b6170>ещё не бил")
                    : Component.text(String.format(Locale.ROOT, "%.2f", average), Messages.danger(average))));
            lore.add(text("<gray>Ping: <white>" + online.getPing() + " мс"));
        } else {
            lore.add(text(online == null ? "<#5b6170>Не в сети" : "<#5b6170>Не проверяется"));
        }
        List<String> reasons = Agent.reasons(d, 3);
        if (!reasons.isEmpty()) lore.add(text("<gray>За что:"));
        for (String reason : reasons) lore.add(text("<#ffb347>  " + reason));
        long last = d.episodes.stream().mapToLong(e -> e.last).max().orElse(0);
        if (last > 0) lore.add(text("<gray>Последний раз: <white>" + ago(last)));
        boolean banned = Bukkit.getOfflinePlayer(d.id).isBanned();
        if (d.bans > 0 || banned) lore.add(text("<gray>Банов: <white>" + d.bans + (banned ? "<#ff425c>, сейчас забанен" : "")));
        return lore;
    }

    static String ago(long time) {
        long minutes = (System.currentTimeMillis() - time) / 60_000;
        return minutes < 1 ? "только что" : minutes < 60 ? minutes + " мин назад" : minutes < 1440 ? minutes / 60 + " ч назад" : minutes / 1440 + " дн. назад";
    }

    private static String place(String place) {
        String[] parts = place.split(" ");
        try {
            int size = parts.length;
            String world = String.join(" ", List.of(parts).subList(0, size - 2));
            return safe(world) + ", около " + (Integer.parseInt(parts[size - 2]) * 48 + 24) + " " + (Integer.parseInt(parts[size - 1]) * 48 + 24);
        } catch (RuntimeException ex) {
            return safe(place);
        }
    }

    private static String state(boolean on) {
        return on ? "<#55ef8c>включено" : "<#ff425c>выключено";
    }

    private static String number(double value) {
        return value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.2f", value);
    }

    private static String safe(String text) {
        return text.replace("\\", "").replace("<", "\\<");
    }

    private Component text(String text) {
        return parsed.computeIfAbsent(text, line -> flat(ac.messages().line(line)));
    }

    private static Component flat(Component component) {
        return Component.empty().decoration(TextDecoration.ITALIC, false).append(component);
    }

    private ItemStack item(Material type, String name, String... lore) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(text(name));
        List<Component> lines = new ArrayList<>();
        for (int i = 0; i < lore.length; i++) if (!lore[i].isEmpty() || i + 1 < lore.length) lines.add(text(lore[i]));
        meta.lore(lines);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ATTRIBUTES);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack pane(Material type) {
        return panes.computeIfAbsent(type, glass -> {
            ItemStack item = item(glass, " ");
            try {
                ItemMeta meta = item.getItemMeta();
                meta.setHideTooltip(true);
                item.setItemMeta(meta);
            } catch (NoSuchMethodError old) {
                return item;
            }
            return item;
        });
    }

    private ItemStack head(Agent.Dossier d, List<Component> lore) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) item.getItemMeta();
        Player owner = Bukkit.getPlayer(d.id);
        if (owner != null) meta.setOwningPlayer(owner);
        meta.displayName(flat(Component.text(d.name, Messages.danger(percent(d) / 100.0))));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private int pages(Window window, int size, int page, IntConsumer go) {
        int pages = Math.max(1, (size + INNER.length - 1) / INNER.length), now = Math.max(0, Math.min(page, pages - 1));
        if (now > 0) put(window, 45, item(Material.ARROW, "<white>Предыдущая страница"), click -> go.accept(now - 1));
        if (now < pages - 1) put(window, 53, item(Material.ARROW, "<white>Следующая страница"), click -> go.accept(now + 1));
        put(window, 49, item(Material.BOOK, "<white>Страница " + (now + 1) + " из " + pages, NAME + "Всего: <white>" + size), null);
        return now;
    }

    private void go(Player viewer, Tab tab) {
        switch (tab) {
            case PLAYERS -> back(viewer);
            case REPLAYS -> replays(viewer, 0);
            case DAYS -> days(viewer);
            case CHECKS -> checks(viewer, Kind.ALL, 0);
            case SETTINGS -> settings(viewer, Section.BAN);
        }
    }

    private void mark(Window window, int slot) {
        for (int side : new int[]{slot - 1, slot + 1}) if (side >= 0 && side / 9 == slot / 9) window.next[side] = pane(Material.WHITE_STAINED_GLASS_PANE);
    }

    private void put(Window window, int slot, ItemStack item, Consumer<Click> click) {
        window.next[slot] = item;
        if (click != null) window.clicks.put(slot, click);
    }

    private void show(Player viewer, Tab tab, int filled, String title, Consumer<Window> draw) {
        Window same = open.get(viewer.getUniqueId());
        if (same != null && same.title.equals(title) && same.tab == tab && same.filled == filled) {
            same.draw = draw;
            redraw(same);
            return;
        }
        Window window = new Window();
        window.title = title;
        window.draw = draw;
        window.tab = tab;
        window.filled = filled;
        window.viewer = viewer;
        window.inventory = Bukkit.createInventory(window, SIZE, ac.messages().line(HEAD + title));
        redraw(window);
        viewer.openInventory(window.inventory);
        open.put(viewer.getUniqueId(), window);
    }

    private void redraw(Window window) {
        window.clicks.clear();
        window.next = new ItemStack[SIZE];
        for (Tab tab : Tab.values()) {
            boolean here = tab == window.tab;
            if (here) mark(window, tab.ordinal() * 2);
            put(window, tab.ordinal() * 2, item(tab.icon, (here ? GOOD : GOLD) + tab.title + "</gradient>", NAME + tab.about, "",
                    here ? "<#55ef8c>Вы здесь" : LEFT + "открыть"), click -> go(window.viewer, tab));
        }
        window.draw.accept(window);
        for (int slot = 0; slot < SIZE; slot++) {
            if (window.next[slot] != null) continue;
            boolean side = slot % 9 == 0 || slot % 9 == 8;
            if (slot < 9 || side && slot < 45) window.next[slot] = pane(window.tab.glass);
            else if (slot >= 45) window.next[slot] = pane(Material.BLACK_STAINED_GLASS_PANE);
            else if (slot < window.filled) window.next[slot] = pane(Material.GRAY_STAINED_GLASS_PANE);
        }
        for (int slot = 0; slot < SIZE; slot++) {
            if (!java.util.Objects.equals(window.shown[slot], window.next[slot])) window.inventory.setItem(slot, window.next[slot]);
        }
        window.shown = window.next;
    }
    public void tick() {
        long now = System.currentTimeMillis();
        confirm.values().removeIf(until -> until < now);
        searching.values().removeIf(until -> until < now);
        List.copyOf(open.values()).forEach(this::redraw);
    }

    public void closeAll() {
        for (UUID id : List.copyOf(open.keySet())) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.closeInventory();
        }
        open.clear();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder(false) instanceof Window window)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player player) || !player.hasPermission("pndetector.staff")) return;
        ClickType type = e.getClick();
        boolean right = type == ClickType.RIGHT || type == ClickType.SHIFT_RIGHT, shift = type == ClickType.SHIFT_LEFT || type == ClickType.SHIFT_RIGHT;
        if (!right && !shift && type != ClickType.LEFT) return;
        int slot = e.getRawSlot();
        if (slot < 0 || slot >= window.inventory.getSize() || !window.clicks.containsKey(slot)) return;
        player.playSound(player.getLocation(), "minecraft:ui.button.click", 0.4f, 1.2f);
        Consumer<Click> click = window.clicks.get(slot);
        Bukkit.getScheduler().runTask(ac, () -> {
            if (player.isOnline() && open.get(player.getUniqueId()) == window) click.accept(new Click(right, shift));
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder(false) instanceof Window) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof Window window) open.remove(e.getPlayer().getUniqueId(), window);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        views.remove(e.getPlayer().getUniqueId());
        searching.remove(e.getPlayer().getUniqueId());
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(org.bukkit.event.player.AsyncPlayerChatEvent e) {
        Player player = e.getPlayer();
        Long until = searching.remove(player.getUniqueId());
        if (until == null || until < System.currentTimeMillis()) return;
        e.setCancelled(true);
        String query = e.getMessage().strip();
        Bukkit.getScheduler().runTask(ac, () -> {
            if (!player.isOnline() || !player.hasPermission("pndetector.staff")) return;
            if (query.isEmpty() || query.equals("-")) back(player);
            else players(player, new View(Filter.ALL, 0, query.substring(0, Math.min(16, query.length()))));
        });
    }
}
