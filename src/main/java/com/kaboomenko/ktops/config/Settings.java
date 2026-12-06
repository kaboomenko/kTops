package com.kaboomenko.ktops.config;

import com.kaboomenko.ktops.top.TopType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Типизированные настройки из config.yml. Неизменяемый объект, пересоздаётся при reload. */
public final class Settings {

    /**
     * Внешний вид TextDisplay (голограммы и подписи стендов).
     *
     * @param splitLines  каждая строка — отдельный TextDisplay со своей подложкой (как ряды GHolo)
     * @param lineSpacing расстояние между строками в режиме splitLines, блоков при scale 1
     * @param billboard   CENTER | VERTICAL | HORIZONTAL | FIXED
     */
    public record TextStyle(float viewRange, boolean seeThrough, boolean shadow, String background,
                            int lineWidth, float scale, boolean fullBright, String alignment,
                            boolean splitLines, double lineSpacing, String billboard) {
    }

    /** Шаблон строк голограммы. */
    public record TextFormat(List<String> header, List<String> footer, String line, String emptyLine) {
    }

    public record StandStyle(boolean protect, Material emptyHead, boolean labelEnabled, double labelOffset,
                             TextStyle labelStyle, List<String> labelLines, List<String> labelEmptyLines) {
    }

    public final int pageSize;
    public final int maxPages;
    public final boolean showYourPlace;
    public final boolean hideZeroValues;
    public final PlaceColors placeColors;

    public final boolean balanceEnabled;
    public final int onlineBatchPerTick;
    public final int offlineRescanMinutes;
    public final int offlineBatchPerTick;
    public final double offlineMaxMillisPerTick;
    public final boolean essentialsEvents;
    public final boolean pollOnlineWhenEssentialsHooked;
    public final boolean offlineRescanWhenEssentialsHooked;
    public final String balanceFormat;
    public final String balanceDecimalPattern;
    public final int compactDecimals;
    public final String balancePrefix;
    public final String balanceSuffix;

    public final boolean killsEnabled;
    public final int sameVictimCooldownSeconds;

    public final boolean playtimeEnabled;
    public final String playtimeFormat;
    public final String playtimeFormatNoDays;
    public final boolean importVanillaOnJoin;

    public final int refreshTicks;
    public final boolean snapToBlockCenter;
    public final double hologramCreateYOffset;
    public final TextStyle hologramStyle;
    private final Map<TopType, TextFormat> hologramFormats = new EnumMap<>(TopType.class);
    private final Map<TopType, TextFormat> hologramSingleFormats = new EnumMap<>(TopType.class);
    public final StandStyle stand;

    public final boolean headsFetchMojang;
    public final int headLookupIntervalTicks;
    public final int headRetryMinutes;

    public final int saveIntervalSeconds;
    public final int importBatchPerTick;
    public final double importMaxMillisPerTick;

    public final boolean decorEnabled;
    public final String decorDisplayFormat;
    public final int decorRefreshMinutes;
    public final int decorLookupsPerTick;
    public final double decorMaxMillisPerTick;
    /** Используют ли шаблоны голограмм/подписей стендов ранг или титул (тогда их грузим). */
    public final boolean decorInDisplays;

    public final boolean placeholdersEnabled;
    public final String placeholdersEmptyName;
    public final String placeholdersEmptyValue;
    public final String placeholdersNotRanked;
    public final int placeholdersCacheSeconds;

    /** Предупреждения, собранные при чтении конфига (выводятся плагином в лог). */
    public final List<String> warnings;

    public final Set<String> excludedNames;
    public final Set<UUID> excludedUuids;

