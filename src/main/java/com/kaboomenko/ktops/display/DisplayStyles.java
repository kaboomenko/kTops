package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.config.Settings;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.Locale;

/** Общие настройки сущностей дисплеев. */
final class DisplayStyles {

    private DisplayStyles() {
    }

    /** Пометить сущность как нашу и сделать её «не сохраняемой» и неуязвимой. */
    static void markBase(Entity entity, NamespacedKey marker) {
        entity.getPersistentDataContainer().set(marker, PersistentDataType.BYTE, (byte) 1);
        entity.setPersistent(false);
        entity.setInvulnerable(true);
        entity.setSilent(true);
    }

    static boolean isMarked(Entity entity, NamespacedKey marker) {
        return entity.getPersistentDataContainer().has(marker, PersistentDataType.BYTE);
    }

    static void applyText(TextDisplay display, Settings.TextStyle style, NamespacedKey marker) {
        markBase(display, marker);
        display.setBillboard(parseBillboard(style.billboard()));
        display.setViewRange(style.viewRange());
        display.setSeeThrough(style.seeThrough());
        display.setShadowed(style.shadow());
        // Строка отдельной сущностью не должна переноситься: перенос растёт вверх и накрыл бы строку выше
        display.setLineWidth(style.splitLines() ? 100_000 : style.lineWidth());
        display.setAlignment(parseAlignment(style.alignment()));
        applyBackground(display, style.background());
        if (style.scale() > 0 && Math.abs(style.scale() - 1.0F) > 0.001F) {
            float s = style.scale();
            display.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f()));
        }
        if (style.fullBright()) {
            display.setBrightness(new Display.Brightness(15, 15));
        }
    }

    private static Display.Billboard parseBillboard(String value) {
        try {
            return Display.Billboard.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return Display.Billboard.CENTER;
        }
    }

    private static TextDisplay.TextAlignment parseAlignment(String value) {
        try {
            return TextDisplay.TextAlignment.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return TextDisplay.TextAlignment.CENTER;
        }
    }

    private static void applyBackground(TextDisplay display, String value) {
        String v = value == null ? "default" : value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("default") || v.isEmpty()) {
            display.setDefaultBackground(true);
            return;
        }
        display.setDefaultBackground(false);
        if (v.equals("none") || v.equals("transparent")) {
            display.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            return;
        }
        Color color = parseColor(v);
        display.setBackgroundColor(color == null ? Color.fromARGB(0x40, 0, 0, 0) : color);
    }

    /** "#RRGGBB" или "#AARRGGBB". */
    static Color parseColor(String value) {
        if (value == null) {
            return null;
        }
        String hex = value.trim();
        if (hex.startsWith("#")) {
            hex = hex.substring(1);
        }
        try {
            if (hex.length() == 6) {
                int rgb = Integer.parseInt(hex, 16);
                return Color.fromRGB(rgb);
            }
            if (hex.length() == 8) {
                long argb = Long.parseLong(hex, 16);
                return Color.fromARGB((int) ((argb >> 24) & 0xFF), (int) ((argb >> 16) & 0xFF),
                        (int) ((argb >> 8) & 0xFF), (int) (argb & 0xFF));
            }
        } catch (NumberFormatException ignored) {
            // ниже вернём null
        }
        return null;
    }
}
