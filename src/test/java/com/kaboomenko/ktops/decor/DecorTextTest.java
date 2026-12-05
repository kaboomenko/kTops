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

    @Test
    void mixedMiniMessageAndLegacyKeepsWrappers() {
        // kDesign: формат титула "&c{text}" + /kdesign title bold on → "<bold>&cHero</bold>"
        Decor d = Decor.of("<bold>&6VIP</bold>", "<bold>&cHero</bold>", 1L);
        assertEquals("VIP", plain(d.rank()));
        assertEquals("Hero", plain(d.title()));
        assertFalse(d.titleLegacy().contains("<"), d.titleLegacy());
        TextComponent hero = leaves(d.title()).get(0);
        assertEquals(NamedTextColor.RED, hero.color());
        assertEquals(TextDecoration.State.TRUE, hero.decoration(TextDecoration.BOLD));
        // magic edges + bold/italic + токен kLocalization
        Decor magic = Decor.of("", "<italic><bold>&c<obfuscated>!</obfuscated>{kdesign_title_hero_red}"
                + "&c<obfuscated>!</obfuscated></bold></italic>", 2L);
        assertEquals("!{kdesign_title_hero_red}!", plain(magic.title()));
        assertFalse(magic.titleLegacy().contains("</"), magic.titleLegacy());
        // в смешанной строке следующий цвет закрывает только legacy-декорации, обёртка остаётся
        assertEquals("<bold><gold>A<italic>B</italic><red>C</bold>",
                DecorText.legacyToMini("<bold>&6A&oB&cC</bold>"));
        assertEquals("<i>X<bold><underlined>Y</underlined></bold><red>Z</i>",
                DecorText.legacyToMini("<i>X&l&nY&cZ</i>"));
        Decor dec = Decor.of("<underlined>&lX&cY</underlined>", "", 3L);
        List<TextComponent> parts = leaves(dec.rank());
        assertEquals(TextDecoration.State.TRUE, parts.get(0).decoration(TextDecoration.BOLD));
        TextComponent y = parts.get(parts.size() - 1);
        assertEquals("Y", y.content());
        assertFalse(y.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE);
        assertEquals(TextDecoration.State.TRUE, y.decoration(TextDecoration.UNDERLINED));
        assertEquals(NamedTextColor.RED, y.color());
        assertFalse(dec.rankLegacy().contains("<"), dec.rankLegacy());
    }

    @Test
    void decorTagsAreCaseInsensitive() {
        assertTrue(DecorText.uses("<yellow>#<place> <Display>"));
        assertTrue(DecorText.uses("<RANK> <player>"));
        assertTrue(DecorText.uses("<Title>"));
    }

    @Test
    void newlinesSurviveAndCollapseLikeSpaces() {
        String column = "<rank><newline><white><nickname></white><newline><title>";
        Decor full = Decor.of("&cKing", "&eHero", 1L);
        assertEquals("King\nBob\nHero", plain(DecorText.display(full, "Bob", column)));
        // нет ранга — нет пустой первой строки
        assertEquals("Bob\nHero", plain(DecorText.display(Decor.of("", "&eHero", 2L), "Bob", column)));
        assertEquals("Bob", plain(DecorText.display(Decor.EMPTY, "Bob", column)));
        // пробелы вокруг перевода строки убираются
        assertEquals("A\nB", plain(DecorText.collapse(Component.text(" A  \n  B "))));
    }

    @Test
    void collapseHandlesChildrenOfNonTextComponents() {
        Component c = Component.text().append(Component.text("A "))
                .append(Component.translatable("x.y").append(Component.text("   B   ")))
                .append(Component.text("   ")).build();
        assertEquals("A x.y B", plain(DecorText.collapse(c)));
    }
}
