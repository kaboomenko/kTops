package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.collect.EconomyBridge;
import com.kaboomenko.ktops.config.Settings;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.function.Supplier;

/** Форматирование значений топов в строки (MiniMessage-безопасные). */
public final class ValueFormatter {

    private static final String[] COMPACT_SUFFIXES = {"", "K", "M", "B", "T", "Q"};

    private final Supplier<EconomyBridge> economy;
    private Settings settings;
    private DecimalFormat decimal;

    public ValueFormatter(Settings settings, Supplier<EconomyBridge> economy) {
        this.economy = economy;
        reload(settings);
    }

    public void reload(Settings settings) {
        this.settings = settings;
        DecimalFormat df;
        try {
            df = new DecimalFormat(settings.balanceDecimalPattern, DecimalFormatSymbols.getInstance(Locale.US));
        } catch (IllegalArgumentException e) {
            df = new DecimalFormat("#,##0.##", DecimalFormatSymbols.getInstance(Locale.US));
        }
        df.setRoundingMode(RoundingMode.HALF_UP);
        this.decimal = df;
    }

    public String format(TopType type, double value) {
        return switch (type) {
            case BALANCE -> formatBalance(value);
            case KILLS -> Long.toString((long) value);
            case PLAYTIME -> formatPlaytime((long) value);
        };
    }

    private String formatBalance(double value) {
        String mode = settings.balanceFormat;
        if ("vault".equals(mode)) {
            EconomyBridge eco = economy.get();
            if (eco != null) {
                try {
                    return MiniMessage.miniMessage().escapeTags(eco.format(value));
                } catch (RuntimeException ignored) {
                    // экономика не смогла отформатировать — падаем на decimal
                }
            }
            mode = "decimal";
        }
        String number = "compact".equals(mode) ? compact(value, settings.compactDecimals) : decimal.format(value);
        return settings.balancePrefix + number + settings.balanceSuffix;
    }

    static String compact(double value, int decimals) {
        double abs = Math.abs(value);
        int idx = 0;
        while (abs >= 1000.0D && idx < COMPACT_SUFFIXES.length - 1) {
            abs /= 1000.0D;
            idx++;
        }
        BigDecimal bd = BigDecimal.valueOf(abs).setScale(Math.max(0, decimals), RoundingMode.HALF_UP).stripTrailingZeros();
        String num = bd.scale() < 0 ? bd.setScale(0, RoundingMode.HALF_UP).toPlainString() : bd.toPlainString();
        return (value < 0 ? "-" : "") + num + COMPACT_SUFFIXES[idx];
    }

    private String formatPlaytime(long millis) {
        long totalMinutes = Math.max(0L, millis) / 60_000L;
        long days = totalMinutes / 1440L;
        long hours = (totalMinutes % 1440L) / 60L;
        long minutes = totalMinutes % 60L;
        String pattern = settings.playtimeFormat;
        if (days == 0 && settings.playtimeFormatNoDays != null && !settings.playtimeFormatNoDays.isEmpty()) {
            pattern = settings.playtimeFormatNoDays;
        }
        return pattern
                .replace("{days}", Long.toString(days))
                .replace("{hours}", Long.toString(hours))
                .replace("{minutes}", Long.toString(minutes))
                .replace("{total_hours}", Long.toString(totalMinutes / 60L))
                .replace("{total_minutes}", Long.toString(totalMinutes));
    }
}
