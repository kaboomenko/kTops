package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.data.PlayerRecord;

import java.util.Locale;
import java.util.Set;

public enum TopType {
    BALANCE("balance", "baltop", "bal", "balance", "money", "eco", "baltop"),
    KILLS("kills", "killtop", "kill", "kills", "pvp", "killtop"),
    PLAYTIME("playtime", "onlinetop", "online", "time", "playtime", "hours", "onlinetop");

    private static final TopType[] VALUES = values();

    private final String id;
    private final String command;
    private final Set<String> aliases;

    TopType(String id, String command, String... aliases) {
        this.id = id;
        this.command = command;
        this.aliases = Set.of(aliases);
    }

    public String id() { return id; }
    public String command() { return command; }

    /** Значение записи для этого топа (все топы приводятся к double для единого компаратора). */
    public double value(PlayerRecord r) {
        return switch (this) {
            case BALANCE -> r.balance();
            case KILLS -> r.kills();
            case PLAYTIME -> r.playtime();
        };
    }

    /** Прямая запись значения в поле. Вызывается только из Ranking. */
    void apply(PlayerRecord r, double value) {
        switch (this) {
            case BALANCE -> r.setBalance(value);
            case KILLS -> r.setKills((long) value);
            case PLAYTIME -> r.setPlaytime((long) value);
        }
    }

    public static TopType parse(String input) {
        if (input == null) {
            return null;
        }
        String lower = input.toLowerCase(Locale.ROOT);
        for (TopType type : VALUES) {
            if (type.aliases.contains(lower)) {
                return type;
            }
        }
        return null;
    }

    public static TopType[] all() {
        return VALUES;
    }
}
