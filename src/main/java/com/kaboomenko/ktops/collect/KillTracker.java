package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Счётчик убийств игроков: одно событие смерти = +1 убийце. */
public final class KillTracker implements Listener {

    private record LastKill(UUID victim, long time) {
    }

    private final KTopsPlugin plugin;
    private final Map<UUID, LastKill> lastKills = new HashMap<>();

    public KillTracker(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (!plugin.settings().killsEnabled) {
            return;
        }
        Player victim = event.getEntity();
        Player killer = victim.getKiller();
        if (killer == null || killer.getUniqueId().equals(victim.getUniqueId())) {
            return;
        }
        int cooldown = plugin.settings().sameVictimCooldownSeconds;
        if (cooldown > 0) {
            long now = System.currentTimeMillis();
            LastKill last = lastKills.get(killer.getUniqueId());
            if (last != null && last.victim().equals(victim.getUniqueId()) && now - last.time() < cooldown * 1000L) {
                return;
            }
            lastKills.put(killer.getUniqueId(), new LastKill(victim.getUniqueId(), now));
        }
        PlayerRecord record = plugin.topManager().getOrCreate(killer.getUniqueId(), killer.getName());
        plugin.topManager().addKills(record, 1L);
    }

    public void forget(UUID uuid) {
        lastKills.remove(uuid);
    }
}
