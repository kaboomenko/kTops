package com.kaboomenko.ktops.top;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Резолвер плейсхолдеров PlaceholderAPI (идентификатор {@code ktops}), независимый от самого PAPI.
 * <p>
 * Формат: {@code %ktops_<тип>_<ключ>[_<место>]%}, где тип — balance | kills | playtime (и алиасы).
 * <ul>
 *   <li>{@code name_N}, {@code value_N}, {@code raw_N}, {@code uuid_N}, {@code line_N} — игрок на месте N;</li>
 *   <li>{@code place}, {@code value}, {@code raw} — место и значение самого игрока;</li>
 *   <li>{@code size} — игроков в топе, {@code title} — название топа.</li>
 * </ul>
 * Оптимизация: срез топа и отформатированные строки кэшируются по версии топа, место игрока —
 * с TTL. Плагины вроде TAB запрашивают плейсхолдеры из других потоков, поэтому структуры
 * данных топа читаются только в главном потоке (см. {@link #resolve(UUID, String, boolean)}),
 * а остальным отдаётся последнее опубликованное состояние.
 */
public final class TopPlaceholders {

    public record Options(String emptyName, String emptyValue, String notRanked, long cacheMillis) {
    }

    @FunctionalInterface
    public interface ValueFormat {
        String format(TopType type, double value);
    }

    /** Срез топа одной версии и лениво вычисляемые строки для каждого места. */
    private static final class TypeCache {
        final Snapshot snapshot;
        final String[] names;
        final String[] values;
        final String[] raws;
        final String[] uuids;
        final String[] lines;

        TypeCache(Snapshot snapshot) {
            this.snapshot = snapshot;
            int n = snapshot.size();
            names = new String[n];
            values = new String[n];
            raws = new String[n];
            uuids = new String[n];
            lines = new String[n];
        }
    }

    /** Место/значение конкретного игрока; пересчитывается в главном потоке не чаще cacheMillis. */
    private static final class ViewerEntry {
        volatile int place = -1;
        volatile String value;
        volatile String raw;
        volatile long computedAt;
        volatile long lastRequested;
    }

    private static final TopType[] TYPES = TopType.all();

    private final TopManager top;
    private final ValueFormat format;
    private final Function<TopType, Component> titles;
    private final Supplier<String> lineTemplate;
    private final LongSupplier clock;
    private final MiniMessage mini = MiniMessage.miniMessage();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();

    private volatile Options options;
    private final AtomicReferenceArray<TypeCache> caches = new AtomicReferenceArray<>(TYPES.length);
    private final AtomicReferenceArray<String> titleCache = new AtomicReferenceArray<>(TYPES.length);
    private final List<ConcurrentHashMap<UUID, ViewerEntry>> viewers = new ArrayList<>(TYPES.length);

    public TopPlaceholders(TopManager top, ValueFormat format, Function<TopType, Component> titles,
                           Supplier<String> lineTemplate, Options options) {
        this(top, format, titles, lineTemplate, options, System::currentTimeMillis);
    }

    public TopPlaceholders(TopManager top, ValueFormat format, Function<TopType, Component> titles,
                           Supplier<String> lineTemplate, Options options, LongSupplier clock) {
        this.top = top;
        this.format = format;
        this.titles = titles;
        this.lineTemplate = lineTemplate;
        this.options = options;
        this.clock = clock;
        for (int i = 0; i < TYPES.length; i++) {
            viewers.add(new ConcurrentHashMap<>());
        }
    }

    /** Применить новые настройки и сбросить кэши (после /ktops reload). Главный поток. */
    public void reload(Options options) {
        this.options = options;
        for (int i = 0; i < TYPES.length; i++) {
            caches.set(i, null);
            titleCache.set(i, null);
            viewers.get(i).clear();
        }
    }

    /** Список плейсхолдеров для /papi info. */
    public static List<String> describe() {
        List<String> out = new ArrayList<>();
        for (TopType type : TYPES) {
            String t = type.id();
            out.add("%ktops_" + t + "_name_<место>%");
            out.add("%ktops_" + t + "_value_<место>%");
            out.add("%ktops_" + t + "_raw_<место>%");
            out.add("%ktops_" + t + "_uuid_<место>%");
            out.add("%ktops_" + t + "_line_<место>%");
            out.add("%ktops_" + t + "_place%");
            out.add("%ktops_" + t + "_value%");
            out.add("%ktops_" + t + "_raw%");
            out.add("%ktops_" + t + "_size%");
            out.add("%ktops_" + t + "_title%");
        }
        return out;
    }

    /**
     * Периодическое обновление из главного потока: публикует свежие срезы и пересчитывает
     * места игроков, которые недавно запрашивались (для асинхронных потребителей).
     */
    public void refresh(long now) {
        long ttl = options.cacheMillis();
        for (TopType type : TYPES) {
            typeCache(type, true);
            Map<UUID, ViewerEntry> map = viewers.get(type.ordinal());
            if (map.isEmpty()) {
                continue;
            }
            map.entrySet().removeIf(e -> now - e.getValue().lastRequested > 2 * ttl + 1000L);
            for (Map.Entry<UUID, ViewerEntry> e : map.entrySet()) {
                if (now - e.getValue().computedAt >= ttl) {
                    compute(type, e.getKey(), e.getValue(), now);
                }
            }
        }
    }

    /**
     * @param viewer     игрок, запросивший плейсхолдер (может быть null — консоль)
     * @param params     часть после {@code ktops_}
     * @param mainThread true, если вызов из главного потока сервера (можно читать топ напрямую)
     * @return текст или null, если плейсхолдер неизвестен
     */
    public String resolve(UUID viewer, String params, boolean mainThread) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        String lower = params.toLowerCase(Locale.ROOT);
        int sep = lower.indexOf('_');
        if (sep <= 0) {
            return null;
        }
        TopType type = TopType.parse(lower.substring(0, sep));
        if (type == null) {
            return null;
        }
        String rest = lower.substring(sep + 1);
        int sep2 = rest.indexOf('_');
        if (sep2 < 0) {
            return switch (rest) {
                case "place", "position", "rank" -> viewer(type, viewer, mainThread, 0);
                case "value", "amount" -> viewer(type, viewer, mainThread, 1);
                case "raw" -> viewer(type, viewer, mainThread, 2);
                case "size", "count" -> Integer.toString(top.size(type));
                case "title", "name" -> title(type);
                default -> null;
            };
        }
        String key = rest.substring(0, sep2);
        int place = parsePlace(rest.substring(sep2 + 1));
        if (place < 1) {
            return null;
        }
        TypeCache cache = typeCache(type, mainThread);
        int idx = place - 1;
        TopEntry entry = cache.snapshot.entry(place);
        Options o = options;
        return switch (key) {
            case "name", "player" -> entry == null ? o.emptyName()
                    : cached(cache.names, idx, () -> entry.name());
            case "value", "amount" -> entry == null ? o.emptyValue()
                    : cached(cache.values, idx, () -> toLegacy(format.format(type, entry.value())));
            case "raw" -> entry == null ? o.emptyValue()
                    : cached(cache.raws, idx, () -> raw(type, entry.value()));
            case "uuid" -> entry == null ? "" : cached(cache.uuids, idx, () -> entry.uuid().toString());
            case "line" -> entry == null ? o.emptyValue()
                    : cached(cache.lines, idx, () -> line(type, entry));
            default -> null;
        };
    }

    // ---------- внутреннее ----------

    private TypeCache typeCache(TopType type, boolean mainThread) {
        int i = type.ordinal();
        TypeCache cache = caches.get(i);
        if (mainThread) {
            Snapshot snapshot = top.snapshot(type);
            if (cache == null || cache.snapshot.version() != snapshot.version()) {
                cache = new TypeCache(snapshot);
                caches.set(i, cache);
            }
        } else if (cache == null) {
            cache = new TypeCache(new Snapshot(type, -1L, List.of()));
        }
        return cache;
    }

    private String viewer(TopType type, UUID uuid, boolean mainThread, int field) {
        Options o = options;
        if (uuid == null) {
            return field == 0 ? o.notRanked() : o.emptyValue();
        }
        long now = clock.getAsLong();
        ViewerEntry entry = viewers.get(type.ordinal()).computeIfAbsent(uuid, k -> new ViewerEntry());
        entry.lastRequested = now;
        if (mainThread && now - entry.computedAt >= o.cacheMillis()) {
            compute(type, uuid, entry, now);
        }
        if (entry.computedAt == 0L) {
            return field == 0 ? o.notRanked() : o.emptyValue();
        }
        return switch (field) {
            case 0 -> entry.place > 0 ? Integer.toString(entry.place) : o.notRanked();
            case 1 -> entry.value;
            default -> entry.raw;
        };
    }

    /** Только главный поток: placeOf обходит дерево топа. */
    private void compute(TopType type, UUID uuid, ViewerEntry entry, long now) {
        var record = top.get(uuid);
        int place = top.placeOf(type, uuid);
        double value = record == null ? 0.0D : type.value(record);
        entry.place = place;
        entry.value = toLegacy(format.format(type, value));
        entry.raw = raw(type, value);
        entry.computedAt = now;
    }

    private String title(TopType type) {
        int i = type.ordinal();
        String cached = titleCache.get(i);
        if (cached == null) {
            cached = legacy.serialize(titles.apply(type));
            titleCache.set(i, cached);
        }
        return cached;
    }

    private String line(TopType type, TopEntry entry) {
        Component component = mini.deserialize(lineTemplate.get(),
                Placeholder.component("top", titles.apply(type)),
                Placeholder.unparsed("place", Integer.toString(entry.place())),
                Placeholder.unparsed("player", entry.name()),
                Placeholder.parsed("value", format.format(type, entry.value())));
        return legacy.serialize(component);
    }

    private String toLegacy(String miniMessage) {
        return legacy.serialize(mini.deserialize(miniMessage));
    }

    /** Число без форматирования: баланс как есть, киллы — целое, время — секунды. */
    static String raw(TopType type, double value) {
        return switch (type) {
            case BALANCE -> BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
            case KILLS -> Long.toString((long) value);
            case PLAYTIME -> Long.toString((long) value / 1000L);
        };
    }

    private static int parsePlace(String s) {
        if (s.isEmpty() || s.length() > 4) {
            return -1;
        }
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return -1;
            }
            n = n * 10 + (c - '0');
        }
        return n;
    }

    private static String cached(String[] slot, int idx, Supplier<String> compute) {
        String v = slot[idx];
        if (v == null) {
            v = compute.get();
            slot[idx] = v; // гонка безвредна: все потоки вычисляют одну и ту же строку
        }
        return v;
    }
}
