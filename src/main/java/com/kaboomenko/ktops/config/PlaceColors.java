package com.kaboomenko.ktops.config;

import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.ConfigurationSection;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Цвет номера места ({@code top.place-colors}): тег {@code <place_color>} в шаблонах.
 * Ключ — место ("1") или диапазон ("3-10"), {@code default} — для остальных мест.
 */
public final class PlaceColors {

    /** Не больше этого места можно задать отдельно (глубина топа ограничена тем же). */
    static final int MAX_PLACE = 10_000;

    public static final PlaceColors DEFAULTS = new PlaceColors(
            new TextColor[]{null, TextColor.color(0x00FB0A), TextColor.color(0xFFC400),
                    TextColor.color(0xFF0034), TextColor.color(0xFF0034), TextColor.color(0xFF0034),
                    TextColor.color(0xFF0034), TextColor.color(0xFF0034), TextColor.color(0xFF0034),
                    TextColor.color(0xFF0034), TextColor.color(0xFF0034)},
            NamedTextColor.YELLOW);

    private final TextColor[] byPlace;
    private final TextColor fallback;

    private PlaceColors(TextColor[] byPlace, TextColor fallback) {
        this.byPlace = byPlace;
        this.fallback = fallback;
    }

    /** Цвет для места (1 = первое). */
    public TextColor color(int place) {
        if (place >= 1 && place < byPlace.length && byPlace[place] != null) {
            return byPlace[place];
        }
        return fallback;
    }

    /** {@code <place>} и {@code <place_color>} для шаблона. */
    public TagResolver tags(int place) {
        return TagResolver.resolver(
                Placeholder.unparsed("place", Integer.toString(place)),
                Placeholder.styling("place_color", color(place)));
    }

    /**
     * Разобрать секцию; нет секции или она пустая — значения по умолчанию. Пустой она бывает и у
     * обновившихся: getConfigurationSection создаёт её из config.yml внутри jar без ключей.
     */
    public static PlaceColors parse(ConfigurationSection section, List<String> warnings) {
        if (section == null || section.getKeys(false).isEmpty()) {
            return DEFAULTS;
        }
        TextColor fallback = NamedTextColor.YELLOW;
        TextColor[] byPlace = new TextColor[0];
        for (String key : section.getKeys(false)) {
            String raw = section.getString(key);
            TextColor color = parseColor(raw);
            if (color == null) {
                warnings.add("top.place-colors." + key + ": '" + raw + "' — не цвет (нужен #RRGGBB или имя, например gold)");
                continue;
            }
            String k = key.trim().toLowerCase(Locale.ROOT);
            if (k.equals("default") || k.equals("other") || k.equals("*")) {
                fallback = color;
                continue;
            }
            int from;
            int to;
            try {
                int dash = k.indexOf('-');
                if (dash > 0) {
                    from = Integer.parseInt(k.substring(0, dash).trim());
                    to = Integer.parseInt(k.substring(dash + 1).trim());
                } else {
                    from = Integer.parseInt(k);
                    to = from;
                }
            } catch (NumberFormatException e) {
                warnings.add("top.place-colors." + key + ": ключ должен быть местом (1), диапазоном (3-10) или default");
                continue;
            }
            if (from < 1 || to < from) {
                warnings.add("top.place-colors." + key + ": неверный диапазон мест");
                continue;
            }
            to = Math.min(to, MAX_PLACE);
            if (from > MAX_PLACE) {
                continue;
            }
            if (byPlace.length <= to) {
                byPlace = Arrays.copyOf(byPlace, to + 1);
            }
            for (int p = from; p <= to; p++) {
                byPlace[p] = color;
            }
        }
        return new PlaceColors(byPlace, fallback);
    }

    static TextColor parseColor(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        if (v.startsWith("<") && v.endsWith(">")) {
            v = v.substring(1, v.length() - 1).trim(); // допускаем "<#FF0034>" и "<gold>"
        }
        if (v.startsWith("#")) {
            return TextColor.fromHexString(v.length() == 7 ? v : "#invalid");
        }
        return NamedTextColor.NAMES.value(v.toLowerCase(Locale.ROOT));
    }
}
