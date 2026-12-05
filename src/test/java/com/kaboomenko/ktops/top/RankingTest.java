package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.data.PlayerRecord;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankingTest {

    private static PlayerRecord record(String name) {
        return new PlayerRecord(UUID.nameUUIDFromBytes(name.getBytes()), name);
    }

    @Test
    void ordersByValueDescendingAndUpdatesInPlace() {
        TopManager manager = new TopManager(3, true, Set.of(), Set.of());
        PlayerRecord a = manager.getOrCreate(UUID.randomUUID(), "a");
        PlayerRecord b = manager.getOrCreate(UUID.randomUUID(), "b");
        PlayerRecord c = manager.getOrCreate(UUID.randomUUID(), "c");
        PlayerRecord d = manager.getOrCreate(UUID.randomUUID(), "d");
        manager.setBalance(a, 100);
        manager.setBalance(b, 300);
        manager.setBalance(c, 200);
        manager.setBalance(d, 50);

        Snapshot s = manager.snapshot(TopType.BALANCE);
        assertEquals(List.of("b", "c", "a"), s.entries().stream().map(TopEntry::name).toList());
        assertEquals(1, s.entry(1).place());
        assertNull(s.entry(4));
        assertEquals(4, manager.placeOf(TopType.BALANCE, d.uuid()));

        // Падение лидера ниже всех: четвёртый игрок должен войти в топ-3
        manager.setBalance(b, 10);
        Snapshot s2 = manager.snapshot(TopType.BALANCE);
        assertEquals(List.of("c", "a", "d"), s2.entries().stream().map(TopEntry::name).toList());
        assertEquals(4, manager.placeOf(TopType.BALANCE, b.uuid()));
    }

    @Test
    void versionChangesOnlyWhenTopIsAffected() {
        TopManager manager = new TopManager(2, false, Set.of(), Set.of());
        PlayerRecord a = manager.getOrCreate(UUID.randomUUID(), "a");
        PlayerRecord b = manager.getOrCreate(UUID.randomUUID(), "b");
        PlayerRecord low = manager.getOrCreate(UUID.randomUUID(), "low");
        manager.setKills(a, 50);
        manager.setKills(b, 40);
        manager.setKills(low, 5);
        Snapshot s1 = manager.snapshot(TopType.KILLS);

        manager.setKills(low, 6); // всё ещё далеко от топ-2
        assertEquals(s1.version(), manager.snapshot(TopType.KILLS).version());

        manager.setKills(low, 45); // вошёл в топ-2
        Snapshot s2 = manager.snapshot(TopType.KILLS);
        assertNotEquals(s1.version(), s2.version());
        assertEquals(List.of("a", "low"), s2.entries().stream().map(TopEntry::name).toList());

        // Уменьшение значения игрока из топа тоже должно менять версию
        manager.setKills(a, 1);
        Snapshot s3 = manager.snapshot(TopType.KILLS);
        assertNotEquals(s2.version(), s3.version());
        assertEquals(List.of("low", "b"), s3.entries().stream().map(TopEntry::name).toList());
    }

    @Test
    void hidesZeroValuesAndExcludedPlayers() {
        TopManager manager = new TopManager(10, true, Set.of("Cheater"), Set.of());
        PlayerRecord zero = manager.getOrCreate(UUID.randomUUID(), "zero");
        PlayerRecord cheater = manager.getOrCreate(UUID.randomUUID(), "cheater");
        PlayerRecord ok = manager.getOrCreate(UUID.randomUUID(), "ok");
        manager.addPlaytime(cheater, 1_000_000);
        manager.addPlaytime(ok, 5_000);

        Snapshot s = manager.snapshot(TopType.PLAYTIME);
        assertEquals(List.of("ok"), s.entries().stream().map(TopEntry::name).toList());
        assertEquals(-1, manager.placeOf(TopType.PLAYTIME, zero.uuid()));
        assertEquals(-1, manager.placeOf(TopType.PLAYTIME, cheater.uuid()));
        assertTrue(cheater.hidden());

        manager.setPermHidden(ok, true);
        assertEquals(0, manager.snapshot(TopType.PLAYTIME).size());
        manager.setPermHidden(ok, false);
        assertEquals(1, manager.snapshot(TopType.PLAYTIME).size());
    }

    @Test
    void dirtyTrackingRoundTrip() {
        TopManager manager = new TopManager(5, true, Set.of(), Set.of());
        PlayerRecord a = manager.getOrCreate(UUID.randomUUID(), "a");
        manager.setBalance(a, 1);
        assertEquals(1, manager.dirtyCount());
        var rows = manager.drainDirty();
        assertEquals(1, rows.size());
        assertEquals(0, manager.dirtyCount());
        manager.requeueDirty(rows);
        assertEquals(1, manager.dirtyCount());
    }

    @Test
    void renamesKeepRanking() {
        TopManager manager = new TopManager(5, true, Set.of(), Set.of());
        PlayerRecord a = record("first");
        manager.loadAll(List.of(a));
        manager.setKills(a, 3);
        manager.setName(a, "renamed");
        assertEquals("renamed", manager.snapshot(TopType.KILLS).entry(1).name());
        assertEquals(1, manager.placeOf(TopType.KILLS, a.uuid()));
    }

    @Test
    void sizeCountsOnlyPositiveValuesWhenHidingZeros() {
        TopManager manager = new TopManager(3, true, Set.of(), Set.of());
        PlayerRecord a = manager.getOrCreate(UUID.randomUUID(), "a");
        PlayerRecord b = manager.getOrCreate(UUID.randomUUID(), "b");
        assertEquals(0, manager.size(TopType.KILLS));
        manager.setKills(a, 2);
        assertEquals(1, manager.size(TopType.KILLS));
        manager.setKills(b, 1);
        assertEquals(2, manager.size(TopType.KILLS));
        manager.setKills(a, 0);
        assertEquals(1, manager.size(TopType.KILLS));
        manager.setPermHidden(b, true); // скрытый игрок уходит из топа
        assertEquals(0, manager.size(TopType.KILLS));
        manager.setPermHidden(b, false);
        assertEquals(1, manager.size(TopType.KILLS));
        assertEquals(2, manager.ranking(TopType.KILLS).totalSize());

        // Без hide-zero-values считаются все учтённые
        manager.applySettings(false, Set.of(), Set.of());
        assertEquals(2, manager.size(TopType.KILLS));

        // Обход по местам совпадает с порядком топа
        List<String> visited = new ArrayList<>();
        manager.forEachVisible(TopType.KILLS, (r, place) -> {
            visited.add(place + ":" + r.name());
            return true;
        });
        assertEquals(List.of("1:b", "2:a"), visited);

        // При hide-zero-values обход останавливается на нулях
        manager.applySettings(true, Set.of(), Set.of());
        visited.clear();
        manager.forEachVisible(TopType.KILLS, (r, place) -> {
            visited.add(place + ":" + r.name());
            return true;
        });
        assertEquals(List.of("1:b"), visited);
    }
}
