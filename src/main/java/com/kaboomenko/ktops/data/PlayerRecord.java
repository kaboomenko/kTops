package com.kaboomenko.ktops.data;

import java.util.UUID;

/**
 * Запись игрока в памяти. Все поля значений меняются только через TopManager
 * (он поддерживает отсортированные структуры и флаг dirty).
 */
public final class PlayerRecord {

    /** Ванильная статистика (киллы/время) уже импортирована как стартовое значение. */
    public static final int FLAG_VANILLA_IMPORTED = 1;

    private final UUID uuid;
    private String name;
    private double balance;
    private long kills;
    private long playtime; // миллисекунды
    private String skinValue;
    private String skinSignature;
    private long lastSeen;
    private int flags;

    // Только в памяти
    private boolean hidden;
    private boolean permHidden;
    private long sessionStart = -1L;
    private long lastPlaytimeApply;

    public PlayerRecord(UUID uuid, String name) {
        this.uuid = uuid;
        this.name = name;
    }

    public PlayerRecord(UUID uuid, String name, double balance, long kills, long playtime,
                        String skinValue, String skinSignature, long lastSeen, int flags) {
        this.uuid = uuid;
        this.name = name;
        this.balance = balance;
        this.kills = kills;
        this.playtime = playtime;
        this.skinValue = skinValue;
        this.skinSignature = skinSignature;
        this.lastSeen = lastSeen;
        this.flags = flags;
    }

    public UUID uuid() { return uuid; }
    public String name() { return name; }
    public double balance() { return balance; }
    public long kills() { return kills; }
    public long playtime() { return playtime; }
    public String skinValue() { return skinValue; }
    public String skinSignature() { return skinSignature; }
    public long lastSeen() { return lastSeen; }
    public int flags() { return flags; }
    public boolean hidden() { return hidden; }
    public boolean permHidden() { return permHidden; }
    public long sessionStart() { return sessionStart; }
    public long lastPlaytimeApply() { return lastPlaytimeApply; }
    public boolean isOnlineSession() { return sessionStart >= 0L; }
    public boolean hasFlag(int flag) { return (flags & flag) != 0; }

    // Пакетные сеттеры: используются TopManager/TopType.
    public void setName(String name) { this.name = name; }
    public void setBalance(double balance) { this.balance = balance; }
    public void setKills(long kills) { this.kills = kills; }
    public void setPlaytime(long playtime) { this.playtime = playtime; }
    public void setSkin(String value, String signature) { this.skinValue = value; this.skinSignature = signature; }
    public void setLastSeen(long lastSeen) { this.lastSeen = lastSeen; }
    public void addFlag(int flag) { this.flags |= flag; }
    public void setHidden(boolean hidden) { this.hidden = hidden; }
    public void setPermHidden(boolean permHidden) { this.permHidden = permHidden; }
    public void setSessionStart(long sessionStart) { this.sessionStart = sessionStart; }
    public void setLastPlaytimeApply(long lastPlaytimeApply) { this.lastPlaytimeApply = lastPlaytimeApply; }

    public RowSnapshot toRow() {
        return new RowSnapshot(uuid, name, balance, kills, playtime, skinValue, skinSignature, lastSeen, flags);
    }

    @Override
    public String toString() {
        return "PlayerRecord{" + name + '/' + uuid + ", bal=" + balance + ", kills=" + kills + ", play=" + playtime + '}';
    }
}
