package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.Tag;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;

import java.util.ArrayList;
import java.util.EnumSet;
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

    /**
     * Префикс/суффикс LuckPerms → компонент. Сначала строку разбирает MiniMessage (теги kDesign,
     * {@code <gradient>}, {@code <bold>}…), legacy-коды для него — обычный текст. Затем коды
     * {@code &}/{@code §} применяются к готовому тексту как в legacy: сквозное состояние
     * (цвет + декорации) по порядку символов поверх стилей MiniMessage. Цветовой код снимает
     * только декорации, поставленные legacy-кодами, {@code &r} — всё legacy-состояние; стили из
     * тегов MiniMessage (обёртки kDesign) не трогаются. Структуру тегов строкой не переписываем,
     * поэтому «висящих» {@code </bold>} в тексте быть не может.
     */
    public static Component parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        boolean section = raw.indexOf('§') >= 0;
        if (!section && raw.indexOf('&') < 0) {
            return MINI.deserialize(raw);
        }
        // MiniMessage отказывается разбирать строки с '§' (ParsingException) — на время разбора
        // подменяем его служебным символом, коды разберёт applyLegacy
        Component parsed = MINI.deserialize(section ? raw.replace('§', SECTION) : raw);
        return applyLegacy(parsed);
    }

    /** Заменитель '§' на время разбора MiniMessage (символ из области частного использования). */
    static final char SECTION = '\uE7A7';

    /** Компонент → строка с §-кодами (на сервере Paper — с hex-цветами). */
    public static String legacy(Component component) {
        return LEGACY.serialize(component);
    }

    private static final TextDecoration[] LEGACY_DECORATIONS = new TextDecoration[128];

    static {
        LEGACY_DECORATIONS['k'] = TextDecoration.OBFUSCATED;
        LEGACY_DECORATIONS['l'] = TextDecoration.BOLD;
        LEGACY_DECORATIONS['m'] = TextDecoration.STRIKETHROUGH;
        LEGACY_DECORATIONS['n'] = TextDecoration.UNDERLINED;
        LEGACY_DECORATIONS['o'] = TextDecoration.ITALIC;
    }

    /** Применить legacy-коды из текста компонента (коды могут быть разбиты по разным кускам, например градиентом). */
    static Component applyLegacy(Component input) {
        List<Run> runs = new ArrayList<>();
        flatten(input, Style.empty(), runs);
        // Посимвольная раскладка: символ + индекс куска (у непрозрачного — один символ-заполнитель)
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
        TextColor color = null;                                     // legacy-цвет или null
        EnumSet<TextDecoration> decorations = EnumSet.noneOf(TextDecoration.class);
        List<Component> parts = new ArrayList<>();
        StringBuilder segment = new StringBuilder();
        Style segmentStyle = null;
        int i = 0;
        while (i < n) {
            int r = owner.get(i);
            Run run = runs.get(r);
            if (run.opaque() != null) {
                flushStyled(parts, segment, segmentStyle);
                segmentStyle = null;
                parts.add(run.opaque().style(overlay(run.opaque().style(), color, decorations)));
                i++;
                continue;
            }
            char c = all.charAt(i);
            if ((c == '&' || c == SECTION) && i + 1 < n && !isOpaque(runs, owner, i + 1)) {
                char code = Character.toLowerCase(all.charAt(i + 1));
                TextColor newColor = null;
                int skip = 0;
                if (code == '#' && i + 8 <= n && hexAt(all, runs, owner, i + 2, 6, 1)) {
                    newColor = TextColor.fromHexString("#" + all.substring(i + 2, i + 8));
                    skip = 8;
                } else if (code == 'x' && i + 14 <= n && repeatedHexAt(all, runs, owner, i + 2)) {
                    StringBuilder hex = new StringBuilder("#");
                    for (int k = 0; k < 6; k++) {
                        hex.append(all.charAt(i + 3 + k * 2));
                    }
                    newColor = TextColor.fromHexString(hex.toString());
                    skip = 14;
                } else if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) {
                    newColor = NAMED[Character.digit(code, 16)];
                    skip = 2;
                }
                if (newColor != null) {
                    color = newColor;
                    decorations.clear();                            // как в legacy: цвет сбрасывает формат
                    i += skip;
                    continue;
                }
                if (code < 128 && LEGACY_DECORATIONS[code] != null) {
                    decorations.add(LEGACY_DECORATIONS[code]);
                    i += 2;
                    continue;
                }
                if (code == 'r') {
                    color = null;
                    decorations.clear();
                    i += 2;
                    continue;
                }
            }
            Style style = overlay(run.style(), color, decorations);
            if (!style.equals(segmentStyle)) {
                flushStyled(parts, segment, segmentStyle);
                segmentStyle = style;
            }
            segment.append(c == SECTION ? '§' : c);
            i++;
        }
        flushStyled(parts, segment, segmentStyle);
        if (parts.isEmpty()) {
            return Component.empty();
        }
        return parts.size() == 1 ? parts.get(0) : Component.text().append(parts).build();
    }

    private static final TextColor[] NAMED = {
            NamedTextColor.BLACK, NamedTextColor.DARK_BLUE, NamedTextColor.DARK_GREEN, NamedTextColor.DARK_AQUA,
            NamedTextColor.DARK_RED, NamedTextColor.DARK_PURPLE, NamedTextColor.GOLD, NamedTextColor.GRAY,
            NamedTextColor.DARK_GRAY, NamedTextColor.BLUE, NamedTextColor.GREEN, NamedTextColor.AQUA,
            NamedTextColor.RED, NamedTextColor.LIGHT_PURPLE, NamedTextColor.YELLOW, NamedTextColor.WHITE
    };

    /** Legacy-состояние поверх стиля куска: legacy-цвет главнее, legacy-декорации добавляются. */
    private static Style overlay(Style base, TextColor color, EnumSet<TextDecoration> decorations) {
        if (color == null && decorations.isEmpty()) {
            return base;
        }
        Style.Builder b = base.toBuilder();
        if (color != null) {
            b.color(color);
        }
        for (TextDecoration d : decorations) {
            b.decoration(d, TextDecoration.State.TRUE);
        }
        return b.build();
    }

    private static void flushStyled(List<Component> parts, StringBuilder segment, Style style) {
        if (segment.length() > 0) {
            parts.add(Component.text(segment.toString(), style == null ? Style.empty() : style));
            segment.setLength(0);
        }
    }

    private static boolean isOpaque(List<Run> runs, List<Integer> owner, int pos) {
        return runs.get(owner.get(pos)).opaque() != null;
    }

    /** count hex-цифр начиная с from, шаг step; ни одна позиция не может быть непрозрачной. */
    private static boolean hexAt(CharSequence s, List<Run> runs, List<Integer> owner, int from, int count, int step) {
        for (int k = 0; k < count; k++) {
            int pos = from + k * step;
            if (isOpaque(runs, owner, pos) || Character.digit(s.charAt(pos), 16) < 0) {
                return false;
            }
        }
        return true;
    }

    /** {@code &R&R&G&G&B&B} после {@code &x}: шесть пар «символ кода + hex-цифра». */
    private static boolean repeatedHexAt(CharSequence s, List<Run> runs, List<Integer> owner, int from) {
        for (int k = 0; k < 6; k++) {
            int pos = from + k * 2;
            char m = s.charAt(pos);
            if ((m != '&' && m != SECTION) || isOpaque(runs, owner, pos)) {
                return false;
            }
        }
        return hexAt(s, runs, owner, from + 1, 6, 2);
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
