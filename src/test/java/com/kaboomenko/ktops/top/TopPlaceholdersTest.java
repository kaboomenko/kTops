package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.decor.Decor;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TopPlaceholdersTest {

    private static final TopPlaceholders.Options OPTIONS = new TopPlaceholders.Options("---", "0", "-", 2000L);

    private TopManager manager;
    private TopPlaceholders placeholders;
    private long now;
    private final Set<UUID> online = new HashSet<>();
    /** Ранги/титулы «из LuckPerms» и кого о них спрашивали. */
    private final Map<UUID, Decor> decors = new HashMap<>();
    private final Set<UUID> decorRequested = new HashSet<>();
    private String lineTemplate = "<place>. <player> - <value>";
    /** Форматтер (Vault/DecimalFormat) можно вызывать только из «главного потока» теста. */
    private boolean formatAllowed = true;
    private int formatCalls;

    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        create(10);
    }

    private void create(int depth) {
        manager = new TopManager(depth, true, Set.of(), Set.of());
        var a = manager.getOrCreate(first, "Alpha");
        var b = manager.getOrCreate(second, "Bravo");
        manager.getOrCreate(outsider, "Zero");
        manager.setBalance(a, 1500.5);
        manager.setBalance(b, 20);
        manager.setKills(a, 3);
        manager.addPlaytime(b, 90 * 60_000L);
        now = 100_000L;
        placeholders = new TopPlaceholders(manager, this::format,
                type -> Component.text("Топ " + type.id()),
                () -> lineTemplate,
                uuid -> {
                    decorRequested.add(uuid);
                    return decors.getOrDefault(uuid, Decor.EMPTY);
                },
                () -> "<rank> <white><nickname></white> <title>",
                place -> com.kaboomenko.ktops.config.PlaceColors.DEFAULTS.color(place),
                () -> online, OPTIONS, () -> now);
    }

    private String format(TopType type, double value) {
        if (!formatAllowed) {
            throw new AssertionError("форматтер вызван из асинхронного пути");
        }
        formatCalls++;
        return type == TopType.PLAYTIME ? "<gold>" + (long) value / 60_000L + "м" : "$" + value;
    }

    /** Несколько периодов cache-seconds с refresh, как в tick() плагина. */
    private void tickFor(long millis) {
        long end = now + millis;
        while (now < end) {
            now += OPTIONS.cacheMillis();
            placeholders.refresh(now);
        }
    }

    @Test
    void resolvesEntriesByPlace() {
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", true));
        assertEquals("Bravo", placeholders.resolve(null, "bal_name_2", true));
        assertEquals("---", placeholders.resolve(null, "balance_name_3", true));
        assertEquals("$1500.5", placeholders.resolve(null, "balance_value_1", true));
        assertEquals("1500.5", placeholders.resolve(null, "balance_raw_1", true));
        assertEquals("20", placeholders.resolve(null, "balance_raw_2", true));
        assertEquals(first.toString(), placeholders.resolve(null, "balance_uuid_1", true));
        assertEquals("0", placeholders.resolve(null, "kills_value_2", true)); // у Bravo 0 киллов → место пустое
        assertEquals("5400", placeholders.resolve(null, "playtime_raw_1", true)); // 90 минут в секундах
        assertEquals("§690м", placeholders.resolve(null, "playtime_value_1", true)); // MiniMessage → legacy
        assertEquals("1. Alpha - $1500.5", placeholders.resolve(null, "balance_line_1", true));
        assertEquals("Топ balance", placeholders.resolve(null, "balance_title", true));
        // size — только игроки в топе: Zero с нулями не считается
        assertEquals("2", placeholders.resolve(null, "balance_size", true));
        assertEquals("1", placeholders.resolve(null, "kills_size", true));
        assertEquals("1", placeholders.resolve(null, "playtime_count", true));
    }

    @Test
    void rejectsUnknownPlaceholders() {
        assertNull(placeholders.resolve(null, "unknown_name_1", true));
        assertNull(placeholders.resolve(null, "balance_name_abc", true));
        assertNull(placeholders.resolve(null, "balance_name_0", true));
        assertNull(placeholders.resolve(null, "balance_foo", true));
        assertNull(placeholders.resolve(null, "balance", true));
        assertNull(placeholders.resolve(null, "", true));
    }

    @Test
    void viewerPlaceIsCachedAndRefreshed() {
        assertEquals("2", placeholders.resolve(second, "balance_place", true));
        assertEquals("$20.0", placeholders.resolve(second, "balance_value", true));
        assertEquals("-", placeholders.resolve(outsider, "balance_place", true));
        assertEquals("-", placeholders.resolve(null, "balance_place", true));

        // Значение поменялось, но кэш ещё жив
        manager.setBalance(manager.get(second), 5000);
        assertEquals("2", placeholders.resolve(second, "balance_place", true));
        // TTL истёк → пересчёт
        now += 2500L;
        assertEquals("1", placeholders.resolve(second, "balance_place", true));
        assertEquals("$5000.0", placeholders.resolve(second, "balance_value", true));
        assertEquals("5000", placeholders.resolve(second, "balance_raw", true));
    }

    @Test
    void asyncCallsReadOnlyPublishedStateAndNeverFormat() {
        formatAllowed = false;
        // До первой публикации из главного потока асинхронный вызов видит пустое состояние
        assertEquals("---", placeholders.resolve(null, "balance_name_1", false));
        assertEquals("0", placeholders.resolve(null, "balance_value_1", false));
        assertEquals("-", placeholders.resolve(first, "balance_place", false));
        assertEquals("0", placeholders.resolve(null, "balance_size", false));
        assertEquals("Топ balance", placeholders.resolve(null, "balance_title", false));

        // Главный поток опубликовал состояние (форматирование — только здесь)
        formatAllowed = true;
        placeholders.refresh(now);
        formatAllowed = false;

        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", false));
        assertEquals("$1500.5", placeholders.resolve(null, "balance_value_1", false));
        assertEquals("1. Alpha - $1500.5", placeholders.resolve(null, "balance_line_1", false));
        assertEquals("§690м", placeholders.resolve(null, "playtime_value_1", false));
        assertEquals("2", placeholders.resolve(null, "balance_size", false));
        // Место игрока из опубликованного среза — ещё до его персонального пересчёта
        assertEquals("1", placeholders.resolve(first, "balance_place", false));
        assertEquals("$1500.5", placeholders.resolve(first, "balance_value", false));
        assertEquals("1500.5", placeholders.resolve(first, "balance_raw", false));
        assertEquals("-", placeholders.resolve(outsider, "balance_place", false));
    }

    @Test
    void asyncViewerSurvivesLongPollingIntervals() {
        create(1); // в опубликованном срезе только первое место — Bravo за его пределами
        placeholders.refresh(now);
        formatAllowed = false;
        assertEquals("-", placeholders.resolve(second, "balance_place", false)); // ещё не посчитан

        // Потребитель опрашивает раз в 10 секунд — запись не должна вытесняться
        for (int round = 0; round < 5; round++) {
            formatAllowed = true;
            tickFor(10_000L);
            formatAllowed = false;
            assertEquals("2", placeholders.resolve(second, "balance_place", false));
            assertEquals("$20.0", placeholders.resolve(second, "balance_value", false));
            assertEquals("20", placeholders.resolve(second, "balance_raw", false));
        }

        // Значение меняется — асинхронный читатель видит новое после публикации
        manager.setBalance(manager.get(second), 7000);
        formatAllowed = true;
        tickFor(2_000L);
        formatAllowed = false;
        assertEquals("1", placeholders.resolve(second, "balance_place", false));
        assertEquals("$7000.0", placeholders.resolve(second, "balance_value", false));

        // Долгий простой офлайн-игрока: запись вытеснена, но он в срезе — ответ из среза
        formatAllowed = true;
        now += 15 * 60_000L;
        placeholders.refresh(now);
        formatAllowed = false;
        assertEquals("1", placeholders.resolve(second, "balance_place", false));
        assertEquals("-", placeholders.resolve(first, "balance_place", false)); // вне среза глубины 1
        // Игрок онлайн → его место считается при каждом refresh без запросов
        online.add(first);
        formatAllowed = true;
        placeholders.refresh(now + 2000L);
        formatAllowed = false;
        assertEquals("2", placeholders.resolve(first, "balance_place", false));
    }

    @Test
    void onlinePlayersArePrecomputedForOneOffAsyncRequests() {
        create(1);
        online.add(second);
        placeholders.refresh(now);
        // Пока места этого типа никто не спрашивал, онлайн-игроки не обсчитываются (нет затрат зря)
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", false));
        // Первый запрос места включает пересчёт онлайн-игроков в refresh
        assertEquals("1", placeholders.resolve(first, "balance_place", false));
        tickFor(2000L);
        formatAllowed = false;
        // Разовый запрос для игрока, которого раньше никто не запрашивал (чат, join-сообщение)
        assertEquals("2", placeholders.resolve(second, "balance_place", false));
        assertEquals("$20.0", placeholders.resolve(second, "balance_value", false));
        // Другие типы не затронуты: kills у Bravo нет → не в топе
        assertEquals("-", placeholders.resolve(second, "kills_place", false));
    }

    @Test
    void snapshotIsRepublishedNotMoreOftenThanCacheSeconds() {
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", true));
        int calls = formatCalls;
        manager.setBalance(manager.get(second), 1_000_000);
        // Срез моложе cache-seconds — не пересобирается даже в главном потоке
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", true));
        assertEquals(calls, formatCalls);
        now += 2000L;
        assertEquals("Bravo", placeholders.resolve(null, "balance_name_1", true));
        assertEquals("1000000", placeholders.resolve(null, "balance_raw_1", true));
        assertTrue(formatCalls > calls);
        // Версия не менялась → повторный вызов ничего не форматирует
        calls = formatCalls;
        now += 2000L;
        assertEquals("Bravo", placeholders.resolve(null, "balance_name_1", true));
        assertEquals(calls, formatCalls);
    }

    @Test
    void reloadRepublishesWithNewTemplates() {
        placeholders.refresh(now);
        placeholders.reload(new TopPlaceholders.Options("нет", "нет", "вне", 2000L));
        placeholders.refresh(now);
        formatAllowed = false;
        assertEquals("нет", placeholders.resolve(null, "balance_name_5", false));
        assertEquals("вне", placeholders.resolve(outsider, "balance_place", false));
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", false));
    }

    @Test
    void rawFormatting() {
        assertEquals("0", TopPlaceholders.raw(TopType.BALANCE, 0));
        assertEquals("1234567.89", TopPlaceholders.raw(TopType.BALANCE, 1234567.89));
        assertEquals("100", TopPlaceholders.raw(TopType.BALANCE, 100.0));
        assertEquals("7", TopPlaceholders.raw(TopType.KILLS, 7));
        assertEquals("59", TopPlaceholders.raw(TopType.PLAYTIME, 59_999));
    }

    /** Убрать §-коды (в тестах нет Paper, hex-цвета огрубляются — сравниваем текст). */
    private static String strip(String s) {
        return s.replaceAll("§x(§[0-9a-fA-F]){6}", "").replaceAll("§[0-9a-fk-orA-FK-OR]", "");
    }

    @Test
    void rankTitleNicknameAndDisplayByPlace() {
        decors.put(first, Decor.of("&c[Admin] ", "<#00FF00>Герой", 1L));
        assertEquals("[Admin]", strip(placeholders.resolve(null, "balance_rank_1", true)));
        assertTrue(placeholders.resolve(null, "balance_rank_1", true).startsWith("§c"));
        assertEquals("Герой", strip(placeholders.resolve(null, "balance_title_1", true)));
        assertEquals("Alpha", placeholders.resolve(null, "balance_nickname_1", true));
        assertEquals("[Admin] Alpha Герой", strip(placeholders.resolve(null, "balance_display_1", true)));
        // У Bravo нет ни ранга, ни титула — без лишних пробелов
        assertEquals("", placeholders.resolve(null, "balance_rank_2", true));
        assertEquals("", placeholders.resolve(null, "balance_title_2", true));
        assertEquals("Bravo", strip(placeholders.resolve(null, "balance_display_2", true)));
        // Пустое место
        assertEquals("", placeholders.resolve(null, "balance_rank_3", true));
        assertEquals("---", placeholders.resolve(null, "balance_display_3", true));
        // Название топа без номера места — как раньше, плюс алиас top
        assertEquals("Топ balance", placeholders.resolve(null, "balance_title", true));
        assertEquals("Топ balance", placeholders.resolve(null, "balance_top", true));
        // Ранг/титул других мест не запрашивались — лишнего не грузим
        assertTrue(decorRequested.contains(first));
        assertTrue(decorRequested.contains(second));
        assertFalse(decorRequested.contains(outsider));
    }

    @Test
    void displayFollowsDecorUpdatesOnAsyncPath() {
        placeholders.refresh(now);
        formatAllowed = false;
        assertEquals("Bravo", strip(placeholders.resolve(null, "balance_display_2", false)));
        // LuckPerms догрузил ранг (kDesign) — строка пересчитывается без смены топа
        decors.put(second, Decor.of("<#FFAA00>Феникс", "&e✦ Легенда", 7L));
        assertEquals("Феникс Bravo ✦ Легенда", strip(placeholders.resolve(null, "balance_display_2", false)));
        assertEquals("Феникс", strip(placeholders.resolve(null, "balance_rank_2", false)));
        // Тот же stamp — из кэша (подменим данные, не меняя stamp: результат прежний)
        decors.put(second, new Decor("", "", Component.text("X"), Component.empty(), "X", "", 7L));
        assertEquals("Феникс Bravo ✦ Легенда", strip(placeholders.resolve(null, "balance_display_2", false)));
    }

    @Test
    void lineTemplateSupportsDecorTags() {
        lineTemplate = "<place>. <display> - <value>";
        create(10);
        decors.put(first, Decor.of("&c[Admin]", "", 3L));
        assertEquals("1. [Admin] Alpha - $1500.5", strip(placeholders.resolve(null, "balance_line_1", true)));
        decors.put(first, Decor.of("&c[Admin]", "&6Король", 4L));
        assertEquals("1. [Admin] Alpha Король - $1500.5", strip(placeholders.resolve(null, "balance_line_1", true)));
        // Шаблон без тегов ранга/титула — LuckPerms не трогаем
        lineTemplate = "<place>. <player> - <value>";
        create(10);
        decorRequested.clear();
        assertEquals("1. Alpha - $1500.5", placeholders.resolve(null, "balance_line_1", true));
        assertTrue(decorRequested.isEmpty());
    }

    @Test
    void newTopEntriesArePrefetchedUpToRequestedDepth() {
        assertEquals("Bravo", strip(placeholders.resolve(null, "balance_display_2", true)));
        UUID newcomer = UUID.randomUUID();
        manager.setBalance(manager.getOrCreate(newcomer, "Charlie"), 1_000_000);
        decorRequested.clear();
        now += 2000L;
        placeholders.refresh(now); // новый срез: места 1..2 подгружаются заранее
        assertTrue(decorRequested.contains(newcomer));
        assertTrue(decorRequested.contains(first));
        assertFalse(decorRequested.contains(second)); // теперь третий — глубже запрошенного
    }

    @Test
    void placeColorsInLineAndColorPlaceholder() {
        assertEquals("§x§0§0§f§b§0§a", placeholders.resolve(null, "balance_color_1", true));
        assertEquals("§x§f§f§c§4§0§0", placeholders.resolve(null, "kills_color_2", false));
        assertEquals("§x§f§f§0§0§3§4", placeholders.resolve(null, "balance_color_7", true)); // место пустое — цвет всё равно
        assertNull(placeholders.resolve(null, "balance_color_0", true));
        lineTemplate = "<place_color>#<place></place_color> <player>";
        create(10);
        String line = placeholders.resolve(null, "balance_line_1", true);
        assertEquals("#1 Alpha", strip(line));
        assertTrue(line.startsWith("§"), line); // номер окрашен (в тестах без Paper hex огрубляется)
    }
}
