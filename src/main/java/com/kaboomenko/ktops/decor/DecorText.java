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
import java.util.Locale;

/**
 * Текст ранга/титула: разбор префиксов LuckPerms в любом формате (MiniMessage от kDesign,
 * {@code &}/{@code §}-коды, {@code &#RRGGBB}, {@code &x&R&R&G&G&B&B} и их смесь) и сборка строки
 * «ранг ник титул». Все методы чистые и потокобезопасные.
 */
public final class DecorText {

    /** Теги шаблонов, которым нужны данные LuckPerms. */
    private static final String[] DECOR_TAGS = {"<rank", "<title", "<display"};
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();

    private DecorText() {
    }

    /** Использует ли шаблон ранг/титул (тогда нужно грузить данные из LuckPerms). */
    public static boolean uses(String template) {
        if (template == null) {
            return false;
        }
        String t = template.toLowerCase(Locale.ROOT); // теги MiniMessage регистронезависимы
        for (String tag : DECOR_TAGS) {
            if (t.contains(tag)) {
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

    /** Префикс/суффикс LuckPerms → компонент. Legacy-коды переводятся в теги MiniMessage. */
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

    private static final String[] COLOR_NAMES = {
            "black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray",
            "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white"
    };

    /**
     * Перевод {@code &}/{@code §}-кодов в теги MiniMessage. Коды переводятся только в тексте —
     * настоящие теги MiniMessage (их узнаёт сам MiniMessage) копируются как есть, а '<', не
     * начинающий тег («{@code <3}», «{@code <VIP>}»), экранируется. Поэтому тег, открытый после
     * кода, главнее кода, а символы кодов не попадают в длину градиента.
     * <ul>
     *   <li>Строка без тегов (чистый legacy): цвет и {@code &r} сбрасывают всё через {@code <reset>},
     *       как в legacy.</li>
     *   <li>Смешанная строка (обёртки kDesign вокруг {@code &c}): цвет и {@code &r} гасят только
     *       декорации, поставленные legacy-кодами, отрицанием {@code <!bold>}. Закрывающих тегов
     *       мы не пишем никогда, поэтому «висящих» {@code </bold>} в тексте быть не может, а
     *       обёртки kDesign продолжают действовать.</li>
     * </ul>
     */
    static String legacyToMini(String raw) {
        if (raw.indexOf('&') < 0 && raw.indexOf('§') < 0) {
            return raw;
        }
        List<int[]> tags = realTags(raw);
        boolean mixed = !tags.isEmpty();
        StringBuilder out = new StringBuilder(raw.length() + 16);
        StringBuilder active = new StringBuilder(); // legacy-декорации (k l m n o), которые надо гасить
        int n = raw.length();
        int t = 0;
        int i = 0;
        while (i < n) {
            int nextTag = t < tags.size() ? tags.get(t)[0] : n;
            if (i == nextTag) {
                int end = tags.get(t)[1];
                out.append(sectionToAmpersand(raw.substring(i, end)));
                i = end;
                t++;
                continue;
            }
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < nextTag && raw.charAt(i + 1) == '<') {
                out.append("\\<"); // уже экранированный '<'
                i += 2;
                continue;
            }
            if (c == '<') {
                out.append("\\<"); // не тег — текст
                i++;
                continue;
            }
            if ((c == '&' || c == '§') && i + 1 < nextTag) {
                char code = Character.toLowerCase(raw.charAt(i + 1));
                String color = null;
                int skip = 0;
                if (code == '#' && i + 8 <= nextTag && isHex(raw, i + 2, 6, 1)) {
                    color = "#" + raw.substring(i + 2, i + 8);         // &#RRGGBB
                    skip = 8;
                } else if (code == 'x' && i + 14 <= nextTag && isRepeatedHex(raw, i + 2)) {
                    StringBuilder hex = new StringBuilder("#");        // &x&R&R&G&G&B&B
                    for (int k = 0; k < 6; k++) {
                        hex.append(raw.charAt(i + 3 + k * 2));
                    }
                    color = hex.toString();
                    skip = 14;
                } else if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) {
                    color = COLOR_NAMES[Character.digit(code, 16)];
                    skip = 2;
                }
                if (color != null) {
                    reset(out, active, mixed);
                    out.append('<').append(color).append('>');
                    i += skip;
                    continue;
                }
                String decoration = decoration(code);
                if (decoration != null) {
                    out.append('<').append(decoration).append('>');
                    if (active.indexOf(String.valueOf(code)) < 0) {
                        active.append(code);
                    }
                    i += 2;
                    continue;
                }
                if (code == 'r') {
                    reset(out, active, mixed);
                    i += 2;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** Сброс legacy-форматирования: в чистом legacy — {@code <reset>}, в смешанной строке — отрицания. */
    private static void reset(StringBuilder out, StringBuilder active, boolean mixed) {
        if (!mixed) {
            out.append("<reset>");
        } else {
            for (int k = 0; k < active.length(); k++) {
                out.append("<!").append(decoration(active.charAt(k))).append('>');
            }
        }
        active.setLength(0);
    }

    private static String decoration(char code) {
        return switch (code) {
            case 'k' -> "obfuscated";
            case 'l' -> "bold";
            case 'm' -> "strikethrough";
            case 'n' -> "underlined";
            case 'o' -> "italic";
            default -> null;
        };
    }

    /**
     * Позиции настоящих тегов MiniMessage: {@code <...>} с учётом кавычек в аргументах, который
     * MiniMessage действительно разбирает как тег (неизвестные «{@code <VIP>}» — текст).
     */
    private static List<int[]> realTags(String raw) {
        List<int[]> out = new ArrayList<>();
        int n = raw.length();
        int i = 0;
        while (i < n) {
            char c = raw.charAt(i);
            if (c == '\\' && i + 1 < n && raw.charAt(i + 1) == '<') {
                i += 2;
                continue;
            }
            if (c != '<') {
                i++;
                continue;
            }
            int end = -1;
            char quote = 0;
            for (int k = i + 1; k < n; k++) {
                char ch = raw.charAt(k);
                if (quote != 0) {
                    if (ch == '\\') {
                        k++;
                    } else if (ch == quote) {
                        quote = 0;
                    }
                } else if (ch == '\'' || ch == '"') {
                    quote = ch;
                } else if (ch == '>') {
                    end = k + 1;
                    break;
                } else if (ch == '<') {
                    break;
                }
            }
            if (end > 0 && isTag(raw.substring(i, end))) {
                out.add(new int[]{i, end});
                i = end;
            } else {
                i++;
            }
        }
        return out;
    }

    private static boolean isTag(String candidate) {
        try {
            return MINI.stripTags(sectionToAmpersand(candidate)).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** '§'-код внутри тега (аргументы hover/click) MiniMessage не принимает — пишем как '&'. */
    private static String sectionToAmpersand(String s) {
        if (s.indexOf('§') < 0) {
            return s;
        }
        StringBuilder b = new StringBuilder(s);
        for (int k = 0; k + 1 < b.length(); k++) {
            if (b.charAt(k) == '§' && "0123456789abcdefklmnorx#".indexOf(Character.toLowerCase(b.charAt(k + 1))) >= 0) {
                b.setCharAt(k, '&');
            }
        }
        return b.toString();
    }

    private static boolean isHex(String s, int from, int count, int step) {
        for (int k = 0; k < count; k++) {
            if (Character.digit(s.charAt(from + k * step), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** {@code &R&R&G&G&B&B} после {@code &x}: шесть пар «символ кода + hex-цифра». */
    private static boolean isRepeatedHex(String s, int from) {
        for (int k = 0; k < 6; k++) {
            char m = s.charAt(from + k * 2);
            if (m != '&' && m != '§') {
                return false;
            }
        }
        return isHex(s, from + 1, 6, 2);
    }

    // ---------- схлопывание пробелов ----------

    private record Run(String text, Style style, Component opaque) {
    }

    /**
     * Убрать пробелы по краям и повторяющиеся пробелы внутри, сохранив стили. Нужно, когда
     * у игрока нет ранга или титула (шаблон «{@code <rank> <nickname> <title>}» дал бы
     * лишние пробелы) или префикс LuckPerms сам заканчивается пробелом. Перевод строки
     * ({@code <newline>}) сохраняется: серия пробелов с переводом строки сжимается в один
     * перевод строки, а по краям обрезается — так «ранг / ник / титул» в столбик тоже
     * не оставляет пустых строк, если части нет.
     */
    public static Component collapse(Component input) {
        List<Run> runs = new ArrayList<>();
        flatten(input, Style.empty(), runs);
        StringBuilder all = new StringBuilder();
        List<Integer> owner = new ArrayList<>();
        for (int r = 0; r < runs.size(); r++) {
            Run run = runs.get(r);
            if (run.opaque() != null) {
                all.append(OPAQUE);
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
        int pendingAt = -1;          // какой пробельный символ серии оставить
        boolean pendingNewline = false;
        for (int k = 0; k < n; k++) {
            char c = all.charAt(k);
            boolean opaque = runs.get(owner.get(k)).opaque() != null;
            if (!opaque && Character.isWhitespace(c)) {
                if (!seenContent) {
                    continue;
                }
                if (c == '\n' && !pendingNewline) {
                    pendingAt = k;
                    pendingNewline = true;
                } else if (pendingAt < 0) {
                    pendingAt = k;
                }
                continue;
            }
            if (pendingAt >= 0) {
                keep[pendingAt] = true;
                pendingAt = -1;
                pendingNewline = false;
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
            if (r != segmentRun) {
                flush(parts, runs, segmentRun, segment);
                segmentRun = r;
            }
            Run run = runs.get(r);
            if (run.opaque() == null) {
                char c = all.charAt(k);
                segment.append(c == '\n' ? '\n' : Character.isWhitespace(c) ? ' ' : c);
            } else {
                flush(parts, runs, r, segment);
                segmentRun = -1;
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

    /** Заполнитель непрозрачного компонента (translatable/keybind/...) в посимвольной раскладке. */
    private static final char OPAQUE = 'x';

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
        } else {
            // translatable/keybind/score/selector — сам компонент как есть (без детей:
            // они обрабатываются ниже, как у текста, чтобы пробелы схлопывались и после него)
            out.add(new Run("", style, component.children(List.of()).style(style)));
        }
        for (Component child : component.children()) {
            flatten(child, style, out);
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
