package com.kaboomenko.ktops.hook;

import com.kaboomenko.ktops.KTopsPlugin;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * Регистрация расширения PlaceholderAPI. Класс расширения загружается только если PAPI установлен,
 * поэтому плагин работает и без него. Состояние проверяется у самого PAPI, а не по флагу: после
 * перезапуска PlaceholderAPI менеджером плагинов или выключения placeholders.enabled через
 * /ktops reload регистрация восстанавливается или снимается.
 */
public final class PlaceholderApiHook {

    /** Было ли расширение хоть раз создано — иначе классы me.clip.* не трогаем вовсе. */
    private static boolean everRegistered;

    private PlaceholderApiHook() {
    }

    /** Зарегистрировать (или снять, если выключено в конфиге). Главный поток. */
    public static boolean register(KTopsPlugin plugin) {
        if (!plugin.settings().placeholdersEnabled) {
            unregister();
            return false;
        }
        Plugin papi = Bukkit.getPluginManager().getPlugin("PlaceholderAPI");
        if (papi == null || !papi.isEnabled()) {
            return false;
        }
        try {
            if (Registration.isRegistered()) {
                return true;
            }
            if (!Registration.register(plugin)) {
                plugin.getSLF4JLogger().warn("PlaceholderAPI отказал в регистрации расширения ktops");
                return false;
            }
            everRegistered = true;
            plugin.getSLF4JLogger().info("PlaceholderAPI: плейсхолдеры %ktops_...% зарегистрированы");
            return true;
        } catch (Throwable t) {
            plugin.getSLF4JLogger().warn("Не удалось зарегистрировать расширение PlaceholderAPI", t);
            return false;
        }
    }

    public static void unregister() {
        if (!everRegistered) {
            return;
        }
        try {
            Registration.unregister();
        } catch (Throwable ignored) {
            // PAPI мог уже выключиться
        }
    }

    /** Отдельный класс, чтобы ссылки на me.clip.* не трогались при загрузке PlaceholderApiHook. */
    private static final class Registration {
        private static KTopsExpansion expansion;

        static boolean isRegistered() {
            return expansion != null && expansion.isRegistered();
        }

        static boolean register(KTopsPlugin plugin) {
            expansion = new KTopsExpansion(plugin);
            return expansion.register();
        }

        static void unregister() {
            if (expansion == null) {
                return;
            }
            if (expansion.isRegistered()) {
                expansion.unregister();
            }
            expansion = null;
        }
    }
}
