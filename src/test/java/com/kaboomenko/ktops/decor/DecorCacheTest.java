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

    /** Фейковый LuckPerms: «в памяти» (онлайн/недавно загруженные) и хранилище с ручным завершением загрузки. */
    private static final class FakeSource implements DecorCache.Source {
        final Map<UUID, DecorCache.Meta> memory = new HashMap<>();
        final Map<UUID, DecorCache.Meta> storage = new HashMap<>();
        final List<UUID> loads = new ArrayList<>();
        final Map<UUID, CompletableFuture<DecorCache.Meta>> pending = new HashMap<>();
        boolean closed;

        @Override
        public DecorCache.Meta loaded(UUID uuid) {
            return memory.get(uuid);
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

        void fail(UUID uuid) {
            pending.remove(uuid).completeExceptionally(new RuntimeException("db down"));
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final DecorCache.Options OPTIONS = new DecorCache.Options(10 * 60_000L, 2, 8, 50_000_000L);

    private long now;
    private DecorCache cache;
    private FakeSource source;
    private final Set<UUID> shown = new HashSet<>();
    private final Set<UUID> inTop = new HashSet<>();
    private final List<String> warnings = new ArrayList<>();

    @BeforeEach
    void setUp() {
        now = 10_000_000L;
        cache = new DecorCache(() -> now);
        source = new FakeSource();
        cache.configure(source, OPTIONS);
        cache.warnings(warnings::add);
    }

    private void tick() {
        cache.tick(now, () -> new DecorCache.Pins(shown, inTop));
    }

    @Test
    void onlinePlayersAreReadOnNextTickOrImmediatelyWithGetNow() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        source.memory.put(a, new DecorCache.Meta("&cA", "&eT"));
        source.memory.put(b, new DecorCache.Meta("&9B", ""));
        assertSame(Decor.EMPTY, cache.get(a));
        long v = cache.version();
        tick();
        Decor d = cache.get(a);
        assertTrue(d.loaded());
        assertEquals("&cA", d.prefix());
        assertNotEquals(v, cache.version());
        // главный поток: онлайн-игрок без ожидания тика
        assertEquals("&9B", cache.getNow(b).prefix());
        assertTrue(source.loads.isEmpty(), "онлайн-игрок не должен грузиться из базы");
    }

    @Test
    void offlineLoadsAreRateLimitedAndAppliedOnMainThread() {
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
        long v = cache.version();
        source.complete(ids.get(0));
        // результат загрузки применяется только в тике (главный поток), версия — после публикации
        assertSame(Decor.EMPTY, cache.get(ids.get(0)));
        assertEquals(v, cache.version());
        tick();
        assertEquals("p0", cache.get(ids.get(0)).prefix());
        assertNotEquals(v, cache.version());
        assertEquals(5, source.loads.size());
        assertEquals(5, new HashSet<>(source.loads).size(), "каждый игрок грузится один раз");
    }

    @Test
    void eventsOnlyEnqueueAndFreshDataIsReadInTick() {
        UUID a = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        source.memory.put(a, new DecorCache.Meta("old", ""));
        cache.get(a);
        tick();
        long stamp = cache.get(a).stamp();
        long v = cache.version();
        // событие без изменений — версия не меняется
        cache.accept(a);
        tick();
        assertEquals(stamp, cache.get(a).stamp());
        assertEquals(v, cache.version());
        // kDesign: clear, затем add — два события; читается итоговое состояние
        source.memory.put(a, new DecorCache.Meta("", ""));
        cache.accept(a);
        source.memory.put(a, new DecorCache.Meta("<#00FF00>new", ""));
        cache.accept(a);
        assertEquals("old", cache.get(a).prefix()); // в потоке события ничего не пишется
        tick();
        assertEquals("<#00FF00>new", cache.get(a).prefix());
        assertNotEquals(stamp, cache.get(a).stamp());
        // чужой игрок не отслеживается
        cache.accept(stranger);
        tick();
        assertFalse(cache.tracked().contains(stranger));
    }

    @Test
    void staleLoadResultDoesNotOverwriteFresherMemory() {
        UUID a = UUID.randomUUID();
        source.storage.put(a, new DecorCache.Meta("from-db-old", ""));
        cache.get(a);
        tick(); // загрузка пошла
        // пока грузилось, kDesign загрузил игрока в LuckPerms и сменил ранг
        source.memory.put(a, new DecorCache.Meta("fresh", ""));
        source.complete(a);
        tick();
        assertEquals("fresh", cache.get(a).prefix());
    }

    @Test
    void onlyShownOrRecentlyWantedAreRefreshedAndUnpinnedEvicted() {
        UUID shownPlayer = UUID.randomUUID();   // на голограмме
        UUID topOnly = UUID.randomUUID();       // в топе, но не показывается
        UUID gone = UUID.randomUUID();          // выпал из топа
        for (UUID u : List.of(shownPlayer, topOnly, gone)) {
            source.storage.put(u, new DecorCache.Meta(u.toString().substring(0, 4), ""));
        }
        shown.add(shownPlayer);
        inTop.add(shownPlayer);
        inTop.add(topOnly);
        cache.get(shownPlayer);
        cache.get(topOnly);
        cache.get(gone);
        tick();
        tick();
        for (UUID u : List.of(shownPlayer, topOnly, gone)) {
            source.complete(u);
        }
        tick();
        assertEquals(3, source.loads.size());

        // через refresh-minutes: показываемый перечитывается, остальные — нет
        now += 11 * 60_000L;
        tick();
        assertEquals(4, source.loads.size());
        assertEquals(shownPlayer, source.loads.get(3));
        // в топе — остаётся, выпавший и давно не запрашиваемый — вытеснен
        assertTrue(cache.tracked().contains(topOnly));
        assertFalse(cache.tracked().contains(gone));
        // снова запросили (например, /baltop) — устаревшие данные перечитываются
        cache.get(topOnly);
        now += 1_000L;
        tick();
        assertEquals(topOnly, source.loads.get(4));
    }

    @Test
    void failedLoadsRetryAfterAMinuteNotEverySecond() {
        UUID a = UUID.randomUUID();
        source.storage.put(a, new DecorCache.Meta("v1", ""));
        shown.add(a);
        inTop.add(a);
        cache.get(a);
        tick();
        source.complete(a);
        tick();
        assertEquals("v1", cache.get(a).prefix());
        // плановое перечитывание падает: база LuckPerms лежит
        now += 11 * 60_000L;
        tick();
        assertEquals(2, source.loads.size());
        source.fail(a);
        for (int i = 0; i < 50; i++) { // 50 секунд
            now += 1_000L;
            tick();
        }
        assertEquals(2, source.loads.size(), "без повторов каждую секунду");
        assertEquals("v1", cache.get(a).prefix(), "старые данные сохраняются");
        assertEquals(1, warnings.size());
        now += 15_000L;
        tick();
        assertEquals(3, source.loads.size(), "повтор примерно через минуту");
        // первая загрузка нового игрока тоже не крутится
        UUID b = UUID.randomUUID();
        cache.get(b);
        tick();
        source.fail(b);
        for (int i = 0; i < 30; i++) {
            now += 1_000L;
            tick();
            cache.get(b);
        }
        assertEquals(1, source.loads.stream().filter(b::equals).count());
        assertSame(Decor.EMPTY, cache.get(b));
    }

    @Test
    void disabledCacheReturnsEmptyAndClosesSource() {
        UUID a = UUID.randomUUID();
        source.memory.put(a, new DecorCache.Meta("x", "y"));
        cache.get(a);
        tick();
        assertTrue(cache.get(a).loaded());
        cache.configure(null, OPTIONS);
        assertTrue(source.closed);
        assertFalse(cache.active());
        assertSame(Decor.EMPTY, cache.get(a));
        assertSame(Decor.EMPTY, cache.getNow(a));
        assertEquals(0, cache.size());
    }

    @Test
    void inFlightLimitIsRespected() {
        cache.configure(source, new DecorCache.Options(60_000L, 10, 3, 50_000_000L));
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

    @Test
    void timeBudgetSpreadsParsingOverTicks() {
        cache.configure(source, new DecorCache.Options(60_000L, 2, 8, 0L)); // бюджет исчерпан сразу
        UUID a = UUID.randomUUID();
        source.memory.put(a, new DecorCache.Meta("a", ""));
        cache.get(a);
        tick();
        assertSame(Decor.EMPTY, cache.get(a));
        cache.options(OPTIONS);
        tick();
        assertEquals("a", cache.get(a).prefix());
    }

    @Test
    void playerRequestedOnceIsNotReloadedLater() {
        for (int run = 0; run < 20; run++) { // разброс случайный — несколько прогонов
            setUp();
            UUID a = UUID.randomUUID();
            source.storage.put(a, new DecorCache.Meta("a", ""));
            inTop.clear();
            inTop.add(a); // в топе (не вытесняется), но не на голограмме
            cache.get(a);
            tick();
            source.complete(a);
            for (int s = 0; s < 20 * 60; s++) { // 20 минут без запросов
                now += 1_000L;
                tick();
            }
            assertEquals(1, source.loads.size(), "лишняя загрузка из базы");
        }
    }

    @Test
    void loweringRefreshOnReloadAppliesPromptly() {
        for (int run = 0; run < 20; run++) {
            setUp();
            cache.configure(source, new DecorCache.Options(1440 * 60_000L, 2, 8, 50_000_000L));
            UUID a = UUID.randomUUID();
            source.storage.put(a, new DecorCache.Meta("a", ""));
            shown.clear();
            shown.add(a);
            inTop.add(a);
            cache.get(a);
            tick();
            source.complete(a);
            tick();
            cache.options(new DecorCache.Options(60_000L, 2, 8, 50_000_000L)); // /ktops reload: 1 минута
            for (int s = 0; s < 3 * 60; s++) {
                now += 1_000L;
                tick();
            }
            assertTrue(source.loads.size() >= 2, "перечитывание должно начаться по новому интервалу");
        }
    }
}
