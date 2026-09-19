package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.top.TopType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.util.EulerAngle;
import org.slf4j.Logger;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * Пресеты из stands.yml. Для мест без явного пресета поза генерируется детерминированно
 * из (тип, место) — каждая пара получает свой уникальный образ.
 */
public final class StandPresets {

    private static final String FILE = "stands.yml";

    private final Map<String, StandPreset> explicit = new HashMap<>();
    private final Map<TopType, StandPreset> fallback = new EnumMap<>(TopType.class);
    private final Map<String, StandPreset> generated = new HashMap<>();

    private StandPresets() {
    }

    public static StandPresets load(KTopsPlugin plugin) {
        Logger logger = plugin.getSLF4JLogger();
        File file = new File(plugin.getDataFolder(), FILE);
        if (!file.exists()) {
            plugin.saveResource(FILE, false);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource(FILE)) {
            if (in != null) {
                config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (Exception e) {
            logger.warn("Не удалось прочитать встроенный stands.yml", e);
        }

        StandPresets presets = new StandPresets();
        ConfigurationSection presetsSec = config.getConfigurationSection("presets");
        for (TopType type : TopType.all()) {
            ConfigurationSection typeSec = presetsSec == null ? null : presetsSec.getConfigurationSection(type.id());
            if (typeSec != null) {
                for (String placeKey : typeSec.getKeys(false)) {
                    ConfigurationSection sec = typeSec.getConfigurationSection(placeKey);
                    int place;
                    try {
                        place = Integer.parseInt(placeKey);
                    } catch (NumberFormatException e) {
                        logger.warn("stands.yml: некорректное место '{}' в presets.{}", placeKey, type.id());
                        continue;
                    }
                    if (sec == null || place < 1) {
                        continue;
                    }
                    presets.explicit.put(key(type, place), parsePreset(sec, logger));
                }
            }
            ConfigurationSection fb = config.getConfigurationSection("fallback." + type.id());
            presets.fallback.put(type, new StandPreset(StandPreset.Pose.DEFAULT,
                    parseItem(fb, "chest", logger), parseItem(fb, "legs", logger), parseItem(fb, "boots", logger),
                    parseItem(fb, "hand", logger), parseItem(fb, "offhand", logger)));
        }
        logger.info("Загружено пресетов стендов: {}", presets.explicit.size());
        return presets;
    }

    public StandPreset get(TopType type, int place) {
        String k = key(type, place);
        StandPreset preset = explicit.get(k);
        if (preset != null) {
            return preset;
        }
        return generated.computeIfAbsent(k, ignored -> generate(type, place));
    }

    private StandPreset generate(TopType type, int place) {
        Random rnd = new Random(type.ordinal() * 7_919L + place * 104_729L + 12_345L);
        StandPreset.Pose pose = new StandPreset.Pose(
                angle(rnd, -15, 15, -30, 30, -8, 8),
                angle(rnd, -3, 3, -12, 12, 0, 0),
                angle(rnd, -150, 15, -30, 30, -30, 30),
                angle(rnd, -150, 15, -30, 30, -30, 30),
                angle(rnd, -25, 25, 0, 0, -8, 8),
                angle(rnd, -25, 25, 0, 0, -8, 8));
        StandPreset base = fallback.get(type);
        return new StandPreset(pose, base.chest(), base.legs(), base.boots(), base.hand(), base.offhand());
    }

    private static EulerAngle angle(Random rnd, int xMin, int xMax, int yMin, int yMax, int zMin, int zMax) {
        return StandPreset.Pose.degrees(range(rnd, xMin, xMax), range(rnd, yMin, yMax), range(rnd, zMin, zMax));
    }

    private static double range(Random rnd, int min, int max) {
        return min == max ? min : min + rnd.nextInt(max - min + 1);
    }

    private static String key(TopType type, int place) {
        return type.id() + ':' + place;
    }

    private static StandPreset parsePreset(ConfigurationSection sec, Logger logger) {
        ConfigurationSection poseSec = sec.getConfigurationSection("pose");
        StandPreset.Pose pose = poseSec == null ? StandPreset.Pose.DEFAULT : new StandPreset.Pose(
                angle(poseSec, "head"), angle(poseSec, "body"), angle(poseSec, "left-arm"),
                angle(poseSec, "right-arm"), angle(poseSec, "left-leg"), angle(poseSec, "right-leg"));
        ConfigurationSection eq = sec.getConfigurationSection("equipment");
        return new StandPreset(pose,
                parseItem(eq, "chest", logger), parseItem(eq, "legs", logger), parseItem(eq, "boots", logger),
                parseItem(eq, "hand", logger), parseItem(eq, "offhand", logger));
    }

    private static EulerAngle angle(ConfigurationSection sec, String key) {
        List<Double> list = sec.getDoubleList(key);
        if (list.size() < 3) {
            return EulerAngle.ZERO;
        }
        return StandPreset.Pose.degrees(list.get(0), list.get(1), list.get(2));
    }

    private static StandPreset.ItemSpec parseItem(ConfigurationSection sec, String key, Logger logger) {
        if (sec == null || !sec.contains(key)) {
            return StandPreset.ItemSpec.NONE;
        }
        if (sec.isConfigurationSection(key)) {
            ConfigurationSection item = sec.getConfigurationSection(key);
            Material material = material(item.getString("material"), logger, sec.getCurrentPath() + '.' + key);
            if (material == null) {
                return StandPreset.ItemSpec.NONE;
            }
            String trimPattern = null;
            String trimMaterial = null;
            String trim = item.getString("trim");
            if (trim != null && trim.contains(":")) {
                String[] parts = trim.split(":", 2);
                trimPattern = parts[0].trim();
                trimMaterial = parts[1].trim();
            } else if (trim != null && !trim.isBlank()) {
                logger.warn("stands.yml: trim '{}' должен быть в формате узор:материал", trim);
            }
            return new StandPreset.ItemSpec(material, DisplayStyles.parseColor(item.getString("color")),
                    trimPattern, trimMaterial, item.getBoolean("glint", false));
        }
        Material material = material(sec.getString(key), logger, sec.getCurrentPath() + '.' + key);
        return material == null ? StandPreset.ItemSpec.NONE : new StandPreset.ItemSpec(material, null, null, null, false);
    }

    private static Material material(String name, Logger logger, String path) {
        if (name == null || name.isBlank() || name.equalsIgnoreCase("none") || name.equalsIgnoreCase("air")) {
            return null;
        }
        Material material = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
        if (material == null) {
            logger.warn("stands.yml: неизвестный материал '{}' ({})", name, path);
            return null;
        }
        if (!material.isItem()) {
            logger.warn("stands.yml: материал '{}' не является предметом и не может быть надет ({})", name, path);
            return null;
        }
        return material;
    }
}
