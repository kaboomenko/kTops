package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.EventExecutor;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Подписка на net.ess3.api.events.UserBalanceUpdateEvent через рефлексию (без compile-зависимости
 * от EssentialsX). Даёт мгновенное обновление топа при любой транзакции.
 */
final class EssentialsBalanceHook {

    private static final String EVENT_CLASS = "net.ess3.api.events.UserBalanceUpdateEvent";

    private EssentialsBalanceHook() {
    }

    static boolean tryHook(KTopsPlugin plugin, BalanceCollector collector) {
        if (Bukkit.getPluginManager().getPlugin("Essentials") == null) {
            return false;
        }
        try {
            Class<?> raw = Class.forName(EVENT_CLASS);
            if (!Event.class.isAssignableFrom(raw)) {
                return false;
            }
            @SuppressWarnings("unchecked")
            Class<? extends Event> eventClass = (Class<? extends Event>) raw;
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle getPlayer = lookup.findVirtual(raw, "getPlayer", MethodType.methodType(Player.class));
            MethodHandle getNewBalance = lookup.findVirtual(raw, "getNewBalance", MethodType.methodType(BigDecimal.class));

            Listener listener = new Listener() { };
            EventExecutor executor = (l, event) -> {
                if (!raw.isInstance(event)) {
                    return;
                }
                try {
                    Player player = (Player) getPlayer.invoke(event);
                    BigDecimal balance = (BigDecimal) getNewBalance.invoke(event);
                    if (player == null || balance == null) {
                        return;
                    }
                    UUID uuid = player.getUniqueId();
                    String name = player.getName();
                    double value = balance.doubleValue();
                    if (Bukkit.isPrimaryThread()) {
                        collector.onExternalBalance(uuid, name, value);
                    } else {
                        Bukkit.getScheduler().runTask(plugin, () -> collector.onExternalBalance(uuid, name, value));
                    }
                } catch (Throwable t) {
                    plugin.getSLF4JLogger().debug("Ошибка обработки UserBalanceUpdateEvent", t);
                }
            };
            Bukkit.getPluginManager().registerEvent(eventClass, listener, EventPriority.MONITOR, executor, plugin, true);
            return true;
        } catch (Throwable t) {
            plugin.getSLF4JLogger().debug("EssentialsX-хук недоступен: {}", t.toString());
            return false;
        }
    }
}
