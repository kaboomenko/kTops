package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import org.bukkit.entity.Player;

import java.util.ArrayList;

/**
 * Round-robin по онлайн-игрокам: каждый тик обрабатывается небольшой батч
 * (баланс через Vault + начисление времени). При 300 игроках и батче 15
 * каждый игрок обновляется раз в секунду при стоимости в микросекунды на тик.
 */
public final class OnlineTicker {

    private final KTopsPlugin plugin;
    private final ArrayList<Player> players = new ArrayList<>();
    private int cursor;

    public OnlineTicker(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    public void add(Player player) {
        if (!players.contains(player)) {
            players.add(player);
        }
    }

    public void remove(Player player) {
        players.remove(player);
        if (cursor >= players.size()) {
            cursor = 0;
        }
    }

    public int size() {
        return players.size();
    }

    public void tick(long now) {
        int size = players.size();
        if (size == 0) {
            return;
        }
        int batch = Math.min(size, plugin.settings().onlineBatchPerTick);
        PlaytimeTracker playtime = plugin.playtimeTracker();
        BalanceCollector balance = plugin.balanceCollector();
        boolean pollBalance = balance.isAvailable()
                && (!balance.isEssentialsHooked() || plugin.settings().pollOnlineWhenEssentialsHooked);
        for (int i = 0; i < batch; i++) {
            if (cursor >= players.size()) {
                cursor = 0;
            }
            Player player = players.get(cursor++);
            PlayerRecord record = plugin.topManager().get(player.getUniqueId());
            if (record == null) {
                continue;
            }
            playtime.apply(record, now);
            if (pollBalance) {
                balance.poll(player, record);
            }
        }
    }
}
