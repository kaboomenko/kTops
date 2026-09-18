package com.kaboomenko.ktops.collect;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.data.PlayerRecord;

/** Учёт наигранного времени по сессиям: начисляется батчами (OnlineTicker) и при выходе. */
public final class PlaytimeTracker {

    private final KTopsPlugin plugin;

    public PlaytimeTracker(KTopsPlugin plugin) {
        this.plugin = plugin;
    }

    public void start(PlayerRecord record, long now) {
        record.setSessionStart(now);
        record.setLastPlaytimeApply(now);
    }

    /** Начислить время, прошедшее с последнего начисления. */
    public void apply(PlayerRecord record, long now) {
        if (!record.isOnlineSession()) {
            return;
        }
        long delta = now - record.lastPlaytimeApply();
        if (delta <= 0L) {
            return;
        }
        record.setLastPlaytimeApply(now);
        if (plugin.settings().playtimeEnabled) {
            plugin.topManager().addPlaytime(record, delta);
        }
    }

    public void finish(PlayerRecord record, long now) {
        apply(record, now);
        record.setSessionStart(-1L);
    }
}
