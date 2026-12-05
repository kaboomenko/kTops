package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DecorTextClosingTagsTest {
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
    void unmatchedClosingTagStillClosesLegacyCode() {
        // работало до фикса — не должно стать «висящим» </bold>
        Component a = DecorText.parse("&c&lVIP</bold> Name");
        assertEquals("VIP Name", plain(a));
        assertNotEquals(TextDecoration.State.TRUE, leaf(a, " Name").decoration(TextDecoration.BOLD));
        assertEquals(NamedTextColor.RED, leaf(a, " Name").color());
        Component b = DecorText.parse("&cA</red>B");
        assertEquals("AB", plain(b));
        assertNull(leaf(b, "B").color());
        assertEquals("AB", plain(DecorText.parse("&lA</bold>B")));
        Component h = DecorText.parse("&#FF0000A</#ff0000>B");
        assertEquals("AB", plain(h));
        assertNull(leaf(h, "B").color());
        // пользовательский тег при этом закрывает свою обёртку
        Component c = DecorText.parse("<bold>&c&lVIP&7+</bold> Name");
        assertNotEquals(TextDecoration.State.TRUE, leaf(c, " Name").decoration(TextDecoration.BOLD));
        assertNull(leaf(c, " Name").color());
        assertNull(leaf(DecorText.parse("<red>A&cB</red>C"), "C").color());
        assertNull(leaf(DecorText.parse("<red>A&6B</red>C"), "C").color());
        assertNotEquals(TextDecoration.State.TRUE, leaf(DecorText.parse("<italic>&oA&7B</italic>C"), "C").decoration(TextDecoration.ITALIC));
        // регистр закрывающего тега
        assertNull(leaf(DecorText.parse("<RED>A&cB</red>C"), "C").color());
        // литеральные приватные теги во входе — текст
        assertEquals("<kl_c:red>X", plain(DecorText.parse("&a<kl_c:red>X")));
        assertEquals("<kl_c:red>X", plain(DecorText.parse("<kl_c:red>X")));
        // Decor/PAPI без тегов
        Decor d = Decor.of("&c&lVIP</bold> Name", "<bold>&c&lVIP&7+</bold> Name", 1L);
        assertFalse(d.rankLegacy().contains("<"), d.rankLegacy());
        assertFalse(d.titleLegacy().contains("<"), d.titleLegacy());
    }

    @Test
    void quotesLikeMiniMessage() {
        assertEquals("X", plain(DecorText.parse("&c<hover:show_text:it's>X</hover>")));
        // MiniMessage сам здесь тег не узнаёт — и мы тоже
        assertEquals("<hover:show_text:it's>X</hover> 'Y'", plain(DecorText.parse("<hover:show_text:it's>X</hover> 'Y'")));
        assertEquals("<hover:show_text:it's>X</hover> 'Y'", plain(DecorText.parse("&c<hover:show_text:it's>X</hover> 'Y'")));
        assertEquals("X", plain(DecorText.parse("&c<hover:show_text:'a>b' it's>X</hover>")));
        assertEquals("X", plain(DecorText.parse("&c<hover:show_text:\"it's\">X</hover>")));
    }

    @Test
    void backslashes() {
        assertEquals("[<reset>/]".replace("<reset>", "\\"), plain(DecorText.parse("&8[&c\\&4/&8]")));
        assertEquals("\\X", plain(DecorText.parse("\\&cX")));
        assertEquals(NamedTextColor.RED, leaf(DecorText.parse("\\&cX"), "X").color());
        assertEquals("\\X", plain(DecorText.parse("&c\\\\<bold>X")));
        assertEquals("\\<bold>X", plain(DecorText.parse("&c\\\\\\<bold>X")));
        assertEquals("¯\\_(ツ)_/¯", plain(DecorText.parse("&c¯\\_(ツ)_/¯")));
        assertEquals("a\\b", plain(DecorText.parse("&ca\\b")));
        assertEquals("a\\", plain(DecorText.parse("&ca\\")));
    }
}
