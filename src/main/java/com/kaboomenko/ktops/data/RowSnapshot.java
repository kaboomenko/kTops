package com.kaboomenko.ktops.data;

import java.util.UUID;

/** Неизменяемая копия записи для передачи в поток базы данных. */
public record RowSnapshot(UUID uuid, String name, double balance, long kills, long playtime,
                          String skinValue, String skinSignature, long lastSeen, int flags) {

    public PlayerRecord toRecord() {
        return new PlayerRecord(uuid, name, balance, kills, playtime, skinValue, skinSignature, lastSeen, flags);
    }
}
