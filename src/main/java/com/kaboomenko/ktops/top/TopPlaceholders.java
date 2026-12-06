package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.decor.Decor;
import com.kaboomenko.ktops.decor.DecorText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Резолвер плейсхолдеров PlaceholderAPI (идентификатор {@code ktops}), независимый от самого PAPI.
 * <p>
 * Формат: {@code %ktops_<тип>_<ключ>[_<место>]%}, где тип — balance | kills | playtime (и алиасы).
 * <ul>
 *   <li>{@code name_N}, {@code value_N}, {@code raw_N}, {@code uuid_N}, {@code line_N} — игрок на месте N;</li>
 *   <li>{@code rank_N}, {@code title_N} — ранг и титул игрока на месте N (kDesign / LuckPerms),
 *       {@code display_N} — ранг, ник и титул одной строкой;</li>
 *   <li>{@code place}, {@code value}, {@code raw} — место и значение самого игрока;</li>
 *   <li>{@code size} — игроков в топе, {@code top} (он же {@code title}) — название топа.</li>
 * </ul>
 * Потоки: плагины вроде TAB запрашивают плейсхолдеры из своих потоков, поэтому структуры топа,
 * {@link ValueFormat} (Vault, DecimalFormat) и конфиги читаются только в главном потоке — в
 * {@link #refresh(long)} и в вызовах {@link #resolve} с {@code mainThread=true}. Там готовится
 * опубликованное состояние: срез топа с уже отформатированными значениями и места онлайн-игроков.
 * Остальные потоки читают только его; из потокобезопасного там лишь MiniMessage → legacy и BigDecimal.
 */
public final class TopPlaceholders {

    public record Options(String emptyName, String emptyValue, String notRanked, long cacheMillis) {
    }

    @FunctionalInterface
    public interface ValueFormat {
        String format(TopType type, double value);
    }

    /** Срез топа одной версии; строки для мест вычисляются лениво из уже отформатированных значений. */
    private static final class TypeCache {
        final Snapshot snapshot;
        final Component title;
        final String titleLegacy;
        final String template;
        final String displayTemplate;
        final boolean lineUsesDecor;
        final long builtAt;
        /** Вывод ValueFormat для каждого места — заполняется в главном потоке до публикации. */
        final String[] formatted;
        final String[] names;
        final String[] values;
        final String[] raws;
        final String[] uuids;
        /** Строки, зависящие от ранга/титула: пересчитываются при смене версии данных игрока. */
        final Stamped[] lines;
        final Stamped[] displays;

        TypeCache(Snapshot snapshot, Component title, String titleLegacy, String template,
                  String displayTemplate, long builtAt) {
            this.snapshot = snapshot;
            this.title = title;
            this.titleLegacy = titleLegacy;
            this.template = template;
            this.displayTemplate = displayTemplate;
            this.lineUsesDecor = DecorText.uses(template);
            this.builtAt = builtAt;
            int n = snapshot.size();
            formatted = new String[n];
            names = new String[n];
            values = new String[n];
            raws = new String[n];
            uuids = new String[n];
            lines = new Stamped[n];
            displays = new Stamped[n];
        }
    }

    /** Строка, вычисленная для конкретной версии ранга/титула игрока. */
    private record Stamped(long stamp, String value) {
    }

    /** Значение игрока, отформатированное в главном потоке; legacy/raw считаются лениво. */
    private static final class Shown {
        final double value;
        final String formatted;
        volatile String legacy;
        volatile String raw;

        Shown(double value, String formatted) {
            this.value = value;
            this.formatted = formatted;
        }
    }

    /** Место и значение конкретного игрока. Пишется только в главном потоке. */
    private static final class ViewerEntry {
        volatile int place = -1;
        volatile Shown shown;
        volatile long computedAt;
        volatile long lastActive;
    }

    private static final TopType[] TYPES = TopType.all();
    private static final long MIN_IDLE_EVICT_MILLIS = 10L * 60_000L;

    private final TopManager top;
    private final ValueFormat format;
    private final Function<TopType, Component> titles;
    private final Supplier<String> lineTemplate;
    private final Supplier<String> displayTemplate;
    private final Function<UUID, Decor> decor;
    private final IntFunction<TextColor> placeColor;
    private final Supplier<? extends Collection<UUID>> online;
    private final LongSupplier clock;
    private final MiniMessage mini = MiniMessage.miniMessage();
    private final LegacyComponentSerializer legacy = LegacyComponentSerializer.legacySection();

    private volatile Options options;
    private final AtomicReferenceArray<TypeCache> caches = new AtomicReferenceArray<>(TYPES.length);
    private final AtomicIntegerArray sizes = new AtomicIntegerArray(TYPES.length);
    /** 1, если место/значение игрока этого типа когда-либо запрашивали — тогда refresh считает онлайн-игроков. */
    private final AtomicIntegerArray viewerUsed = new AtomicIntegerArray(TYPES.length);
    /** До какого места запрашивали ранг/титул — столько записей подгружаем заранее при смене топа. */
    private final AtomicIntegerArray decorDepth = new AtomicIntegerArray(TYPES.length);
    /** Когда последний раз запрашивали самое глубокое место; давно — глубина сбрасывается. */
    private final AtomicLongArray decorDepthAt = new AtomicLongArray(TYPES.length);
    private static final long DECOR_DEPTH_TTL_MILLIS = 5L * 60_000L;
    private final List<ConcurrentHashMap<UUID, ViewerEntry>> viewers = new ArrayList<>(TYPES.length);

    /**
     * @param decor           ранг/титул игрока (любой поток; возвращает то, что уже загружено)
     * @param displayTemplate шаблон «ранг ник титул» (kdesign.display-format)
     * @param placeColor      цвет номера места (top.place-colors), любой поток
     */
    public TopPlaceholders(TopManager top, ValueFormat format, Function<TopType, Component> titles,
                           Supplier<String> lineTemplate, Function<UUID, Decor> decor,
                           Supplier<String> displayTemplate, IntFunction<TextColor> placeColor,
                           Supplier<? extends Collection<UUID>> online, Options options) {
        this(top, format, titles, lineTemplate, decor, displayTemplate, placeColor, online, options,
                System::currentTimeMillis);
    }

    public TopPlaceholders(TopManager top, ValueFormat format, Function<TopType, Component> titles,
                           Supplier<String> lineTemplate, Function<UUID, Decor> decor,
                           Supplier<String> displayTemplate, IntFunction<TextColor> placeColor,
                           Supplier<? extends Collection<UUID>> online, Options options, LongSupplier clock) {
        this.top = top;
        this.format = format;
        this.titles = titles;
        this.lineTemplate = lineTemplate;
        this.decor = decor;
        this.displayTemplate = displayTemplate;
        this.placeColor = placeColor;
        this.online = online;
        this.options = options;
        this.clock = clock;
        for (int i = 0; i < TYPES.length; i++) {
            viewers.add(new ConcurrentHashMap<>());
        }
    }

    /**
     * Применить новые настройки и сбросить кэши (после /ktops reload). Главный поток.
     * Вызывающий должен сразу вызвать {@link #refresh(long)}, чтобы опубликовать новое состояние.
     */
    public void reload(Options options) {
        this.options = options;
        for (int i = 0; i < TYPES.length; i++) {
            caches.set(i, null);
            viewers.get(i).clear();
            decorDepth.set(i, 0);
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
            out.add("%ktops_" + t + "_rank_<место>%");
            out.add("%ktops_" + t + "_title_<место>%");
            out.add("%ktops_" + t + "_display_<место>%");
            out.add("%ktops_" + t + "_color_<место>%");
            out.add("%ktops_" + t + "_place%");
            out.add("%ktops_" + t + "_value%");
            out.add("%ktops_" + t + "_raw%");
            out.add("%ktops_" + t + "_size%");
            out.add("%ktops_" + t + "_top%");
        }
        return out;
    }

    /**
     * Периодическое обновление из главного потока (раз в cache-seconds): публикует свежие срезы,
     * размеры топов и места игроков — всех онлайн (если места этого типа когда-либо запрашивали)
     * и тех, кого запрашивали отдельно. Места считаются одним проходом по топу, O(n) на тип.
     */
    public void refresh(long now) {
        long idleEvict = Math.max(MIN_IDLE_EVICT_MILLIS, 10L * options.cacheMillis());
        for (TopType type : TYPES) {
            int i = type.ordinal();
            publish(type, now);
            sizes.set(i, top.size(type));
            Map<UUID, ViewerEntry> map = viewers.get(i);
            if (viewerUsed.get(i) != 0) {
                for (UUID uuid : online.get()) {
                    map.computeIfAbsent(uuid, k -> new ViewerEntry()).lastActive = now;
                }
            }
            if (map.isEmpty()) {
                continue;
            }
            map.entrySet().removeIf(e -> now - e.getValue().lastActive > idleEvict);
            // Копия: записи, добавленные другими потоками во время прохода, дождутся следующего refresh
            Map<UUID, ViewerEntry> targets = new HashMap<>(map);
            int[] remaining = {targets.size()};
            top.forEachVisible(type, (record, place) -> {
                ViewerEntry entry = targets.get(record.uuid());
                if (entry != null) {
                    fill(type, entry, place, type.value(record), now);
                    return --remaining[0] > 0;
                }
                return true;
            });
            for (Map.Entry<UUID, ViewerEntry> e : targets.entrySet()) {
                ViewerEntry entry = e.getValue();
                if (entry.computedAt != now) {
                    var record = top.get(e.getKey());
                    fill(type, entry, -1, record == null ? 0.0D : type.value(record), now);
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
                case "size", "count" -> Integer.toString(size(type, mainThread));
                case "top", "topname", "title", "name" -> title(type, mainThread);
                default -> null;
            };
        }
        String key = rest.substring(0, sep2);
        int place = parsePlace(rest.substring(sep2 + 1));
        if (place < 1) {
            return null;
        }
        if (key.equals("color")) {
            return legacyColor(placeColor.apply(place)); // цвет номера места, даже если оно пустое
        }
        TypeCache cache = typeCache(type, mainThread);
        int idx = place - 1;
        TopEntry entry = cache == null ? null : cache.snapshot.entry(place);
        Options o = options;
        return switch (key) {
            case "name", "player", "nickname", "nick" -> entry == null ? o.emptyName()
                    : cached(cache.names, idx, () -> entry.name());
            case "rank", "prefix" -> entry == null ? "" : decorOf(type, entry, place).rankLegacy();
            case "title", "suffix" -> entry == null ? "" : decorOf(type, entry, place).titleLegacy();
            case "display", "full" -> {
                if (entry == null) {
                    yield o.emptyName();
                }
                Decor d = decorOf(type, entry, place);
                yield stamped(cache.displays, idx, d.stamp(),
                        () -> legacy.serialize(DecorText.display(d, entry.name(), cache.displayTemplate)));
            }
            case "value", "amount" -> entry == null ? o.emptyValue()
                    : cached(cache.values, idx, () -> toLegacy(cache.formatted[idx]));
            case "raw" -> entry == null ? o.emptyValue()
                    : cached(cache.raws, idx, () -> raw(type, entry.value()));
            case "uuid" -> entry == null ? "" : cached(cache.uuids, idx, () -> entry.uuid().toString());
            case "line" -> {
                if (entry == null) {
                    yield o.emptyValue();
                }
                Decor d = cache.lineUsesDecor ? decorOf(type, entry, place) : Decor.EMPTY;
                yield stamped(cache.lines, idx, d.stamp(), () -> line(cache, entry, idx, d));
            }
            default -> null;
        };
    }

    // ---------- внутреннее ----------

    /** Опубликовать срез типа, если версия топа изменилась. Только главный поток. */
    private TypeCache publish(TopType type, long now) {
        int i = type.ordinal();
        TypeCache cache = caches.get(i);
        Snapshot snapshot = top.snapshot(type);
        if (cache != null && cache.snapshot.version() == snapshot.version()) {
            return cache;
        }
        Component title = titles.apply(type);
        cache = new TypeCache(snapshot, title, legacy.serialize(title), lineTemplate.get(),
                displayTemplate.get(), now);
        List<TopEntry> entries = snapshot.entries();
        for (int k = 0; k < cache.formatted.length; k++) {
            cache.formatted[k] = format.format(type, entries.get(k).value());
        }
        caches.set(i, cache); // volatile-публикация: читатели видят заполненный formatted
        // Новые игроки на запрашиваемых местах: ранг/титул начинают грузиться сразу.
        // Глубина, которую давно не запрашивали (разовый /papi parse ..._100), сбрасывается.
        if (decorDepth.get(i) > 0 && now - decorDepthAt.get(i) > DECOR_DEPTH_TTL_MILLIS) {
            decorDepth.set(i, 0);
        }
        int prefetch = Math.min(decorDepth.get(i), entries.size());
        for (int k = 0; k < prefetch; k++) {
            decor.apply(entries.get(k).uuid());
        }
        return cache;
    }

    /**
     * Срез для чтения. В главном потоке срез пересобирается не чаще cache-seconds (стоимость —
     * форматирование depth значений), в остальных отдаётся опубликованный; null — ещё ничего нет.
     */
    private TypeCache typeCache(TopType type, boolean mainThread) {
        TypeCache cache = caches.get(type.ordinal());
        if (mainThread && (cache == null || clock.getAsLong() - cache.builtAt >= options.cacheMillis())) {
            return publish(type, clock.getAsLong());
        }
        return cache;
    }

    private int size(TopType type, boolean mainThread) {
        int i = type.ordinal();
        if (mainThread) {
            int size = top.size(type);
            sizes.set(i, size);
            return size;
        }
        return sizes.get(i);
    }

    private String title(TopType type, boolean mainThread) {
        TypeCache cache = typeCache(type, mainThread);
        if (cache != null) {
            return cache.titleLegacy;
        }
        // до первой публикации: конфиг только читается, MiniMessage потокобезопасен
        return legacy.serialize(titles.apply(type));
    }

    private String viewer(TopType type, UUID uuid, boolean mainThread, int field) {
        Options o = options;
        if (uuid == null) {
            return field == 0 ? o.notRanked() : o.emptyValue();
        }
        int i = type.ordinal();
        if (viewerUsed.get(i) == 0) {
            viewerUsed.set(i, 1);
        }
        long now = clock.getAsLong();
        ViewerEntry entry = viewers.get(i).computeIfAbsent(uuid, k -> new ViewerEntry());
        entry.lastActive = now;
        if (mainThread && (entry.computedAt == 0L || now - entry.computedAt >= o.cacheMillis())) {
            compute(type, uuid, entry, now);
        }
        if (entry.computedAt == 0L) {
            // Асинхронный запрос до пересчёта: игрок в опубликованном срезе — отвечаем из него
            TypeCache cache = caches.get(i);
            int idx = cache == null ? -1 : indexOf(cache.snapshot, uuid);
            if (idx < 0) {
                return field == 0 ? o.notRanked() : o.emptyValue();
            }
            return switch (field) {
                case 0 -> Integer.toString(idx + 1);
                case 1 -> cached(cache.values, idx, () -> toLegacy(cache.formatted[idx]));
                default -> cached(cache.raws, idx, () -> raw(type, cache.snapshot.entries().get(idx).value()));
            };
        }
        Shown shown = entry.shown;
        return switch (field) {
            case 0 -> entry.place > 0 ? Integer.toString(entry.place) : o.notRanked();
            case 1 -> {
                String v = shown.legacy;
                if (v == null) {
                    v = toLegacy(shown.formatted);
                    shown.legacy = v;
                }
                yield v;
            }
            default -> {
                String v = shown.raw;
                if (v == null) {
                    v = raw(type, shown.value);
                    shown.raw = v;
                }
                yield v;
            }
        };
    }

    /** Только главный поток: placeOf обходит дерево топа. */
    private void compute(TopType type, UUID uuid, ViewerEntry entry, long now) {
        var record = top.get(uuid);
        fill(type, entry, top.placeOf(type, uuid), record == null ? 0.0D : type.value(record), now);
    }

    /** Только главный поток: форматтер (Vault/DecimalFormat) не потокобезопасен. */
    private void fill(TopType type, ViewerEntry entry, int place, double value, long now) {
        entry.place = place;
        Shown shown = entry.shown;
        if (shown == null || shown.value != value) {
            entry.shown = new Shown(value, format.format(type, value));
        }
        entry.computedAt = now;
    }

    private static int indexOf(Snapshot snapshot, UUID uuid) {
        List<TopEntry> entries = snapshot.entries();
        for (int k = 0; k < entries.size(); k++) {
            if (entries.get(k).uuid().equals(uuid)) {
                return k;
            }
        }
        return -1;
    }

    private String line(TypeCache cache, TopEntry entry, int idx, Decor d) {
        Component component = mini.deserialize(cache.template,
                Placeholder.component("top", cache.title),
                Placeholder.unparsed("place", Integer.toString(entry.place())),
                Placeholder.styling("place_color", placeColor.apply(entry.place())),
                DecorText.resolver(d, entry.name(), cache.displayTemplate),
                Placeholder.parsed("value", cache.formatted[idx]));
        return legacy.serialize(component);
    }

    /** Ранг/титул игрока на месте; запоминает глубину для предзагрузки. Любой поток. */
    private Decor decorOf(TopType type, TopEntry entry, int place) {
        int i = type.ordinal();
        if (place >= decorDepth.get(i)) {
            decorDepth.accumulateAndGet(i, place, Math::max);
            decorDepthAt.set(i, clock.getAsLong());
        }
        return decor.apply(entry.uuid());
    }

    private static String stamped(Stamped[] slot, int idx, long stamp, Supplier<String> compute) {
        Stamped v = slot[idx];
        if (v == null || v.stamp() != stamp) {
            v = new Stamped(stamp, compute.get());
            slot[idx] = v; // гонка безвредна: неизменяемая запись, вычисление потокобезопасно
        }
        return v.value();
    }

    private String toLegacy(String miniMessage) {
        return legacy.serialize(mini.deserialize(miniMessage));
    }

    /** Цвет в виде §x§R§R§G§G§B§B (понимают скорборды, TAB, голограммы с PlaceholderAPI). */
    static String legacyColor(TextColor color) {
        String hex = color.asHexString().substring(1);
        StringBuilder b = new StringBuilder(14).append("§x");
        for (int k = 0; k < hex.length(); k++) {
            b.append('§').append(hex.charAt(k));
        }
        return b.toString();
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
            slot[idx] = v; // гонка безвредна: вычисление потокобезопасно и даёт одну и ту же строку
        }
        return v;
    }
}
