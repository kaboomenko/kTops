package com.kaboomenko.ktops.collect;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.RegisteredServiceProvider;

/** Загружается только если на сервере есть Vault (см. BalanceCollector#hookEconomy). */
final class VaultEconomyBridge implements EconomyBridge {

    private final Economy economy;

    private VaultEconomyBridge(Economy economy) {
        this.economy = economy;
    }

    static EconomyBridge find() {
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return null;
        }
        return new VaultEconomyBridge(rsp.getProvider());
    }

    @Override
    public String name() {
        String n = economy.getName();
        return n == null ? "Vault" : n;
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        return economy.hasAccount(player);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        return economy.getBalance(player);
    }

    @Override
    public String format(double amount) {
        return economy.format(amount);
    }
}
