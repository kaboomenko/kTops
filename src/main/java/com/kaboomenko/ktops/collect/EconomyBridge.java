package com.kaboomenko.ktops.collect;

import org.bukkit.OfflinePlayer;

/** Тонкая обёртка над экономикой, чтобы остальной код не зависел от классов Vault напрямую. */
public interface EconomyBridge {

    String name();

    boolean hasAccount(OfflinePlayer player);

    double getBalance(OfflinePlayer player);

    String format(double amount);
}
