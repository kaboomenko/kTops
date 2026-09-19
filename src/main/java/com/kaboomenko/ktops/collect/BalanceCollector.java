package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServiceRegisterEvent;

import java.util.ArrayDeque;
import java.util.UUID;

/**
 * Источник балансов.
 * <ul>
 *   <li>Онлайн-игроки опрашиваются через Vault небольшими батчами каждый тик (см. OnlineTicker).</li>
 *   <li>Оффлайн-игроки перечитываются редко и тоже батчами — их баланс меняется только админ-командами.</li>
 *   <li>При наличии EssentialsX баланс обновляется мгновенно по событию (EssentialsBalanceHook).</li>
 * </ul>
 */
public final class BalanceCollector implements Listener {

    private static final String VAULT_ECONOMY_CLASS = "net.milkbowl.vault.economy.Economy";

    private final KTopsPlugin plugin;
    private EconomyBridge economy;
    private boolean essentialsHooked;

    private final ArrayDeque<UUID> offlineQueue = new ArrayDeque<>();
    private long nextOfflineScan;
    private boolean forceScan;
    private long lastErrorLog;

    public BalanceCollector(KTopsPlugin plugin) {
        this.plugin = plugin;
        this.nextOfflineScan = System.currentTimeMillis() + 60_000L; // первый скан через минуту после старта
    }

    public EconomyBridge economy() {
        return economy;
    }

    public boolean isAvailable() {
        return economy != null && plugin.settings().balanceEnabled;
    }

    public boolean isEssentialsHooked() {
        return essentialsHooked;
    }

    public void hookEconomy() {
        if (economy == null && Bukkit.getPluginManager().getPlugin("Vault") != null) {
            try {
                economy = VaultEconomyBridge.find();
            } catch (Throwable t) {
                plugin.getSLF4JLogger().warn("Не удалось подключиться к Vault", t);
            }
        }
        if (economy != null) {
            plugin.getSLF4JLogger().info("Экономика: {}", economy.name());
        } else {
            plugin.getSLF4JLogger().warn("Vault/экономика не найдены — топ по балансу отключён");
        }
        if (!essentialsHooked && plugin.settings().essentialsEvents) {
            essentialsHooked = EssentialsBalanceHook.tryHook(plugin, this);
            if (essentialsHooked) {
                plugin.getSLF4JLogger().info("EssentialsX: мгновенные обновления баланса включены");
            }
        }
    }

    @EventHandler
    public void onServiceRegister(ServiceRegisterEvent event) {
        if (economy == null && VAULT_ECONOMY_CLASS.equals(event.getProvider().getService().getName())) {
            hookEconomy();
        }
    }

    /** Опросить баланс игрока (онлайн или оффлайн, аккаунт должен существовать). */
    public void poll(OfflinePlayer player, PlayerRecord record) {
        if (!isAvailable()) {
            return;
        }
        double balance;
        try {
            balance = economy.getBalance(player);
        } catch (Throwable t) {
            logError(t);
            return;
        }
        plugin.topManager().setBalance(record, balance);
    }

    /** Опросить оффлайн-игрока, предварительно проверив наличие аккаунта. */
    public void pollOffline(OfflinePlayer player, PlayerRecord record) {
        if (!isAvailable()) {
            return;
        }
        try {
            if (!economy.hasAccount(player)) {
                return;
            }
        } catch (Throwable t) {
            logError(t);
            return;
        }
        poll(player, record);
    }

    /** Баланс пришёл из события экономики (EssentialsX). Вызывается в главном потоке. */
    public void onExternalBalance(UUID uuid, String name, double newBalance) {
        if (!plugin.settings().balanceEnabled) {
            return;
        }
        PlayerRecord record = plugin.topManager().getOrCreate(uuid, name);
        plugin.topManager().setBalance(record, newBalance);
    }

    /** Вызывается каждый тик: медленное пересканирование оффлайн-балансов. */
    public void tickOffline(long now) {
        if (!isAvailable()) {
            return;
        }
        int minutes = plugin.settings().offlineRescanMinutes;
        if (offlineQueue.isEmpty()) {
            if (!forceScan && (minutes <= 0 || now < nextOfflineScan)) {
                return;
            }
            if (minutes > 0) {
                nextOfflineScan = now + minutes * 60_000L;
            }
            // С EssentialsX-хуком события приходят и для оффлайн-игроков (/eco give и т.п.) — плановый скан не нужен.
            if (!forceScan && essentialsHooked && !plugin.settings().offlineRescanWhenEssentialsHooked) {
                return;
            }
            forceScan = false;
            for (PlayerRecord r : plugin.topManager().records()) {
                if (!r.isOnlineSession() && !r.hidden()) {
                    offlineQueue.add(r.uuid());
                }
            }
            return;
        }
        // Экономика может читать оффлайн-пользователей с диска: ограничиваем и количество, и время на тик.
        int batch = plugin.settings().offlineBatchPerTick;
        long deadline = System.nanoTime() + (long) (plugin.settings().offlineMaxMillisPerTick * 1_000_000.0D);
        for (int i = 0; i < batch && !offlineQueue.isEmpty(); i++) {
            UUID uuid = offlineQueue.poll();
            PlayerRecord record = plugin.topManager().get(uuid);
            if (record == null || record.isOnlineSession()) {
                continue;
            }
            pollOffline(Bukkit.getOfflinePlayer(uuid), record);
            if (System.nanoTime() >= deadline) {
                break;
            }
        }
    }

    /** Запустить пересканирование оффлайн-балансов немедленно (даже при EssentialsX-хуке). */
    public void forceOfflineScan() {
        offlineQueue.clear();
        forceScan = true;
        nextOfflineScan = 0L;
    }

    private void logError(Throwable t) {
        long now = System.currentTimeMillis();
        if (now - lastErrorLog > 60_000L) {
            lastErrorLog = now;
            plugin.getSLF4JLogger().warn("Экономика бросила исключение при чтении баланса", t);
        }
    }
}
