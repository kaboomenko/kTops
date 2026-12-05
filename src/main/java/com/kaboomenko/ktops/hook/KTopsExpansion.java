package com.kaboomenko.ktops.hook;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.top.TopPlaceholders;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;

import java.util.List;

/** Расширение PlaceholderAPI: %ktops_<тип>_<ключ>[_<место>]%. Вся логика — в TopPlaceholders. */
final class KTopsExpansion extends PlaceholderExpansion {

    private final KTopsPlugin plugin;

    KTopsExpansion(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public String getIdentifier() {
        return "ktops";
    }

    @Override
    public String getAuthor() {
        List<String> authors = plugin.getPluginMeta().getAuthors();
        return authors.isEmpty() ? "kaboomenko" : String.join(", ", authors);
    }

    @Override
    public String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public String getRequiredPlugin() {
        return plugin.getName();
    }

    @Override
    public List<String> getPlaceholders() {
        return TopPlaceholders.describe();
    }

    /** Переживать /papi reload: расширение внутреннее, его регистрирует сам плагин. */
    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        TopPlaceholders placeholders = plugin.topPlaceholders();
        if (placeholders == null) {
            return null;
        }
        return placeholders.resolve(player == null ? null : player.getUniqueId(), params, Bukkit.isPrimaryThread());
    }
}