    private Settings(FileConfiguration c) {
        List<String> warnings = new java.util.ArrayList<>();
        pageSize = clamp(c.getInt("top.page-size", 10), 1, 100);
        maxPages = clamp(c.getInt("top.max-pages", 10), 1, 100);
        showYourPlace = c.getBoolean("top.show-your-place", true);
        hideZeroValues = c.getBoolean("top.hide-zero-values", true);
        placeColors = PlaceColors.parse(c.getConfigurationSection("top.place-colors"), warnings);

        balanceEnabled = c.getBoolean("balance.enabled", true);
        onlineBatchPerTick = clamp(c.getInt("balance.online-batch-per-tick", 15), 1, 1000);
        offlineRescanMinutes = Math.max(0, c.getInt("balance.offline-rescan-minutes", 15));
        offlineBatchPerTick = clamp(c.getInt("balance.offline-batch-per-tick", 2), 1, 100);
        offlineMaxMillisPerTick = clampD(c.getDouble("balance.offline-max-millis-per-tick", 1.0D), 0.1D, 50.0D);
        essentialsEvents = c.getBoolean("balance.essentials-events", true);
        pollOnlineWhenEssentialsHooked = c.getBoolean("balance.poll-online-when-essentials-hooked", false);
        offlineRescanWhenEssentialsHooked = c.getBoolean("balance.offline-rescan-when-essentials-hooked", false);
        balanceFormat = c.getString("balance.format", "vault").toLowerCase(Locale.ROOT);
        balanceDecimalPattern = c.getString("balance.decimal-pattern", "#,##0.##");
        compactDecimals = clamp(c.getInt("balance.compact-decimals", 1), 0, 6);
        balancePrefix = c.getString("balance.prefix", "");
        balanceSuffix = c.getString("balance.suffix", "$");

        killsEnabled = c.getBoolean("kills.enabled", true);
        sameVictimCooldownSeconds = Math.max(0, c.getInt("kills.same-victim-cooldown-seconds", 0));

        playtimeEnabled = c.getBoolean("playtime.enabled", true);
        playtimeFormat = c.getString("playtime.format", "{days}д {hours}ч {minutes}м");
        playtimeFormatNoDays = c.getString("playtime.format-no-days", "{hours}ч {minutes}м");
        importVanillaOnJoin = c.getBoolean("playtime.import-vanilla-on-first-join", true);

        refreshTicks = clamp(c.getInt("display.refresh-ticks", 20), 1, 1200);
        snapToBlockCenter = c.getBoolean("display.snap-to-block-center", true);
        hologramCreateYOffset = c.getDouble("display.hologram.create-y-offset", 1.8D);
        hologramStyle = readStyle(c.getConfigurationSection("display.hologram"),
                new TextStyle(1.0F, false, true, "default", 250, 1.0F, true, "CENTER", true, 0.26D, "CENTER"),
                "display.hologram", warnings);

        ConfigurationSection formats = c.getConfigurationSection("display.hologram.formats");
        TextFormat defaultFormat = readFormat(formats == null ? null : formats.getConfigurationSection("default"),
                new TextFormat(List.of("<gold><bold><top></bold>"), List.of(),
                        "<place_color>#<place></place_color> <display> <dark_gray>» <aqua><value>",
                        "<place_color>#<place></place_color> <dark_gray>» <gray>пусто"));
        TextFormat singleFormat = readFormat(formats == null ? null : formats.getConfigurationSection("single"),
                new TextFormat(List.of("<gold><bold><top></bold>"), List.of(),
                        "<place_color>#<place></place_color> <display><newline><aqua><value>",
                        "<place_color>#<place></place_color><newline><gray>пусто"));
        for (TopType type : TopType.all()) {
            hologramFormats.put(type, readFormat(formats == null ? null : formats.getConfigurationSection(type.id()), defaultFormat));
            hologramSingleFormats.put(type, readFormat(formats == null ? null : formats.getConfigurationSection(type.id() + "-single"), singleFormat));
        }

        ConfigurationSection standSec = c.getConfigurationSection("display.stand");
        ConfigurationSection labelSec = standSec == null ? null : standSec.getConfigurationSection("label");
        String emptyHeadName = c.getString("display.stand.empty-head", "SKELETON_SKULL");
        Material emptyHead = Material.matchMaterial(emptyHeadName);
        if (emptyHead == null || !emptyHead.isItem()) {
            warnings.add("display.stand.empty-head: '" + emptyHeadName + "' не является предметом, используется SKELETON_SKULL");
            emptyHead = Material.SKELETON_SKULL;
        }
        stand = new StandStyle(
                c.getBoolean("display.stand.protect", true),
                emptyHead,
                c.getBoolean("display.stand.label.enabled", true),
                c.getDouble("display.stand.label.offset", 1.15D),
                readStyle(labelSec, new TextStyle(0.6F, false, true, "none", 200, 0.9F, true, "CENTER", false, 0.26D, "CENTER"),
                        "display.stand.label", warnings),
                listOr(labelSec, "lines", List.of("<place_color>#<place></place_color> <display>", "<aqua><value>")),
                listOr(labelSec, "empty-lines", List.of("<place_color>#<place></place_color> <gray>пусто")));

        headsFetchMojang = c.getBoolean("heads.fetch-from-mojang", true);
        headLookupIntervalTicks = clamp(c.getInt("heads.lookup-interval-ticks", 40), 1, 20 * 600);
        headRetryMinutes = clamp(c.getInt("heads.retry-minutes", 30), 1, 100_000);

        saveIntervalSeconds = clamp(c.getInt("storage.save-interval-seconds", 60), 5, 3600);
        importBatchPerTick = clamp(c.getInt("import.batch-per-tick", 5), 1, 200);
        importMaxMillisPerTick = clampD(c.getDouble("import.max-millis-per-tick", 2.0D), 0.1D, 50.0D);

        decorEnabled = c.getBoolean("kdesign.enabled", true);
        decorDisplayFormat = c.getString("kdesign.display-format", "<rank> <white><nickname></white> <title>");
        decorRefreshMinutes = clamp(c.getInt("kdesign.refresh-minutes", 10), 1, 1440);
        decorLookupsPerTick = clamp(c.getInt("kdesign.lookups-per-tick", 2), 1, 50);
        decorMaxMillisPerTick = clampD(c.getDouble("kdesign.max-millis-per-tick", 1.0D), 0.1D, 50.0D);
        boolean decorUsed = com.kaboomenko.ktops.decor.DecorText.usesAny(stand.labelLines());
        for (TopType type : TopType.all()) {
            for (TextFormat f : List.of(hologramFormats.get(type), hologramSingleFormats.get(type))) {
                decorUsed |= com.kaboomenko.ktops.decor.DecorText.uses(f.line())
                        || com.kaboomenko.ktops.decor.DecorText.usesAny(f.header())
                        || com.kaboomenko.ktops.decor.DecorText.usesAny(f.footer());
            }
        }
        decorInDisplays = decorUsed;

        placeholdersEnabled = c.getBoolean("placeholders.enabled", true);
        placeholdersEmptyName = c.getString("placeholders.empty-name", "---");
        placeholdersEmptyValue = c.getString("placeholders.empty-value", "---");
        placeholdersNotRanked = c.getString("placeholders.not-ranked", "-");
        placeholdersCacheSeconds = clamp(c.getInt("placeholders.cache-seconds", 2), 1, 3600);

        Set<String> names = new HashSet<>();
        for (String n : c.getStringList("excluded.names")) {
            names.add(n.toLowerCase(Locale.ROOT));
        }
        excludedNames = Set.copyOf(names);
        Set<UUID> uuids = new HashSet<>();
        for (String s : c.getStringList("excluded.uuids")) {
            try {
                uuids.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
                // некорректный UUID пропускаем
            }
        }
        excludedUuids = Set.copyOf(uuids);
        this.warnings = List.copyOf(warnings);
    }

