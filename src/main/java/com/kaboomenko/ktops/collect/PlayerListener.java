package com.kaboomenko.ktops.collect;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import com.kaboomenko.ktops.top.TopManager;
import org.bukkit.Bukkit;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Objects;

/** Вход/выход: имя, скин, скрытие по праву, импорт ванильной статистики, старт/финиш сессии. */
public final class PlayerListener implements Listener {

    public static final String HIDDEN_PERMISSION = "ktops.hidden";

    private final KTopsPlugin plugin;

    public PlayerListener(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        handleJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        handleQuit(event.getPlayer());
    }

    public void handleJoin(Player player) {
        TopManager top = plugin.topManager();
        long now = System.currentTimeMillis();
        PlayerRecord record = top.getOrCreate(player.getUniqueId(), player.getName());
        top.setName(record, player.getName());
        top.touchLastSeen(record, now);
        top.setPermHidden(record, player.hasPermission(HIDDEN_PERMISSION));
        captureSkin(player, record);

        if (plugin.settings().importVanillaOnJoin && !record.hasFlag(PlayerRecord.FLAG_VANILLA_IMPORTED)) {
            try {
                long kills = player.getStatistic(Statistic.PLAYER_KILLS);
                long playtime = player.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L; // тики -> мс
                if (kills > record.kills()) {
                    top.setKills(record, kills);
                }
                if (playtime > record.playtime()) {
                    top.setPlaytime(record, playtime);
                }
            } catch (RuntimeException e) {
                plugin.getSLF4JLogger().warn("Не удалось прочитать статистику игрока {}", player.getName(), e);
            }
            top.addFlag(record, PlayerRecord.FLAG_VANILLA_IMPORTED);
        }

        plugin.playtimeTracker().start(record, now);
        plugin.onlineTicker().add(player);

        // Экономика могла ещё не создать аккаунт — опрашиваем чуть позже.
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                plugin.balanceCollector().poll(player, record);
            }
        }, 20L);
    }

    public void handleQuit(Player player) {
        plugin.onlineTicker().remove(player);
        plugin.killTracker().forget(player.getUniqueId());
        PlayerRecord record = plugin.topManager().get(player.getUniqueId());
        if (record == null) {
            return;
        }
        long now = System.currentTimeMillis();
        plugin.playtimeTracker().finish(record, now);
        plugin.balanceCollector().poll(player, record);
        captureSkin(player, record);
        plugin.topManager().touchLastSeen(record, now);
    }

    /** Сохранить текстуры скина из профиля онлайн-игрока (бесплатно, без запросов в сеть). */
    public void captureSkin(Player player, PlayerRecord record) {
        PlayerProfile profile = player.getPlayerProfile();
        for (ProfileProperty property : profile.getProperties()) {
            if ("textures".equals(property.getName())) {
                if (!Objects.equals(property.getValue(), record.skinValue())) {
                    plugin.topManager().setSkin(record, property.getValue(), property.getSignature());
                    plugin.headCache().onSkinUpdated(record.uuid());
                }
                return;
            }
        }
    }
}
