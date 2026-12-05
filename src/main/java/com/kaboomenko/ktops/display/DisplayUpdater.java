package com.kaboomenko.ktops.display;

import com.kaboomenko.ktops.KTopsPlugin;
import com.kaboomenko.ktops.top.Snapshot;
import com.kaboomenko.ktops.top.TopType;

import java.util.Arrays;
import java.util.List;

/**
 * Единственная периодическая задача отрисовки: если версия топа не изменилась — ничего не делает.
 * Каждый дисплей дополнительно сам сравнивает свой последний отрисованный текст.
 */
public final class DisplayUpdater {

    private final KTopsPlugin plugin;
    private final long[] lastVersion = new long[TopType.all().length];
    private long lastDecorVersion = -1L;
    private int healCounter;

    public DisplayUpdater(KTopsPlugin plugin) {
        this.plugin = plugin;
        reset();
    }

    public void reset() {
        Arrays.fill(lastVersion, -1L);
        lastDecorVersion = -1L;
    }

    public void tick() {
        DisplayRegistry registry = plugin.displayRegistry();
        // Раз в ~10 обновлений проверяем, не удалил ли кто-то наши сущности.
        if (++healCounter >= 10) {
            healCounter = 0;
            registry.healAll();
        }
        long now = System.currentTimeMillis();
        // Подгрузился или изменился чей-то ранг/титул: перерисовать всё (каждый дисплей сам
        // сравнит подпись и пересоздаст текст, только если это касается его мест).
        long decorVersion = plugin.decor().version();
        boolean decorChanged = decorVersion != lastDecorVersion;
        lastDecorVersion = decorVersion;
        for (TopType type : TopType.all()) {
            List<AbstractDisplay> list = registry.byType(type);
            if (list.isEmpty()) {
                continue;
            }
            // Повтор запроса скина не зависит от изменений топа.
            for (AbstractDisplay d : list) {
                if (d instanceof StandDisplay stand) {
                    stand.retryHeadIfDue(now);
                }
            }
            Snapshot snapshot = plugin.topManager().snapshot(type);
            if (snapshot.version() == lastVersion[type.ordinal()] && !decorChanged) {
                continue;
            }
            lastVersion[type.ordinal()] = snapshot.version();
            for (AbstractDisplay d : list) {
                if (d.isSpawned()) {
                    d.render(snapshot);
                }
            }
        }
    }
}