    public static Settings load(FileConfiguration config) {
        return new Settings(config);
    }

    public TextFormat hologramFormat(TopType type, boolean single) {
        return single ? hologramSingleFormats.get(type) : hologramFormats.get(type);
    }

    /** Глубина топа, нужная командам (страницы). */
    public int commandDepth() {
        return pageSize * maxPages;
    }

    /** Настройки кэша рангов/титулов (LuckPerms, kDesign). */
    public com.kaboomenko.ktops.decor.DecorCache.Options decorOptions() {
        return new com.kaboomenko.ktops.decor.DecorCache.Options(decorRefreshMinutes * 60_000L, decorLookupsPerTick, 8,
                (long) (decorMaxMillisPerTick * 1_000_000L));
    }

    /** Настройки резолвера плейсхолдеров PlaceholderAPI. */
    public com.kaboomenko.ktops.top.TopPlaceholders.Options placeholderOptions() {
        return new com.kaboomenko.ktops.top.TopPlaceholders.Options(
                placeholdersEmptyName, placeholdersEmptyValue, placeholdersNotRanked, placeholdersCacheSeconds * 1000L);
    }

    private static TextStyle readStyle(ConfigurationSection s, TextStyle d, String path, List<String> warnings) {
        if (s == null) {
            return d;
        }
        String alignment = s.getString("alignment", d.alignment()).toUpperCase(Locale.ROOT);
        boolean splitSet = s.isSet("split-lines");
        boolean split = s.getBoolean("split-lines", d.splitLines());
        if (split && !"CENTER".equals(alignment)) {
            if (splitSet) {
                warnings.add(path + ": alignment " + alignment + " не действует при split-lines: true — "
                        + "каждая строка отдельная сущность и центрируется сама");
            } else {
                split = false; // старый конфиг с выравниванием по краю: оставляем один общий блок
            }
        }
        return new TextStyle(
                (float) s.getDouble("view-range", d.viewRange()),
                s.getBoolean("see-through", d.seeThrough()),
                s.getBoolean("shadow", d.shadow()),
                s.getString("background", d.background()),
                clamp(s.getInt("line-width", d.lineWidth()), 1, 10_000),
                (float) s.getDouble("scale", d.scale()),
                s.getBoolean("full-bright", d.fullBright()),
                alignment,
                split,
                clampD(s.getDouble("line-spacing", d.lineSpacing()), 0.05D, 5.0D),
                s.getString("billboard", d.billboard()).toUpperCase(Locale.ROOT));
    }

    private static TextFormat readFormat(ConfigurationSection s, TextFormat d) {
        if (s == null) {
            return d;
        }
        return new TextFormat(
                listOr(s, "header", d.header()),
                listOr(s, "footer", d.footer()),
                s.getString("line", d.line()),
                s.getString("empty-line", d.emptyLine()));
    }

    private static List<String> listOr(ConfigurationSection s, String key, List<String> d) {
        if (s == null || !s.isList(key)) {
            return d;
        }
        return List.copyOf(s.getStringList(key));
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static double clampD(double v, double min, double max) {
        if (Double.isNaN(v)) {
            return min;
        }
        return Math.max(min, Math.min(max, v));
    }
}
