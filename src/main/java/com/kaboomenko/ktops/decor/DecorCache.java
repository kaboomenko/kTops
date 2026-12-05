package com.kaboomenko.ktops.decor;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Кэш рангов и титулов игроков из топов (префикс/суффикс LuckPerms, их ставит kDesign).
 * <p>
 * Загрузка только по требованию: {@link #get} из любого потока возвращает то, что уже есть,
 * и ставит игрока в очередь. Очередь разбирает {@link #tick} в главном потоке: онлайн-игроки
 * читаются сразу из памяти LuckPerms, офлайн — асинхронно из его хранилища, не больше
 * {@code lookupsPerTick} за тик. Изменения (команды kDesign, смена группы) приходят событием
 * LuckPerms через {@link #accept}; офлайн-игроки дополнительно перечитываются раз в
 * {@code refreshMillis}. Игроки, выпавшие из топов и давно не запрашиваемые, вытесняются.
 */
public final class DecorCache {

    /** Источник данных (LuckPerms). */
    public interface Source {
        /** Данные игрока, уже загруженного в LuckPerms (онлайн), или null. Быстро, без IO. */
        Meta loaded(UUID uuid);

        /** Загрузить из хранилища LuckPerms. Завершается в любом потоке. */
        CompletableFuture<Meta> load(UUID uuid);

        /** Отписаться от событий. */
        void close();
    }

    public record Meta(String prefix, String suffix) {
        public Meta {
            prefix = prefix == null ? "" : prefix;
            suffix = suffix == null ? "" : suffix;
        }
    }

    public record Options(long refreshMillis, int lookupsPerTick, int maxInFlight) {
    }

    private static final class Entry {
        volatile Decor decor = Decor.EMPTY;
        volatile Meta meta;
        volatile long loadedAt;
        volatile long lastWanted;
        /** Стоит в очереди или загружается — второй раз не ставим. */
        final AtomicBoolean queued = new AtomicBoolean();
    }

    /** Сколько держать игрока, который выпал из топов и больше не запрашивается. */
    static final long EVICT_MILLIS = 5L * 60_000L;
    /** Как часто проверять устаревание и вытеснение. */
    static final long MAINTENANCE_MILLIS = 1_000L;

    private final ConcurrentHashMap<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final Queue<UUID> queue = new ConcurrentLinkedQueue<>();
    private final AtomicLong stamps = new AtomicLong();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final LongSupplier clock;
    private volatile Source source;
    private volatile Options options = new Options(10L * 60_000L, 2, 8);
    private long nextMaintenance;

    public DecorCache() {
        this(System::currentTimeMillis);
    }

    public DecorCache(LongSupplier clock) {
        this.clock = clock;
    }

    /** Подключить источник (или null — выключить) и применить настройки. Главный поток. */
    public void configure(Source source, Options options) {
        Source old = this.source;
        if (old != null && old != source) {
            old.close();
        }
        this.options = options;
        if (source != old) {
            entries.clear();
            queue.clear();
            stamps.incrementAndGet(); // дисплеи перерисуются без старых данных
        }
        this.source = source;
    }

    /** Обновить настройки без смены источника (после /ktops reload). */
    public void options(Options options) {
        this.options = options;
    }

    public boolean active() {
        return source != null;
    }

    public void close() {
        configure(null, options);
    }

    /** Версия: меняется при любом изменении ранга/титула любого игрока. */
    public long version() {
        return stamps.get();
    }

    public int size() {
        return entries.size();
    }

    /** Ранг/титул игрока. Любой поток; если данных ещё нет — {@link Decor#EMPTY} и загрузка в очередь. */
    public Decor get(UUID uuid) {
        if (uuid == null || source == null) {
            return Decor.EMPTY;
        }
        Entry entry = entries.get(uuid);
        if (entry == null) {
            entry = entries.computeIfAbsent(uuid, k -> new Entry());
        }
        entry.lastWanted = clock.getAsLong();
        if (entry.loadedAt == 0L) {
            enqueue(uuid, entry);
        }
        return entry.decor;
    }

    /** Данные игрока изменились (событие LuckPerms). Любой поток; неотслеживаемые игроки игнорируются. */
    public void accept(UUID uuid, Supplier<Meta> meta) {
        Entry entry = entries.get(uuid);
        if (entry == null || source == null) {
            return;
        }
        Meta m = meta.get();
        if (m != null) {
            apply(entry, m, clock.getAsLong());
        }
    }

    /**
     * Главный поток, каждый тик: разобрать очередь загрузок; раз в секунду — перечитать
     * устаревшие записи и вытеснить ненужные. {@code pinned} — игроки, сейчас стоящие в топах
     * (вызывается только при обслуживании).
     */
    public void tick(long now, Supplier<? extends Set<UUID>> pinned) {
        Source src = source;
        if (src == null) {
            return;
        }
        Options o = options;
        if (now >= nextMaintenance) {
            nextMaintenance = now + MAINTENANCE_MILLIS;
            maintain(now, pinned.get(), o);
        }
        int budget = o.lookupsPerTick();
        // Онлайн-игроков читаем без ограничения: это обращение к памяти LuckPerms, не к базе.
        // Офлайн-игроков, на которых не хватило лимита, возвращаем в конец очереди.
        for (int scanned = 0, limit = queue.size(); scanned < limit; scanned++) {
            UUID uuid = queue.poll();
            if (uuid == null) {
                break;
            }
            Entry entry = entries.get(uuid);
            if (entry == null) {
                continue;
            }
            Meta loaded = src.loaded(uuid);
            if (loaded != null) {
                entry.queued.set(false);
                apply(entry, loaded, now);
                continue;
            }
            if (budget <= 0 || inFlight.get() >= o.maxInFlight()) {
                queue.add(uuid);
                continue;
            }
            budget--;
            load(src, uuid, entry);
        }
    }

    private void load(Source src, UUID uuid, Entry entry) {
        inFlight.incrementAndGet();
        CompletableFuture<Meta> future;
        try {
            future = src.load(uuid);
        } catch (RuntimeException e) {
            future = CompletableFuture.failedFuture(e);
        }
        future.whenComplete((meta, error) -> {
            inFlight.decrementAndGet();
            entry.queued.set(false);
            if (source != src) {
                return; // источник сменился (reload)
            }
            if (meta != null) {
                apply(entry, meta, clock.getAsLong());
            } else if (entry.loadedAt == 0L) {
                // Не удалось — повторим при обслуживании через refreshMillis, без горячего цикла
                entry.loadedAt = clock.getAsLong();
            }
        });
    }

    private void maintain(long now, Set<UUID> pinned, Options o) {
        for (Map.Entry<UUID, Entry> e : entries.entrySet()) {
            UUID uuid = e.getKey();
            Entry entry = e.getValue();
            boolean inTop = pinned.contains(uuid);
            if (!inTop && now - entry.lastWanted > EVICT_MILLIS) {
                entries.remove(uuid, entry);
                continue;
            }
            if (entry.loadedAt != 0L && now - entry.loadedAt >= o.refreshMillis()) {
                enqueue(uuid, entry);
            }
        }
    }

    private void enqueue(UUID uuid, Entry entry) {
        if (entry.queued.compareAndSet(false, true)) {
            queue.add(uuid);
        }
    }

    private void apply(Entry entry, Meta meta, long now) {
        if (!meta.equals(entry.meta)) {
            entry.decor = Decor.of(meta.prefix(), meta.suffix(), stamps.incrementAndGet());
            entry.meta = meta;
        }
        entry.loadedAt = now;
    }

    /** Для тестов и /ktops info: отслеживаемые игроки. */
    Set<UUID> tracked() {
        return entries.keySet();
    }

    int queued() {
        return queue.size();
    }
}
