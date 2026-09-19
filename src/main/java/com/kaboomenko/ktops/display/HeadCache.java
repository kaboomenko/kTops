package com.kaboomenko.ktops.display;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.IllegalPluginAccessException;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Головы игроков без лагов: текстуры берутся из записи (сохранены при входе игрока) или из профиля
 * онлайн-игрока. Если текстур нет — голова ставится без скина, а запрос к Mojang идёт асинхронно,
 * по одному, с интервалом и кэшем промахов.
 */
public final class HeadCache {

    public record Result(ItemStack item, boolean textured) {
    }

    private final KTopsPlugin plugin;
    private final Map<UUID, ItemStack> textured = new HashMap<>();
    private final ArrayDeque<UUID> queue = new ArrayDeque<>();
    private final Set<UUID> queued = new HashSet<>();
    private final Map<UUID, Long> failedUntil = new HashMap<>();
    private boolean inFlight;
    private long nextLookupAt;

    public HeadCache(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    public Result head(UUID uuid, String name) {
        ItemStack cached = textured.get(uuid);
        if (cached != null) {
            return new Result(cached, true);
        }
        PlayerRecord record = plugin.topManager().get(uuid);
        String value = record == null ? null : record.skinValue();
        String signature = record == null ? null : record.skinSignature();
        if (value == null && record != null) {
            Player online = Bukkit.getPlayer(uuid);
            if (online != null) {
                for (ProfileProperty property : online.getPlayerProfile().getProperties()) {
                    if ("textures".equals(property.getName())) {
                        value = property.getValue();
                        signature = property.getSignature();
                        plugin.topManager().setSkin(record, value, signature);
                        break;
                    }
                }
            }
        }
        PlayerProfile profile = createProfile(uuid, name);
        if (value != null) {
            profile.setProperty(new ProfileProperty("textures", value, signature));
            ItemStack item = skull(profile);
            textured.put(uuid, item);
            return new Result(item, true);
        }
        if (plugin.settings().headsFetchMojang && record != null) {
            enqueue(uuid);
        }
        return new Result(skull(profile), false);
    }

    public boolean hasTextures(UUID uuid) {
        if (textured.containsKey(uuid)) {
            return true;
        }
        PlayerRecord record = plugin.topManager().get(uuid);
        return record != null && record.skinValue() != null;
    }

    /** Можно ли повторить запрос скина (кулдаун после неудачи истёк). */
    public boolean canRetry(UUID uuid, long now) {
        Long until = failedUntil.get(uuid);
        return until == null || until <= now;
    }

    /** Текстуры изменились/появились — сбросить кэш и обновить стенды с этой головой. */
    public void onSkinUpdated(UUID uuid) {
        textured.remove(uuid);
        failedUntil.remove(uuid);
        plugin.displayRegistry().refreshHeads(uuid);
    }

    public void clear() {
        textured.clear();
    }

    private void enqueue(UUID uuid) {
        Long until = failedUntil.get(uuid);
        if (until != null && until > System.currentTimeMillis()) {
            return;
        }
        if (queued.add(uuid)) {
            queue.add(uuid);
        }
    }

    /** Вызывается каждый тик из главного потока. */
    public void tick(long now) {
        if (inFlight || queue.isEmpty() || now < nextLookupAt) {
            return;
        }
        UUID uuid = queue.poll();
        queued.remove(uuid);
        Long until = failedUntil.get(uuid);
        if (until != null && until > now) {
            return;
        }
        PlayerRecord record = plugin.topManager().get(uuid);
        if (record == null || record.skinValue() != null) {
            return;
        }
        // Профиль создаём здесь, в главном потоке; в async остаётся только сетевой complete().
        PlayerProfile profile = createProfile(uuid, record.name());
        inFlight = true;
        nextLookupAt = now + plugin.settings().headLookupIntervalTicks * 50L;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> lookup(uuid, profile));
    }

    private void lookup(UUID uuid, PlayerProfile profile) {
        String value = null;
        String signature = null;
        try {
            if (profile.complete(true)) {
                for (ProfileProperty property : profile.getProperties()) {
                    if ("textures".equals(property.getName())) {
                        value = property.getValue();
                        signature = property.getSignature();
                        break;
                    }
                }
            }
        } catch (Throwable t) {
            plugin.getSLF4JLogger().debug("Не удалось получить скин {}: {}", uuid, t.toString());
        }
        String v = value;
        String s = signature;
        if (!plugin.isEnabled()) {
            return; // плагин выключен — результат больше не нужен
        }
        try {
            Bukkit.getScheduler().runTask(plugin, () -> complete(uuid, v, s));
        } catch (IllegalPluginAccessException ignored) {
            // плагин выключился между проверкой и планированием
        }
    }

    private void complete(UUID uuid, String value, String signature) {
        inFlight = false;
        if (value == null) {
            failedUntil.put(uuid, System.currentTimeMillis() + plugin.settings().headRetryMinutes * 60_000L);
            return;
        }
        PlayerRecord record = plugin.topManager().get(uuid);
        if (record != null) {
            plugin.topManager().setSkin(record, value, signature);
        }
        onSkinUpdated(uuid);
    }

    /** Профиль для черепа/запроса. Имя необязательно: при недопустимом имени профиль создаётся без него. */
    private static PlayerProfile createProfile(UUID uuid, String name) {
        String safe = safeName(name);
        if (safe != null) {
            try {
                return Bukkit.createProfile(uuid, safe);
            } catch (IllegalArgumentException ignored) {
                // имя не прошло проверку сервера — обходимся без него
            }
        }
        return Bukkit.createProfile(uuid, null);
    }

    /**
     * Имя, допустимое для {@code Bukkit.createProfile}: не длиннее 16 символов и только печатные ASCII
     * (пробелы у Bedrock-игроков, кириллица и т.п. отвергаются сервером с IllegalArgumentException).
     */
    static String safeName(String name) {
        if (name == null || name.isEmpty() || name.length() > 16) {
            return null;
        }
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c <= ' ' || c >= 127) {
                return null;
            }
        }
        return name;
    }

    private static ItemStack skull(PlayerProfile profile) {
        ItemStack item = new ItemStack(Material.PLAYER_HEAD);
        if (item.getItemMeta() instanceof SkullMeta meta) {
            meta.setPlayerProfile(profile);
            item.setItemMeta(meta);
        }
        return item;
    }
}
