package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.Style;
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

    /** Все текстовые куски с итоговым стилем (с учётом наследования от родителей). */
    private static List<TextComponent> leaves(Component c) {
        List<TextComponent> out = new ArrayList<>();
        collect(c, Style.empty(), out);
        return out;
    }

    private static void collect(Component c, Style parent, List<TextComponent> out) {
        Style style = c.style().merge(parent, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (c instanceof TextComponent t && !t.content().isEmpty()) {
            out.add(Component.text(t.content(), style));
        }
        for (Component child : c.children()) {
            collect(child, style, out);
        }
    }

    /** Цвет и жирность каждого видимого куска (с унаследованным стилем). */
    private static String styled(Component c) {
        StringBuilder sb = new StringBuilder();
        for (TextComponent t : leaves(c)) {
            String color = t.color() == null ? "-" : t.color().asHexString();
            boolean bold = t.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE;
            sb.append('[').append(t.content()).append('|').append(color).append(bold ? "|b" : "").append(']');
        }
        return sb.toString();
    }

    @Test
    void legacyCodesAreApplied() {
        assertEquals("[[Admin] |#ff5555]", styled(DecorText.parse("&c[Admin] ")));
        assertEquals("[phoenix|#ff0000]", styled(DecorText.parse("&#FF0000phoenix")));
        assertEquals("[X|#aabbcc]", styled(DecorText.parse("§x§a§a§b§b§c§cX")));
        // '§' MiniMessage сам не разбирает (исключение) — проверяем, что строка с ним не падает
        assertEquals("[Admin|#ff5555]", styled(DecorText.parse("§cAdmin")));
        assertEquals("[Mod|#55ff55|b]", styled(DecorText.parse("<bold>§aMod</bold>")));
        assertEquals("a§zb", plain(DecorText.parse("a§zb")));
        // цвет после &l сбрасывает жирность, как в legacy
        assertEquals("[A|#ffaa00|b][B|#ff5555]", styled(DecorText.parse("&6&lA&cB")));
        assertEquals("[R|-][D|#ff55ff]", styled(DecorText.parse("R&dD")));
        // не код — остаётся как есть
        assertEquals("A&zB & C", plain(DecorText.parse("A&zB & C")));
        // код в конце строки и неполный hex — текст
        assertEquals("A&", plain(DecorText.parse("A&")));
        assertEquals("&#12G456X", plain(DecorText.parse("&#12G456X")));
        // строки kDesign (MiniMessage) не трогаются
        assertEquals("Титул", plain(DecorText.parse("<gradient:#FF0000:#FF7070>Титул</gradient>")));
    }

    @Test
    void mixedStringsNeverLeakClosingTags() {
        // строки из повторного ревью: legacy-декорация внутри тега MiniMessage + цвет/&r после
        String[] inputs = {
                "<red>&lADMIN</red>&r ",
                "<gradient:#ff0000:#0000ff>&lHero</gradient>&cTail",
                "&l<italic>A&cB</italic>",
                "&l<gradient:#f00:#00f>Hero&7!</gradient>",
                "<red>&l<italic>X</red>&cY",
                "&6<VIP>&l X&r Y",
                "<red>&lA</red>&lB&cC",
                "&lA&lB&cC <3",
                "&8<&cAdmin&8>&r Pro",
        };
        for (String in : inputs) {
            Decor d = Decor.of(in, "", 1L);
            assertFalse(plain(d.rank()).contains("</"), in + " -> " + plain(d.rank()));
            assertFalse(d.rankLegacy().contains("</"), in + " -> " + d.rankLegacy());
        }
        assertEquals("[ADMIN|#ff5555|b]", styled(DecorText.parse("<red>&lADMIN</red>&r ")).replace("[ |-]", ""));
        // C жирный не «протекает»: &c снимает обе &l
        assertEquals("[AB|-|b][C <3|#ff5555]", styled(DecorText.parse("&lA&lB&cC <3")));
        // &r в чистом legacy с '<' в тексте сбрасывает цвет
        String pro = styled(DecorText.parse("&8<&cAdmin&8>&r Pro"));
        assertTrue(pro.endsWith("[ Pro|-]"), pro);
        // B после </red> — снова жирный (вторая &l), C — красный без жирности
        assertEquals("[A|#ff5555|b][B|-|b][C|#ff5555]", styled(DecorText.parse("<red>&lA</red>&lB&cC")));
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
        // в смешанной строке цвет снимает только legacy-декорации, обёртка kDesign остаётся
        assertEquals("[A|#ffaa00|b][B|#ffaa00|b][C|#ff5555|b]",
                styled(DecorText.parse("<bold>&6A&oB&cC</bold>")));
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

    private static TextComponent leaf(Component c, String content) {
        return leaves(c).stream().filter(t -> t.content().equals(content)).findFirst().orElseThrow();
    }

    @Test
    void tagOpenedAfterCodeWins() {
        // kDesign: ранг "&8[&#FF0000Admin&8]" приходит в LuckPerms как "&8[<#FF0000>Admin&8]"
        Component admin = DecorText.parse("&8[<#FF0000>Admin&8]");
        assertEquals(TextColor.color(0xFF0000), leaf(admin, "Admin").color());
        assertEquals(NamedTextColor.DARK_GRAY, leaf(admin, "[").color());
        assertEquals(NamedTextColor.DARK_GRAY, leaf(admin, "]").color());
        // градиент после legacy-цвета сохраняется
        Component grad = DecorText.parse("&7[<gradient:#FF0000:#FF7070>Admin</gradient>&7]");
        assertEquals(TextColor.color(0xFF0000), leaves(grad).stream()
                .filter(t -> t.content().equals("A")).findFirst().orElseThrow().color());
        assertEquals(TextColor.color(0x00FF00), leaf(DecorText.parse("&c<#00FF00>Green"), "Green").color());
        assertFalse(leaf(DecorText.parse("&l<!bold>X"), "X").decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE);
        // код внутри тега по-прежнему перекрашивает текст после себя
        assertEquals(NamedTextColor.RED, leaf(DecorText.parse("<gold>&cX"), "X").color());
    }

    @Test
    void codesDoNotShiftGradients() {
        Component c = DecorText.parse("<gradient:#FF0000:#FF7070>&lЛегенда</gradient>");
        TextComponent first = leaves(c).get(0);
        assertEquals("Л", first.content());
        assertEquals(TextColor.color(0xFF0000), first.color());
        assertEquals(TextDecoration.State.TRUE, first.decoration(TextDecoration.BOLD));
        assertEquals("Легенда", plain(c));
    }

    @Test
    void tagArgumentsAndPrivateUseGlyphsSurvive() {
        // '§' в аргументах тегов не роняет разбор и не превращается в служебные символы
        Component click = DecorText.parse("<click:run_command:'/msg §cBob'>X</click>");
        assertEquals("X", plain(click));
        String value = leaves(click).get(0).clickEvent().value();
        assertEquals("/msg &cBob", value);
        assertEquals("X", plain(DecorText.parse("<hover:show_text:'§aHi'>X</hover>")));
        // иконка ресурспака из области частного использования рядом с кодом
        Component glyph = DecorText.parse("\uE7A7a &cAdmin");
        assertEquals("\uE7A7a Admin", plain(glyph));
        assertEquals(NamedTextColor.RED, leaf(glyph, "Admin").color());
        assertEquals("\uE7A7a", plain(DecorText.parse("\uE7A7a§c")));
    }

    @Test
    void splitLinesKeepsStylesPerLine() {
        Component c = MiniMessage.miniMessage().deserialize(
                "<gold><bold>Топ</bold></gold><newline><red>#1 <white>Alpha<newline><gray>пусто");
        List<Component> lines = DecorText.splitLines(c);
        assertEquals(3, lines.size());
        assertEquals("Топ", plain(lines.get(0)));
        assertEquals("#1 Alpha", plain(lines.get(1)));
        assertEquals("пусто", plain(lines.get(2)));
        assertEquals(TextDecoration.State.TRUE, leaves(lines.get(0)).get(0).decoration(TextDecoration.BOLD));
        assertEquals(NamedTextColor.WHITE, leaf(lines.get(1), "Alpha").color());
        assertEquals(1, DecorText.splitLines(Component.text("одна строка")).size());
        assertEquals(List.of("", ""), DecorText.splitLines(Component.newline()).stream().map(DecorTextTest::plain).toList());
    }
}
