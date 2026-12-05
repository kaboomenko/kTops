package com.kaboomenko.ktops.decor;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecorCacheTest {

    /** Фейковый LuckPerms: онлайн-игроки в памяти, офлайн — загрузка, завершаемая вручную. */
    private static final class FakeSource implements DecorCache.Source {
        final Map<UUID, DecorCache.Meta> online = new HashMap<>();
        final Map<UUID, DecorCache.Meta> storage = new HashMap<>();
        final List<UUID> loads = new ArrayList<>();
        final Map<UUID, CompletableFuture<DecorCache.Meta>> pending = new HashMap<>();
        boolean closed;

        @Override
        public DecorCache.Meta loaded(UUID uuid) {
            return online.get(uuid);
        }

        @Override
        public CompletableFuture<DecorCache.Meta> load(UUID uuid) {
            loads.add(uuid);
            CompletableFuture<DecorCache.Meta> f = new CompletableFuture<>();
            pending.put(uuid, f);
            return f;
        }

        void complete(UUID uuid) {
            pending.remove(uuid).complete(storage.get(uuid));
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private long now;
    private DecorCache cache;
    private FakeSource source;
    private final Set<UUID> pinned = new HashSet<>();

    @BeforeEach
    void setUp() {
        now = 1_000_000L;
        cache = new DecorCache(() -> now);
        source = new FakeSource();
        cache.configure(source, new DecorCache.Options(10 * 60_000L, 2, 8));
    }

    private void tick() {
        cache.tick(now, () -> pinned);
    }

    @Test
    void onlinePlayersAreReadOnNextTick() {
        UUID a = UUID.randomUUID();
        source.online.put(a, new DecorCache.Meta("&cA", "&eT"));
        assertSame(Decor.EMPTY, cache.get(a));
        long v = cache.version();
        tick();
        Decor d = cache.get(a);
        assertTrue(d.loaded());
        assertEquals("&cA", d.prefix());
        assertNotEquals(v, cache.version());
        assertTrue(source.loads.isEmpty(), "онлайн-игрок не должен грузиться из базы");
    }

    @Test
    void offlineLoadsAreRateLimitedAndAsync() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            UUID u = UUID.randomUUID();
            ids.add(u);
            source.storage.put(u, new DecorCache.Meta("p" + i, "s" + i));
            cache.get(u);
            cache.get(u); // повторный запрос не ставит в очередь второй раз
        }
        tick();
        assertEquals(2, source.loads.size()); // lookups-per-tick = 2
        tick();
        assertEquals(4, source.loads.size());
        source.complete(ids.get(0));
        assertEquals("p0", cache.get(ids.get(0)).prefix());
        tick();
        assertEquals(5, source.loads.size());
        assertEquals(5, new HashSet<>(source.loads).size(), "каждый игрок грузится один раз");
    }

    @Test
    void eventsUpdateOnlyTrackedPlayersAndBumpStampOnChange() {
        UUID a = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        source.online.put(a, new DecorCache.Meta("old", ""));
        cache.get(a);
        tick();
        long stamp = cache.get(a).stamp();
        // то же самое — версия не меняется
        cache.accept(a, () -> new DecorCache.Meta("old", ""));
        assertEquals(stamp, cache.get(a).stamp());
        // kDesign сменил цвет
        cache.accept(a, () -> new DecorCache.Meta("<#00FF00>new", ""));
        assertEquals("<#00FF00>new", cache.get(a).prefix());
        assertNotEquals(stamp, cache.get(a).stamp());
        // чужой игрок не отслеживается: supplier даже не вызывается
        cache.accept(stranger, () -> {
            throw new AssertionError("не должен вычисляться");
        });
        assertFalse(cache.tracked().contains(stranger));
    }

    @Test
    void offlinePlayersAreRefreshedAndUnpinnedEvicted() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        source.storage.put(a, new DecorCache.Meta("a1", ""));
        source.storage.put(b, new DecorCache.Meta("b1", ""));
        pinned.add(a);
        cache.get(a);
        cache.get(b);
        tick();
        source.complete(a);
        source.complete(b);
        assertEquals(2, source.loads.size());

        // через refresh-minutes — перечитать
        source.storage.put(a, new DecorCache.Meta("a2", ""));
        now += 10 * 60_000L + 1;
        tick(); // обслуживание ставит в очередь и сразу грузит
        source.complete(a);
        assertEquals("a2", cache.get(a).prefix());
        // b не в топе и давно не запрашивался — вытеснен; a в топе — остаётся
        assertTrue(cache.tracked().contains(a));
        assertFalse(cache.tracked().contains(b));
    }

    @Test
    void failedLoadDoesNotSpin() {
        UUID a = UUID.randomUUID();
        cache.get(a);
        tick();
        source.pending.remove(a).completeExceptionally(new RuntimeException("db down"));
        for (int i = 0; i < 20; i++) {
            now += 50;
            tick();
            cache.get(a);
        }
        assertEquals(1, source.loads.size());
        assertSame(Decor.EMPTY, cache.get(a));
    }

    @Test
    void disabledCacheReturnsEmptyAndClosesSource() {
        UUID a = UUID.randomUUID();
        source.online.put(a, new DecorCache.Meta("x", "y"));
        cache.get(a);
        tick();
        assertTrue(cache.get(a).loaded());
        cache.configure(null, new DecorCache.Options(60_000L, 2, 8));
        assertTrue(source.closed);
        assertFalse(cache.active());
        assertSame(Decor.EMPTY, cache.get(a));
        assertEquals(0, cache.size());
    }

    @Test
    void inFlightLimitIsRespected() {
        cache.configure(source, new DecorCache.Options(60_000L, 10, 3));
        for (int i = 0; i < 10; i++) {
            cache.get(UUID.randomUUID());
        }
        tick();
        assertEquals(3, source.loads.size());
        tick();
        assertEquals(3, source.loads.size());
        source.complete(source.loads.get(0));
        tick();
        assertEquals(4, source.loads.size());
    }
}
