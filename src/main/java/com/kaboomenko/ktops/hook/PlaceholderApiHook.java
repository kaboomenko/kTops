package com.kaboomenko.ktops.hook;

import com.kaboomenko.ktops.KTopsPlugin;
import org.bukkit.Bukkit;

/**
 * Регистрация расширения PlaceholderAPI. Класс расширения загружается только если PAPI установлен,
 * поэтому плагин работает и без него.
 */
public final class PlaceholderApiHook {

    private static boolean registered;

    private PlaceholderApiHook() {
    }

    public static boolean register(KTopsPlugin plugin) {
        if (registered || !plugin.settings().placeholdersEnabled) {
            return registered;
        }
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) {
            return false;
        }
        try {
            registered = Registration.register(plugin);
        } catch (Throwable t) {
            plugin.getSLF4JLogger().warn("Не удалось зарегистрировать расширение PlaceholderAPI", t);
        }
        if (registered) {
            plugin.getSLF4JLogger().info("PlaceholderAPI: плейсхолдеры %ktops_...% зарегистрированы");
        }
        return registered;
    }

    public static void unregister() {
        if (!registered) {
            return;
        }
        registered = false;
        try {
            Registration.unregister();
        } catch (Throwable ignored) {
            // PAPI мог уже выключиться
        }
    }

    /** Отдельный класс, чтобы ссылки на me.clip.* не трогались при загрузке PlaceholderApiHook. */
    private static final class Registration {
        private static KTopsExpansion expansion;

        static boolean register(KTopsPlugin plugin) {
            expansion = new KTopsExpansion(plugin);
            return expansion.register();
        }

        static void unregister() {
            if (expansion != null) {
                expansion.unregister();
                expansion = null;
            }
        }
    }
}
