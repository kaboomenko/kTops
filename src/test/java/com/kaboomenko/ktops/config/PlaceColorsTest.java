package com.kaboomenko.ktops.config;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceColorsTest {

    private static PlaceColors parse(String yaml, List<String> warnings) throws Exception {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString(yaml);
        return PlaceColors.parse(c.getConfigurationSection("top.place-colors"), warnings);
    }

    @Test
    void defaultsMatchRequestedColors() {
        PlaceColors d = PlaceColors.DEFAULTS;
        assertEquals(TextColor.color(0x00FB0A), d.color(1));
        assertEquals(TextColor.color(0xFFC400), d.color(2));
        for (int p = 3; p <= 10; p++) {
            assertEquals(TextColor.color(0xFF0034), d.color(p));
        }
        assertEquals(NamedTextColor.YELLOW, d.color(11));
        // нет секции в конфиге (обновление со старой версии) — те же значения
        assertEquals(TextColor.color(0x00FB0A), PlaceColors.parse(null, new ArrayList<>()).color(1));
    }

    @Test
    void parsesPlacesRangesNamesAndDefault() throws Exception {
        List<String> warnings = new ArrayList<>();
        PlaceColors pc = parse("""
                top:
                  place-colors:
                    "1": "#00fb0a"
                    "2": "<#FFC400>"
                    3-5: red
                    "6-7": "<gold>"
                    default: "#AAAAAA"
                    "x": "#123456"
                    "8": "не цвет"
                """, warnings);
        assertEquals(TextColor.color(0x00FB0A), pc.color(1));
        assertEquals(TextColor.color(0xFFC400), pc.color(2));
        assertEquals(NamedTextColor.RED, pc.color(4));
        assertEquals(NamedTextColor.GOLD, pc.color(7));
        assertEquals(TextColor.color(0xAAAAAA), pc.color(8));
        assertEquals(TextColor.color(0xAAAAAA), pc.color(0));
        assertEquals(2, warnings.size(), warnings.toString());
    }

    @Test
    void placeColorTagColorsOnlyTheNumber() {
        Component c = MiniMessage.miniMessage().deserialize("<place_color>#<place></place_color> Nick",
                PlaceColors.DEFAULTS.tags(2));
        List<TextComponent> parts = new ArrayList<>();
        collect(c, parts);
        TextComponent number = parts.stream().filter(t -> t.content().contains("#2")).findFirst().orElseThrow();
        assertEquals(TextColor.color(0xFFC400), number.color());
        assertTrue(parts.stream().filter(t -> t.content().contains("Nick")).allMatch(t -> t.color() == null));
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
    void upgradedConfigWithoutSectionGetsDefaults() throws Exception {
        // Как на сервере: config.yml пользователя без top.place-colors + значения по умолчанию из jar
        YamlConfiguration user = new YamlConfiguration();
        user.loadFromString("top:\n  page-size: 10\n");
        YamlConfiguration jar = new YamlConfiguration();
        try (var in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            jar.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        user.setDefaults(jar);
        List<String> warnings = new ArrayList<>();
        PlaceColors pc = PlaceColors.parse(user.getConfigurationSection("top.place-colors"), warnings);
        assertEquals(TextColor.color(0x00FB0A), pc.color(1));
        assertEquals(TextColor.color(0xFFC400), pc.color(2));
        assertEquals(TextColor.color(0xFF0034), pc.color(3));
        assertTrue(warnings.isEmpty());
        // и сам ресурсный config.yml разбирается в те же цвета
        PlaceColors fromJar = PlaceColors.parse(jar.getConfigurationSection("top.place-colors"), warnings);
        assertEquals(TextColor.color(0xFF0034), fromJar.color(10));
        assertEquals(NamedTextColor.YELLOW, fromJar.color(11));
        assertTrue(warnings.isEmpty(), warnings.toString());
    }
}
