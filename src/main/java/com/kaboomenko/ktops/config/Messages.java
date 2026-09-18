package com.kaboomenko.ktops.config;

import com.kaboomenko.ktops.top.TopType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Сообщения из messages.yml (MiniMessage). Недостающие ключи берутся из файла внутри jar. */
public final class Messages {

    private static final String FILE = "messages.yml";

    private final MiniMessage mini = MiniMessage.miniMessage();
    private final YamlConfiguration config;
    private final String prefix;

    private Messages(YamlConfiguration config) {
        this.config = config;
        this.prefix = config.getString("prefix", "");
    }

    public static Messages load(JavaPlugin plugin) {
        File file = new File(plugin.getDataFolder(), FILE);
        if (!file.exists()) {
            plugin.saveResource(FILE, false);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(file);
        try (InputStream in = plugin.getResource(FILE)) {
            if (in != null) {
                config.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
            }
        } catch (Exception e) {
            plugin.getSLF4JLogger().warn("Не удалось прочитать встроенный messages.yml", e);
        }
        return new Messages(config);
    }

    public MiniMessage mini() {
        return mini;
    }

    public String raw(String key) {
        String value = config.getString(key);
        return value == null ? "<red>[missing: " + key + "]" : value;
    }

    public List<String> rawList(String key) {
        return config.getStringList(key);
    }

    public Component get(String key, TagResolver... resolvers) {
        return mini.deserialize(raw(key), resolvers);
    }

    public Component prefixed(String key, TagResolver... resolvers) {
        return mini.deserialize(prefix + raw(key), resolvers);
    }

    public void send(CommandSender to, String key, TagResolver... resolvers) {
        to.sendMessage(prefixed(key, resolvers));
    }

    public void sendList(CommandSender to, String key, TagResolver... resolvers) {
        for (String line : rawList(key)) {
            to.sendMessage(mini.deserialize(line, resolvers));
        }
    }

    /** Название топа для голограмм/заголовков ("Топ по балансу"). */
    public Component title(TopType type) {
        return get("top.titles." + type.id());
    }
}
