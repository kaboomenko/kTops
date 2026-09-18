package com.kaboomenko.ktops.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SqliteStorageTest {

    @TempDir
    Path dir;

    @Test
    void writesAndReadsBackWithUpsert() throws Exception {
        File file = dir.resolve("data.db").toFile();
        UUID uuid = UUID.randomUUID();

        try (SqliteStorage storage = new SqliteStorage(LoggerFactory.getLogger("test"), file)) {
            storage.open();
            assertEquals(0, storage.loadAll().size());
            storage.saveAsync(List.of(
                    new RowSnapshot(uuid, "Steve", 10.5, 3, 60_000, null, null, 1L, 0),
                    new RowSnapshot(UUID.randomUUID(), "Alex", 1, 0, 0, "tex", "sig", 2L, 1))).join();
            // upsert той же записи
            storage.saveAsync(List.of(new RowSnapshot(uuid, "Steve2", 20, 4, 120_000, "v", null, 5L, 1))).join();
        }

        try (SqliteStorage storage = new SqliteStorage(LoggerFactory.getLogger("test"), file)) {
            storage.open();
            List<PlayerRecord> rows = storage.loadAll();
            assertEquals(2, rows.size());
            PlayerRecord steve = rows.stream().filter(r -> r.uuid().equals(uuid)).findFirst().orElseThrow();
            assertEquals("Steve2", steve.name());
            assertEquals(20, steve.balance());
            assertEquals(4, steve.kills());
            assertEquals(120_000, steve.playtime());
            assertEquals("v", steve.skinValue());
            assertNull(steve.skinSignature());
            assertEquals(5L, steve.lastSeen());
            assertEquals(1, steve.flags());
        }
    }
}
