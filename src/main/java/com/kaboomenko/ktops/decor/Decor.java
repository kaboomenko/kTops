package com.kaboomenko.ktops.decor;

import net.kyori.adventure.text.Component;

/**
 * Ранг и титул игрока: префикс и суффикс LuckPerms (их выставляет kDesign) в готовом виде.
 * Неизменяемый — безопасно читать из любых потоков.
 *
 * @param prefix      исходная строка префикса (для сравнения изменений)
 * @param suffix      исходная строка суффикса
 * @param rank        ранг как компонент: цвета сохранены, пробелы по краям убраны
 * @param title       титул как компонент
 * @param rankLegacy  ранг в §-кодах (для PlaceholderAPI)
 * @param titleLegacy титул в §-кодах
 * @param stamp       уникальный номер версии; 0 — данных ещё нет
 */
public record Decor(String prefix, String suffix, Component rank, Component title,
                    String rankLegacy, String titleLegacy, long stamp) {

    public static final Decor EMPTY = new Decor("", "", Component.empty(), Component.empty(), "", "", 0L);

    public static Decor of(String prefix, String suffix, long stamp) {
        String p = prefix == null ? "" : prefix;
        String s = suffix == null ? "" : suffix;
        Component rank = DecorText.collapse(DecorText.parse(p));
        Component title = DecorText.collapse(DecorText.parse(s));
        return new Decor(p, s, rank, title, DecorText.legacy(rank), DecorText.legacy(title), stamp);
    }

    /** Запасной вариант, если строку не удалось разобрать: как есть, без форматирования. */
    public static Decor plain(String prefix, String suffix, long stamp) {
        String p = prefix == null ? "" : prefix.strip();
        String s = suffix == null ? "" : suffix.strip();
        Component rank = Component.text(p);
        Component title = Component.text(s);
        return new Decor(prefix == null ? "" : prefix, suffix == null ? "" : suffix, rank, title, p, s, stamp);
    }

    public boolean loaded() {
        return stamp != 0L;
    }
}
