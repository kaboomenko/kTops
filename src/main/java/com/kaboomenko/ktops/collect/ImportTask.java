package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;

/** Разовый батчевый импорт статистики и балансов всех известных серверу игроков (/ktops import). */
public final class ImportTask {

    private final KTopsPlugin plugin;
    private OfflinePlayer[] players;
    private int index;
    private int processed;
    private UUID requester; // null = консоль

    public ImportTask(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isRunning() {
        return players != null;
    }

    public int total() {
        return players == null ? 0 : players.length;
    }

    public boolean start(CommandSender sender) {
        if (isRunning()) {
            return false;
        }
        players = Bukkit.getOfflinePlayers();
        index = 0;
        processed = 0;
        requester = sender instanceof Player p ? p.getUniqueId() : null;
        return true;
    }

    public void tick() {
        if (players == null) {
            return;
        }
        // На игрока приходится несколько чтений с диска (playerdata, stats, экономика):
        // ограничиваем и количество, и время на тик.
        int end = Math.min(players.length, index + plugin.settings().importBatchPerTick);
        long deadline = System.nanoTime() + (long) (plugin.settings().importMaxMillisPerTick * 1_000_000.0D);
        for (; index < end && System.nanoTime() < deadline; index++) {
            OfflinePlayer op = players[index];
            String name = op.getName();
            if (name == null) {
                continue;
            }
            PlayerRecord record = plugin.topManager().getOrCreate(op.getUniqueId(), name);
            if (op.isOnline()) {
                continue; // онлайн-игроки обрабатываются штатно
            }
            if (!record.hasFlag(PlayerRecord.FLAG_VANILLA_IMPORTED)) {
                try {
                    long kills = op.getStatistic(Statistic.PLAYER_KILLS);
                    long playtime = op.getStatistic(Statistic.PLAY_ONE_MINUTE) * 50L;
                    if (kills > record.kills()) {
                        plugin.topManager().setKills(record, kills);
                    }
                    if (playtime > record.playtime()) {
                        plugin.topManager().setPlaytime(record, playtime);
                    }
                } catch (RuntimeException ignored) {
                    // нет файла статистики — пропускаем
                }
                plugin.topManager().addFlag(record, PlayerRecord.FLAG_VANILLA_IMPORTED);
            }
            plugin.balanceCollector().pollOffline(op, record);
            processed++;
        }
        if (index >= players.length) {
            finish();
        }
    }

    private void finish() {
        int count = processed;
        players = null;
        plugin.getSLF4JLogger().info("Импорт завершён: обработано игроков — {}", count);
        CommandSender target = requester == null ? Bukkit.getConsoleSender() : Bukkit.getPlayer(requester);
        if (target != null) {
            plugin.messages().send(target, "admin.import-done", Placeholder.unparsed("count", Integer.toString(count)));
        }
        requester = null;
    }
}
