package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.config.Settings;
import com.kaboomenko.ktops.decor.DecorText;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.TextDisplay;

import java.util.ArrayList;
import java.util.List;

/**
 * Текст из нескольких строк в мире. Два режима:
 * <ul>
 *   <li>{@code split-lines: true} — каждая строка отдельный TextDisplay со своей подложкой по ширине
 *       текста, как ряды GHolo. Строки стоят снизу вверх от точки дисплея с шагом
 *       {@code line-spacing × scale}; пустые строки занимают место, но сущности не создают.
 *       Обновляется только та строка, текст которой изменился.</li>
 *   <li>иначе — один TextDisplay с общим прямоугольным фоном на весь текст.</li>
 * </ul>
 * Нижний край текста в обоих режимах — в точке дисплея, поэтому переключение режима не сдвигает голограмму.
 */
final class TextRows {

    private final KTopsPlugin plugin;
    private World world;
    private double x;
    private double y;
    private double z;
    private Settings.TextStyle style;
    /** Сверху вниз; null — пустая строка без сущности. */
    private final List<TextDisplay> rows = new ArrayList<>();
    private final List<Component> texts = new ArrayList<>();

    TextRows(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    /** Запомнить место и стиль; сущности появятся при первом {@link #show}. */
    void spawn(World world, double x, double y, double z, Settings.TextStyle style) {
        despawn();
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.style = style;
    }

    boolean isSpawned() {
        if (world == null) {
            return false;
        }
        for (TextDisplay row : rows) {
            if (row != null && !row.isValid()) {
                return false;
            }
        }
        return true;
    }

    /** Показать строки (каждая — компонент; внутри может быть {@code <newline>}). */
    void show(List<Component> lines) {
        if (world == null) {
            return;
        }
        List<Component> target;
        if (style.splitLines()) {
            target = new ArrayList<>(lines.size());
            for (Component line : lines) {
                target.addAll(DecorText.splitLines(line));
            }
        } else {
            target = List.of(Component.join(JoinConfiguration.newlines(), lines));
        }
        while (rows.size() > target.size()) {
            int last = rows.size() - 1;
            remove(rows.get(last));
            rows.remove(last);
            texts.remove(last);
        }
        int n = target.size();
        double step = style.lineSpacing() * (style.scale() > 0 ? style.scale() : 1.0F);
        for (int k = 0; k < n; k++) {
            Component text = target.get(k);
            double rowY = y + (n - 1 - k) * step;
            TextDisplay row = k < rows.size() ? rows.get(k) : null;
            if (style.splitLines() && isBlank(text)) {
                remove(row);
                put(k, null, null);
                continue;
            }
            if (row == null || !row.isValid()) {
                remove(row);
                put(k, create(rowY, text), text);
                continue;
            }
            if (Math.abs(row.getLocation().getY() - rowY) > 1.0E-4) {
                row.teleport(new Location(world, x, rowY, z));
            }
            if (!text.equals(texts.get(k))) {
                row.text(text);
                texts.set(k, text);
            }
        }
    }

    void despawn() {
        for (TextDisplay row : rows) {
            remove(row);
        }
        rows.clear();
        texts.clear();
        world = null;
    }

    /** Чанк выгружен — сущности исчезли сами. */
    void onUnloaded() {
        for (TextDisplay row : rows) {
            if (row != null) {
                plugin.displayRegistry().disown(row);
            }
        }
        rows.clear();
        texts.clear();
        world = null;
    }

    private TextDisplay create(double rowY, Component text) {
        TextDisplay entity = world.spawn(new Location(world, x, rowY, z), TextDisplay.class, e -> {
            DisplayStyles.applyText(e, style, plugin.markerKey());
            e.text(text);
        });
        plugin.displayRegistry().own(entity);
        return entity;
    }

    private void put(int k, TextDisplay row, Component text) {
        if (k < rows.size()) {
            rows.set(k, row);
            texts.set(k, text);
        } else {
            rows.add(row);
            texts.add(text);
        }
    }

    private void remove(TextDisplay row) {
        if (row == null) {
            return;
        }
        plugin.displayRegistry().disown(row);
        if (row.isValid()) {
            row.remove();
        }
    }

    /** Пустая строка — без сущности. Пробелы с зачёркиванием/подчёркиванием — видимый разделитель. */
    static boolean isBlank(Component text) {
        String plain = PlainTextComponentSerializer.plainText().serialize(text);
        if (plain.isEmpty()) {
            return true;
        }
        return plain.isBlank() && !hasLineDecoration(text);
    }

    private static boolean hasLineDecoration(Component c) {
        if (c.decoration(TextDecoration.STRIKETHROUGH) == TextDecoration.State.TRUE
                || c.decoration(TextDecoration.UNDERLINED) == TextDecoration.State.TRUE) {
            return true;
        }
        for (Component child : c.children()) {
            if (hasLineDecoration(child)) {
                return true;
            }
        }
        return false;
    }
}
