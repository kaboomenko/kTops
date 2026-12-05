package com.kaboomenko.ktops.top;

import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TopPlaceholdersTest {

    private static final TopPlaceholders.Options OPTIONS = new TopPlaceholders.Options("---", "0", "-", 2000L);

    private TopManager manager;
    private TopPlaceholders placeholders;
    private long now;
    private PlayerRecordHolder players;

    private static final class PlayerRecordHolder {
        final UUID first = UUID.randomUUID();
        final UUID second = UUID.randomUUID();
        final UUID outsider = UUID.randomUUID();
    }

    @BeforeEach
    void setUp() {
        manager = new TopManager(10, true, Set.of(), Set.of());
        players = new PlayerRecordHolder();
        var a = manager.getOrCreate(players.first, "Alpha");
        var b = manager.getOrCreate(players.second, "Bravo");
        manager.getOrCreate(players.outsider, "Zero");
        manager.setBalance(a, 1500.5);
        manager.setBalance(b, 20);
        manager.setKills(a, 3);
        manager.addPlaytime(b, 90 * 60_000L);
        now = 100_000L;
        placeholders = new TopPlaceholders(manager,
                (type, value) -> type == TopType.PLAYTIME ? "<gold>" + (long) value / 60_000L + "м" : "$" + value,
                type -> Component.text("Топ " + type.id()),
                () -> "<place>. <player> - <value>",
                OPTIONS, () -> now);
    }

    @Test
    void resolvesEntriesByPlace() {
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", true));
        assertEquals("Bravo", placeholders.resolve(null, "bal_name_2", true));
        assertEquals("---", placeholders.resolve(null, "balance_name_3", true));
        assertEquals("$1500.5", placeholders.resolve(null, "balance_value_1", true));
        assertEquals("1500.5", placeholders.resolve(null, "balance_raw_1", true));
        assertEquals("20", placeholders.resolve(null, "balance_raw_2", true));
        assertEquals(players.first.toString(), placeholders.resolve(null, "balance_uuid_1", true));
        assertEquals("0", placeholders.resolve(null, "kills_value_2", true)); // у Bravo 0 киллов → место пустое
        assertEquals("5400", placeholders.resolve(null, "playtime_raw_1", true)); // 90 минут в секундах
        assertEquals("§690м", placeholders.resolve(null, "playtime_value_1", true)); // MiniMessage → legacy
        assertEquals("1. Alpha - $1500.5", placeholders.resolve(null, "balance_line_1", true));
        assertEquals("Топ balance", placeholders.resolve(null, "balance_title", true));
        assertEquals("3", placeholders.resolve(null, "balance_size", true));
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
        assertEquals("2", placeholders.resolve(players.second, "balance_place", true));
        assertEquals("$20.0", placeholders.resolve(players.second, "balance_value", true));
        assertEquals("-", placeholders.resolve(players.outsider, "balance_place", true));
        assertEquals("-", placeholders.resolve(null, "balance_place", true));

        // Значение поменялось, но кэш ещё жив
        manager.setBalance(manager.get(players.second), 5000);
        assertEquals("2", placeholders.resolve(players.second, "balance_place", true));
        // TTL истёк → пересчёт
        now += 2500L;
        assertEquals("1", placeholders.resolve(players.second, "balance_place", true));
    }

    @Test
    void asyncCallsNeverTouchRankingAndSeeRefreshedState() {
        // До первого обновления из главного потока асинхронный вызов видит пустой срез
        assertEquals("---", placeholders.resolve(null, "balance_name_1", false));
        assertEquals("-", placeholders.resolve(players.first, "balance_place", false));
        // Главный поток опубликовал состояние
        placeholders.refresh(now);
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", false));
        assertEquals("1", placeholders.resolve(players.first, "balance_place", false));
    }

    @Test
    void snapshotCacheFollowsTopVersion() {
        assertEquals("Alpha", placeholders.resolve(null, "balance_name_1", true));
        manager.setBalance(manager.get(players.second), 1_000_000);
        assertEquals("Bravo", placeholders.resolve(null, "balance_name_1", true));
        assertEquals("1000000", placeholders.resolve(null, "balance_raw_1", true));
    }

    @Test
    void rawFormatting() {
        assertEquals("0", TopPlaceholders.raw(TopType.BALANCE, 0));
        assertEquals("1234567.89", TopPlaceholders.raw(TopType.BALANCE, 1234567.89));
        assertEquals("100", TopPlaceholders.raw(TopType.BALANCE, 100.0));
        assertEquals("7", TopPlaceholders.raw(TopType.KILLS, 7));
        assertEquals("59", TopPlaceholders.raw(TopType.PLAYTIME, 59_999));
    }
}
