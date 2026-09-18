package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.data.PlayerRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/**
 * Полностью отсортированный топ одного типа. Обновление одного игрока — O(log n):
 * запись вынимается из TreeSet, меняется значение, запись возвращается.
 * <p>
 * Версия увеличивается только когда изменение могло затронуть первые {@code depth} мест
 * (значение до или после изменения >= порогового значения последнего места на момент
 * последнего снапшота). Так ресурсоёмкий рендер не запускается из-за игроков вне топа.
 */
public final class Ranking {

    private final TopType type;
    private final TreeSet<PlayerRecord> set;
    private long version = 1L;
    private int depth;
    private boolean hideZero;
    private double threshold = Double.NEGATIVE_INFINITY;
    private Snapshot snapshot;

    public Ranking(TopType type, int depth, boolean hideZero) {
        this.type = type;
        this.depth = Math.max(1, depth);
        this.hideZero = hideZero;
        this.set = new TreeSet<>((a, b) -> {
            int c = Double.compare(type.value(b), type.value(a));
            return c != 0 ? c : a.uuid().compareTo(b.uuid());
        });
        this.snapshot = new Snapshot(type, 0L, List.of());
    }

    public TopType type() { return type; }
    public int size() { return set.size(); }
    public long version() { return version; }
    public int depth() { return depth; }

    public void setDepth(int depth) {
        int d = Math.max(1, depth);
        if (d != this.depth) {
            this.depth = d;
            invalidate();
        }
    }

    public void setHideZero(boolean hideZero) {
        if (hideZero != this.hideZero) {
            this.hideZero = hideZero;
            invalidate();
        }
    }

    /** Принудительно сделать следующий снапшот «новым» (после reload и т.п.). */
    public void invalidate() {
        version++;
        threshold = Double.NEGATIVE_INFINITY;
    }

    public boolean contains(PlayerRecord r) {
        return set.contains(r);
    }

    public void add(PlayerRecord r) {
        if (set.add(r)) {
            touch(type.value(r));
        }
    }

    public void remove(PlayerRecord r) {
        if (set.remove(r)) {
            touch(type.value(r));
        }
    }

    /** Установить новое значение записи (записанной в топ или скрытой — тогда меняется только поле). */
    public void update(PlayerRecord r, double newValue) {
        double old = type.value(r);
        if (old == newValue) {
            return;
        }
        boolean tracked = set.remove(r);
        type.apply(r, newValue);
        if (tracked) {
            set.add(r);
            touch(old);
            touch(newValue);
        }
    }

    /** Отметить изменение записи с данным значением (например, смена ника). */
    public void touch(double value) {
        if (hideZero && value <= 0) {
            return;
        }
        if (value >= threshold) {
            version++;
        }
    }

    /** Текущий срез топа; пересобирается только если версия изменилась. */
    public Snapshot snapshot() {
        if (snapshot.version() == version) {
            return snapshot;
        }
        List<TopEntry> entries = new ArrayList<>(Math.min(depth, set.size()));
        int place = 0;
        for (PlayerRecord r : set) {
            if (place >= depth) {
                break;
            }
            double value = type.value(r);
            if (hideZero && value <= 0) {
                break; // дальше только нули — множество отсортировано по убыванию
            }
            entries.add(new TopEntry(++place, r.uuid(), r.name(), value));
        }
        if (entries.size() >= depth) {
            threshold = entries.get(entries.size() - 1).value();
        } else {
            threshold = hideZero ? 0.0D : Double.NEGATIVE_INFINITY;
        }
        snapshot = new Snapshot(type, version, List.copyOf(entries));
        return snapshot;
    }

    /** Место записи (1 = первое) или -1, если её нет в топе. O(n) сравнений, только по запросу. */
    public int placeOf(PlayerRecord r) {
        if (r == null || !set.contains(r)) {
            return -1;
        }
        if (hideZero && type.value(r) <= 0) {
            return -1;
        }
        return set.headSet(r).size() + 1;
    }
}
