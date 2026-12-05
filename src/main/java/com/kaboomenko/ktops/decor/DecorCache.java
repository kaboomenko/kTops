package com.kaboomenko.ktops.decor;

import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Кэш рангов и титулов игроков из топов (префикс/суффикс LuckPerms, их ставит kDesign).
 * <p>
 * Потоки: читать ({@link #get}) можно из любого потока — отдаётся уже готовый неизменяемый
 * {@link Decor}. Все записи делаются только в главном потоке, в {@link #tick}: события LuckPerms
 * ({@link #accept}) и завершённые загрузки лишь ставят игрока в очередь, а актуальные данные
 * читаются в тике из памяти LuckPerms. Поэтому изменения применяются в правильном порядке, и
 * {@link #version()} меняется только после публикации нового {@link Decor}.
 * <p>
 * Нагрузка: грузятся только запрошенные игроки. Онлайн-игроки читаются из памяти, офлайн —
 * асинхронно, не больше {@code lookupsPerTick} за тик и {@code maxInFlight} одновременно; разбор
 * текста ограничен {@code maxNanosPerTick}. Перечитываются раз в {@code refreshMillis} только те,
 * кто показывается на дисплеях или недавно запрашивался; неудачная загрузка повторяется не чаще
 * раза в минуту.
 */
public final class DecorCache {

    /** Источник данных (LuckPerms). */
    public interface Source {
        /** Данные игрока, уже загруженного в LuckPerms (онлайн или недавно загруженного), или null. Без IO. */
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

    public record Options(long refreshMillis, int lookupsPerTick, int maxInFlight, long maxNanosPerTick) {
    }

    /**
     * Кого держать и обновлять.
     *
     * @param shown игроки на местах, которые показывают голограммы/стенды: перечитываются всегда
     * @param inTop все игроки срезов топов: не вытесняются
     */
    public record Pins(Set<UUID> shown, Set<UUID> inTop) {
        public static final Pins NONE = new Pins(Set.of(), Set.of());
    }

    private static final class Entry {
        volatile Decor decor = Decor.EMPTY;
        /** Только главный поток. */
        Meta meta;
        volatile long loadedAt;
        volatile long lastWanted;
        /** Стоит в очереди — второй раз не ставим. */
        final AtomicBoolean queued = new AtomicBoolean();
        /** Идёт асинхронная загрузка. Только главный поток. */
        boolean loading;
    }

    private record Completion(UUID uuid, Entry entry, Meta meta, Throwable error) {
    }

    /** Сколько держать игрока, который выпал из топов и больше не запрашивается. */
    static final long EVICT_MILLIS = 5L * 60_000L;
    /** Как часто проверять устаревание и вытеснение. */
    static final long MAINTENANCE_MILLIS = 1_000L;
    /** Пауза перед повтором неудачной загрузки. */
    static final long RETRY_MILLIS = 60_000L;

    private final ConcurrentHashMap<UUID, Entry> entries = new ConcurrentHashMap<>();
    private final Queue<UUID> queue = new ConcurrentLinkedQueue<>();
    private final Queue<Completion> completed = new ConcurrentLinkedQueue<>();
    private final AtomicLong stamps = new AtomicLong();
    private final AtomicLong version = new AtomicLong();
    private final LongSupplier clock;
    private volatile Source source;
    private volatile Options options = new Options(10L * 60_000L, 2, 8, 1_000_000L);
    private Consumer<String> warn = msg -> { };
    private int inFlight;
    private long nextMaintenance;
    private long lastErrorLog = Long.MIN_VALUE;
    private int suppressedErrors;

    public DecorCache() {
        this(System::currentTimeMillis);
    }

    public DecorCache(LongSupplier clock) {
        this.clock = clock;
    }

    /** Куда писать предупреждения об ошибках загрузки (не чаще раза в минуту). */
    public void warnings(Consumer<String> warn) {
        this.warn = warn;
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
            completed.clear();
            inFlight = 0;
            version.incrementAndGet(); // дисплеи перерисуются без старых данных
        }
        this.source = source;
    }

    /** Обновить настройки без смены источника (после /ktops reload). Главный поток. */
    public void options(Options options) {
        long oldRefresh = this.options.refreshMillis();
        this.options = options;
        if (options.refreshMillis() < oldRefresh) {
            // Срок обновления мог быть сдвинут вперёд разбросом от старого интервала — подтянуть
            long now = clock.getAsLong();
            for (Entry entry : entries.values()) {
                if (entry.loadedAt != 0L && !entry.loading) {
                    entry.loadedAt = Math.max(1L, Math.min(entry.loadedAt, now + jitter(options.refreshMillis())));
                }
            }
        }
    }

    public boolean active() {
        return source != null;
    }

    public void close() {
        configure(null, options);
    }

    /** Версия: меняется после публикации нового ранга/титула любого игрока. */
    public long version() {
        return version.get();
    }

    public int size() {
        return entries.size();
    }

    /** Ранг/титул игрока. Любой поток; если данных ещё нет — {@link Decor#EMPTY} и загрузка в очередь. */
    public Decor get(UUID uuid) {
        Entry entry = touch(uuid);
        return entry == null ? Decor.EMPTY : entry.decor;
    }

    /**
     * То же, что {@link #get}, но только из главного потока: если игрок уже есть в памяти
     * LuckPerms (онлайн), данные читаются сразу, без ожидания тика.
     */
    public Decor getNow(UUID uuid) {
        Entry entry = touch(uuid);
        if (entry == null) {
            return Decor.EMPTY;
        }
        Source src = source;
        if (!entry.decor.loaded() && src != null) {
            Meta meta = src.loaded(uuid);
            if (meta != null) {
                apply(entry, meta, clock.getAsLong());
            }
        }
        return entry.decor;
    }

    private Entry touch(UUID uuid) {
        if (uuid == null || source == null) {
            return null;
        }
        Entry entry = entries.get(uuid);
        if (entry == null) {
            entry = entries.computeIfAbsent(uuid, k -> new Entry());
        }
        entry.lastWanted = clock.getAsLong();
        if (entry.loadedAt == 0L) {
            enqueue(uuid, entry);
        }
        return entry;
    }

    /**
     * Данные игрока изменились (событие LuckPerms). Любой поток: только ставит отслеживаемого
     * игрока в очередь, сами данные прочитаются в главном потоке.
     */
    public void accept(UUID uuid) {
        Entry entry = entries.get(uuid);
        if (entry != null && source != null) {
            enqueue(uuid, entry);
        }
    }

    /**
     * Главный поток, каждый тик: применить завершённые загрузки, раз в секунду — обслуживание
     * (устаревание, вытеснение), затем разобрать очередь в пределах лимитов.
     */
    public void tick(long now, Supplier<Pins> pins) {
        Source src = source;
        if (src == null) {
            return;
        }
        Options o = options;
        long deadline = System.nanoTime() + o.maxNanosPerTick();

        Completion done;
        while ((done = completed.poll()) != null) {
            inFlight = Math.max(0, inFlight - 1);
            Entry entry = done.entry();
            entry.loading = false;
            if (entries.get(done.uuid()) != entry) {
                continue; // вытеснен или источник сменился
            }
            // Только что загруженный пользователь лежит в памяти LuckPerms: берём самое свежее
            Meta fresh = src.loaded(done.uuid());
            Meta meta = fresh != null ? fresh : done.meta();
            if (meta != null) {
                apply(entry, meta, now);
            } else {
                failed(entry, now, done.error());
            }
        }

        if (now >= nextMaintenance) {
            nextMaintenance = now + MAINTENANCE_MILLIS;
            maintain(now, pins.get(), o);
        }

        int budget = o.lookupsPerTick();
        for (int scanned = 0, limit = queue.size(); scanned < limit; scanned++) {
            if (System.nanoTime() > deadline) {
                break; // остальное — в следующих тиках
            }
            UUID uuid = queue.poll();
            if (uuid == null) {
                break;
            }
            Entry entry = entries.get(uuid);
            if (entry == null) {
                continue;
            }
            // Сначала снять флаг, потом читать: событие, пришедшее после чтения, снова поставит в очередь
            entry.queued.set(false);
            Meta loaded = src.loaded(uuid);
            if (loaded != null) {
                apply(entry, loaded, now);
                continue;
            }
            if (entry.loading) {
                continue; // загрузка уже идёт, её результат применится сам
            }
            if (entry.loadedAt != 0L && now - entry.loadedAt < o.refreshMillis()) {
                continue; // данные свежие (или недавняя неудача ждёт паузы) — в базу не ходим
            }
            if (budget <= 0 || inFlight >= o.maxInFlight()) {
                enqueue(uuid, entry);
                continue;
            }
            budget--;
            load(src, uuid, entry);
        }
    }

    private void load(Source src, UUID uuid, Entry entry) {
        entry.loading = true;
        inFlight++;
        CompletableFuture<Meta> future;
        try {
            future = src.load(uuid);
        } catch (RuntimeException e) {
            future = CompletableFuture.failedFuture(e);
        }
        future.whenComplete((meta, error) -> {
            if (source == src) {
                completed.add(new Completion(uuid, entry, meta, error));
            }
        });
    }

    private void maintain(long now, Pins pins, Options o) {
        for (Map.Entry<UUID, Entry> e : entries.entrySet()) {
            UUID uuid = e.getKey();
            Entry entry = e.getValue();
            boolean wantedRecently = now - entry.lastWanted < o.refreshMillis();
            if (!pins.inTop().contains(uuid) && now - entry.lastWanted > EVICT_MILLIS) {
                entries.remove(uuid, entry);
                continue;
            }
            if (entry.loadedAt != 0L && !entry.loading && now - entry.loadedAt >= o.refreshMillis()
                    && (pins.shown().contains(uuid) || wantedRecently)) {
                enqueue(uuid, entry);
            }
        }
    }

    private void enqueue(UUID uuid, Entry entry) {
        if (entry.queued.compareAndSet(false, true)) {
            queue.add(uuid);
        }
    }

    /** Только главный поток. */
    private void apply(Entry entry, Meta meta, long now) {
        if (!meta.equals(entry.meta)) {
            long stamp = stamps.incrementAndGet();
            Decor decor;
            try {
                decor = Decor.of(meta.prefix(), meta.suffix(), stamp);
            } catch (RuntimeException | StackOverflowError e) {
                // чужой префикс, который не разобрался (или патологически длинный), — текстом, а не роняем тик
                decor = Decor.plain(meta.prefix(), meta.suffix(), stamp);
                warn.accept("Не удалось разобрать префикс/суффикс «" + meta.prefix() + "» / «"
                        + meta.suffix() + "»: " + e.getMessage());
            }
            entry.decor = decor;
            entry.meta = meta;
            version.incrementAndGet(); // после публикации: читатель новой версии видит новый Decor
        }
        // Небольшой разброс, чтобы перечитывания не шли одной пачкой каждые refresh-minutes.
        // Только вперёд: иначе разово запрошенный игрок устаревал бы раньше, чем закроется окно
        // «недавно запрошен», и грузился бы из базы ещё раз впустую.
        entry.loadedAt = Math.max(1L, now + jitter(options.refreshMillis()));
    }

    private static long jitter(long refresh) {
        return refresh >= 20 ? ThreadLocalRandom.current().nextLong(refresh / 10 + 1) : 0L;
    }

    /** Загрузка не удалась: старые данные остаются, повтор — через {@link #RETRY_MILLIS}. */
    private void failed(Entry entry, long now, Throwable error) {
        long retry = Math.min(RETRY_MILLIS, options.refreshMillis());
        entry.loadedAt = Math.max(1L, now - options.refreshMillis() + retry);
        if (lastErrorLog == Long.MIN_VALUE || now - lastErrorLog >= RETRY_MILLIS) {
            String extra = suppressedErrors > 0 ? " (и ещё ошибок: " + suppressedErrors + ")" : "";
            warn.accept("Не удалось загрузить ранг/титул из LuckPerms: "
                    + (error == null ? "нет данных" : error) + extra);
            lastErrorLog = now;
            suppressedErrors = 0;
        } else {
            suppressedErrors++;
        }
    }

    /** Для тестов и /ktops info: отслеживаемые игроки. */
    Set<UUID> tracked() {
        return entries.keySet();
    }

    int queued() {
        return queue.size();
    }
}
