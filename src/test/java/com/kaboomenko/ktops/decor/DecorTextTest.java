package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DecorTextTest {

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    /** Все текстовые куски с итоговым стилем (с учётом наследования). */
    private static List<TextComponent> leaves(Component c) {
        List<TextComponent> out = new ArrayList<>();
        collect(c, out);
        return out;
    }

    private static void collect(Component c, List<TextComponent> out) {
        if (c instanceof TextComponent t && !t.content().isEmpty()) {
            out.add(t);
        }
        for (Component child : c.children()) {
            collect(child, out);
        }
    }

    @Test
    void legacyCodesBecomeMiniMessage() {
        assertEquals("<reset><red>[Admin] ", DecorText.legacyToMini("&c[Admin] "));
        assertEquals("<reset><#FF0000>phoenix", DecorText.legacyToMini("&#FF0000phoenix"));
        assertEquals("<reset><#aabbcc>X", DecorText.legacyToMini("§x§a§a§b§b§c§cX"));
        assertEquals("<bold><reset><gold>A", DecorText.legacyToMini("&l&6A"));
        assertEquals("R<reset><light_purple>", DecorText.legacyToMini("R&d"));
        // строки kDesign (MiniMessage) не трогаются
        assertEquals("<gradient:#FF0000:#FF7070>Титул</gradient>",
                DecorText.legacyToMini("<gradient:#FF0000:#FF7070>Титул</gradient>"));
        // не код — остаётся как есть
        assertEquals("A&zB & C", DecorText.legacyToMini("A&zB & C"));
    }

    @Test
    void decorKeepsHexColorsAndTrimsSpaces() {
        Decor d = Decor.of("&#FF0000phoenix ", "<gradient:#FF0000:#00FF00>Hero</gradient>", 1L);
        assertEquals("phoenix", plain(d.rank()));
        assertEquals(TextColor.color(0xFF0000), leaves(d.rank()).get(0).color());
        assertEquals("Hero", plain(d.title()));
        // градиент: у символов разные цвета
        List<TextComponent> title = leaves(d.title());
        assertTrue(title.size() >= 2);
        assertFalse(title.get(0).color().equals(title.get(title.size() - 1).color()));
        assertTrue(d.loaded());
        assertFalse(Decor.EMPTY.loaded());
    }

    @Test
    void displayCollapsesMissingParts() {
        String template = "<rank> <white><nickname></white> <title>";
        Decor full = Decor.of("&c[Admin] ", "<#00FF00>Герой", 5L);
        assertEquals("[Admin] Alpha Герой", plain(DecorText.display(full, "Alpha", template)));
        Decor noRank = Decor.of("", "<#00FF00>Герой", 6L);
        assertEquals("Alpha Герой", plain(DecorText.display(noRank, "Alpha", template)));
        assertEquals("Alpha", plain(DecorText.display(Decor.EMPTY, "Alpha", template)));
        // стиль ника не наследует цвет ранга
        List<TextComponent> parts = leaves(DecorText.display(full, "Alpha", template));
        TextComponent nick = parts.stream().filter(t -> t.content().contains("Alpha")).findFirst().orElseThrow();
        assertEquals(NamedTextColor.WHITE, nick.color());
    }

    @Test
    void collapseKeepsStylesAndInnerSingleSpaces() {
        Component c = MiniMessage.miniMessage().deserialize("  <bold>A</bold>   <red> B  C </red>  ");
        Component collapsed = DecorText.collapse(c);
        assertEquals("A B C", plain(collapsed));
        List<TextComponent> parts = leaves(collapsed);
        assertEquals(TextDecoration.State.TRUE, parts.get(0).decoration(TextDecoration.BOLD));
        TextComponent last = parts.get(parts.size() - 1);
        assertEquals(NamedTextColor.RED, last.color());
        assertEquals("", plain(DecorText.collapse(Component.text("   "))));
    }

    @Test
    void kLocalizationTokenPassesThroughIntact() {
        Decor d = Decor.of("", "<bold>{kdesign_title_hero_red}</bold>", 2L);
        assertEquals("{kdesign_title_hero_red}", plain(d.title()));
        assertTrue(d.titleLegacy().contains("{kdesign_title_hero_red}"));
        assertTrue(plain(DecorText.display(d, "Nick", "<nickname> <title>")).endsWith("{kdesign_title_hero_red}"));
    }

    @Test
    void detectsDecorTags() {
        assertTrue(DecorText.uses("<yellow>#<place> <display>"));
        assertTrue(DecorText.uses("<rank> <player>"));
        assertTrue(DecorText.uses("<title>"));
        assertFalse(DecorText.uses("<yellow>#<place> <white><player> <top>"));
        assertFalse(DecorText.uses(null));
    }

    @Test
    void resolverProvidesAllTags() {
        Decor d = Decor.of("&7[VIP]", "&eЛегенда", 3L);
        Component c = MiniMessage.miniMessage().deserialize("<rank>|<nickname>|<player>|<title>|<display>",
                DecorText.resolver(d, "Bob", "<rank> <nickname> <title>"));
        assertEquals("[VIP]|Bob|Bob|Легенда|[VIP] Bob Легенда", plain(c));
        // ник экранируется: теги в нике не исполняются
        Component esc = MiniMessage.miniMessage().deserialize("<nickname>",
                DecorText.resolver(Decor.EMPTY, "<red>x", "<nickname>"));
        assertEquals("<red>x", plain(esc));
    }
}
