package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DecorTextEscapesTest {
    static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }
    static void collect(Component c, Style parent, List<TextComponent> out) {
        Style style = c.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (c instanceof TextComponent t && !t.content().isEmpty()) out.add(Component.text(t.content(), style));
        for (Component child : c.children()) collect(child, style, out);
    }
    static TextComponent leaf(Component c, String content) {
        List<TextComponent> l = new ArrayList<>(); collect(c, Style.empty(), l);
        return l.stream().filter(t -> t.content().equals(content)).findFirst().orElseThrow(() -> new AssertionError(l.toString()));
    }

    @Test
    void loneBackslashBeforeCode() {
        assertEquals("\\o/", plain(DecorText.parse("&e\\&6o&e/")));          // до исправления было "<reset>o/"
        assertEquals("/\\/\\/\\", plain(DecorText.parse("&c/\\&6/\\&e/\\")));  // до исправления было "/<reset>/<reset>/\"
        assertEquals("\\o/", plain(DecorText.parse("<bold>&e\\&6o&e/</bold>"))); // до исправления было "<gold>o/"
        // экранирование kDesign (escapeMiniMessage: '\' -> '\\', '<' -> '\<') не ломается
        assertEquals("o/\\", plain(DecorText.parse("<bold>&co/\\\\</bold>")));
        assertEquals("a\\<b", plain(DecorText.parse("&ca\\\\\\<b")));
    }

    @Test
    void userClosingTagNotStolenByGeneratedTag() {
        Component c = DecorText.parse("<bold>&c&lVIP&7+</bold> Name");
        TextComponent name = leaf(c, " Name");
        assertNotEquals(TextDecoration.State.TRUE, name.decoration(TextDecoration.BOLD)); // до исправления было bold
        assertNotEquals(NamedTextColor.RED, name.color());                                 // до исправления было red
        // &c и &6 внутри <red>…</red> должны вести себя одинаково после </red>
        assertEquals(leaf(DecorText.parse("<red>A&6B</red>C"), "C").color(),
                leaf(DecorText.parse("<red>A&cB</red>C"), "C").color());                  // до исправления было null vs red
    }

    @Test
    void apostropheInUnquotedTagArgument() {
        // без '&' MiniMessage разбирает тег; с '&' realTags его не узнаёт и он виден текстом
        assertEquals("X", plain(DecorText.parse("<click:suggest_command:/msg Bob it's me>X</click>")));
        assertEquals("X", plain(DecorText.parse("&c<click:suggest_command:/msg Bob it's me>X</click>")));
    }
}
