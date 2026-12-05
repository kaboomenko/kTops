package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.ArrayList;
import java.util.List;

/**
 * Текст ранга/титула: разбор префиксов LuckPerms в любом формате (MiniMessage от kDesign,
 * {@code &}/{@code §}-коды, {@code &#RRGGBB}, {@code &x&R&R&G&G&B&B}) и сборка строки
 * «ранг ник титул». Все методы чистые и потокобезопасные.
 */
public final class DecorText {

    /** Теги шаблонов, которым нужны данные LuckPerms. */
    private static final String[] DECOR_TAGS = {"<rank", "<title", "<display"};
    private static final String CODES = "0123456789abcdefklmnor";
    private static final String[] COLOR_NAMES = {
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"
    };

    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private DecorText() {
    }

    /** Использует ли шаблон ранг/титул (тогда нужно грузить данные из LuckPerms). */
    public static boolean uses(String template) {
        if (template == null) {
            return false;
        }
        for (String tag : DECOR_TAGS) {
            if (template.contains(tag)) {
                return true;
            }
        }
        return false;
    }

    public static boolean usesAny(Iterable<String> templates) {
        for (String t : templates) {
            if (uses(t)) {
                return true;
            }
        }
        return false;
    }

    /** Префикс/суффикс LuckPerms → компонент. Legacy-коды переводятся в MiniMessage. */
    public static Component parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        return MINI.deserialize(legacyToMini(raw));
    }

    /** Компонент → строка с §-кодами (на сервере Paper — с hex-цветами). */
    public static String legacy(Component component) {
        return LEGACY.serialize(component);
    }

    /**
     * Перевод legacy-кодов в теги MiniMessage. Цветовой код, как и в legacy, сбрасывает
     * форматирование ({@code <reset>}). Строки без кодов (MiniMessage от kDesign) не меняются.
     */
    static String legacyToMini(String raw) {
        if (raw.indexOf('&') < 0 && raw.indexOf('§') < 0) {
            return raw;
        }
        StringBuilder out = new StringBuilder(raw.length() + 16);
        int n = raw.length();
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if ((c == '&' || c == '§') && i + 1 < n) {
                char code = Character.toLowerCase(raw.charAt(i + 1));
                // &#RRGGBB
                if (code == '#' && i + 8 <= n && isHex(raw, i + 2, 6)) {
                    out.append("<reset><#").append(raw, i + 2, i + 8).append('>');
                    i += 8;
                    continue;
                }
                // &x&R&R&G&G&B&B
                if (code == 'x' && i + 14 <= n && isRepeatedHex(raw, i + 2)) {
                    out.append("<reset><#");
                    for (int k = 0; k < 6; k++) {
                        out.append(raw.charAt(i + 3 + k * 2));
                    }
                    out.append('>');
                    i += 14;
                    continue;
                }
                int idx = CODES.indexOf(code);
                if (idx >= 0) {
                    out.append(tag(code));
                    i += 2;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    private static String tag(char code) {
        if (code >= '0' && code <= '9') {
            return "<reset><" + COLOR_NAMES[code - '0'] + ">";
        }
        if (code >= 'a' && code <= 'f') {
            return "<reset><" + COLOR_NAMES[code - 'a' + 10] + ">";
        }
        return switch (code) {
            case 'k' -> "<obfuscated>";
            case 'l' -> "<bold>";
            case 'm' -> "<strikethrough>";
            case 'n' -> "<underlined>";
            case 'o' -> "<italic>";
            default -> "<reset>";
        };
    }

    private static boolean isHex(String s, int from, int count) {
        for (int k = from; k < from + count; k++) {
            if (Character.digit(s.charAt(k), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** {@code &R&R&G&G&B&B} после {@code &x}: шесть пар «символ кода + hex-цифра». */
    private static boolean isRepeatedHex(String s, int from) {
        for (int k = 0; k < 6; k++) {
            int pos = from + k * 2;
            char m = s.charAt(pos);
            if ((m != '&' && m != '§') || Character.digit(s.charAt(pos + 1), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    // ---------- схлопывание пробелов ----------

    private record Run(String text, Style style, Component opaque) {
    }

    /**
     * Убрать пробелы по краям и повторяющиеся пробелы внутри, сохранив стили. Нужно, когда
     * у игрока нет ранга или титула (шаблон «{@code <rank> <nickname> <title>}» дал бы
     * лишние пробелы) или префикс LuckPerms сам заканчивается пробелом.
     */
    public static Component collapse(Component input) {
        List<Run> runs = new ArrayList<>();
        flatten(input, Style.empty(), runs);
        // Посимвольно: какой пробел оставить. Непрозрачные компоненты считаются «не пробелом».
        StringBuilder all = new StringBuilder();
        List<Integer> owner = new ArrayList<>();
        for (int r = 0; r < runs.size(); r++) {
            Run run = runs.get(r);
            if (run.opaque() != null) {
                all.append('\u0000');
                owner.add(r);
            } else {
                for (int k = 0; k < run.text().length(); k++) {
                    all.append(run.text().charAt(k));
                    owner.add(r);
                }
            }
        }
        int n = all.length();
        boolean[] keep = new boolean[n];
        boolean seenContent = false;
        boolean pendingSpace = false;
        int pendingAt = -1;
        for (int k = 0; k < n; k++) {
            char c = all.charAt(k);
            if (c != '\u0000' && Character.isWhitespace(c)) {
                if (seenContent && !pendingSpace) {
                    pendingSpace = true;
                    pendingAt = k;
                }
                continue;
            }
            if (pendingSpace) {
                keep[pendingAt] = true;
                pendingSpace = false;
            }
            keep[k] = true;
            seenContent = true;
        }
        List<Component> parts = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        int segmentRun = -1;
        for (int k = 0; k < n; k++) {
            if (!keep[k]) {
                continue;
            }
            int r = owner.get(k);
            Run run = runs.get(r);
            if (r != segmentRun) {
                flush(parts, runs, segmentRun, segment);
                segmentRun = r;
            }
            if (run.opaque() == null) {
                char c = all.charAt(k);
                segment.append(Character.isWhitespace(c) ? ' ' : c);
            }
        }
        flush(parts, runs, segmentRun, segment);
        if (parts.isEmpty()) {
            return Component.empty();
        }
        if (parts.size() == 1) {
            return parts.get(0);
        }
        return Component.text().append(parts).build();
    }

    private static void flush(List<Component> parts, List<Run> runs, int r, StringBuilder segment) {
        if (r < 0) {
            return;
        }
        Run run = runs.get(r);
        if (run.opaque() != null) {
            parts.add(run.opaque());
        } else if (segment.length() > 0) {
            parts.add(Component.text(segment.toString(), run.style()));
        }
        segment.setLength(0);
    }

    private static void flatten(Component component, Style parent, List<Run> out) {
        Style style = component.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) {
            if (!text.content().isEmpty()) {
                out.add(new Run(text.content(), style, null));
            }
            for (Component child : component.children()) {
                flatten(child, style, out);
            }
        } else {
            // translatable/keybind/score/selector — оставляем как есть, со всеми детьми
            out.add(new Run("", style, component.style(style)));
        }
    }

    // ---------- шаблоны ----------

    /**
     * Теги для шаблонов: {@code <rank>}, {@code <title>}, {@code <nickname>} (он же {@code <player>})
     * и {@code <display>} — всё вместе по шаблону {@code displayTemplate}.
     */
    public static TagResolver resolver(Decor decor, String nickname, String displayTemplate) {
        return TagResolver.resolver(
                Placeholder.component("rank", decor.rank()),
                Placeholder.component("title", decor.title()),
                Placeholder.unparsed("nickname", nickname),
                Placeholder.unparsed("player", nickname),
                // лениво: собирается, только если тег <display> есть в шаблоне
                TagResolver.resolver("display",
                        (args, ctx) -> Tag.selfClosingInserting(display(decor, nickname, displayTemplate))));
    }

    /** «Ранг ник титул» одной строкой по шаблону, без лишних пробелов. */
    public static Component display(Decor decor, String nickname, String displayTemplate) {
        Component c = MINI.deserialize(displayTemplate == null ? "<nickname>" : displayTemplate,
                Placeholder.component("rank", decor.rank()),
                Placeholder.component("title", decor.title()),
                Placeholder.unparsed("nickname", nickname),
                Placeholder.unparsed("player", nickname));
        return collapse(c);
    }
}
