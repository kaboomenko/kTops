package com.kaboomenko.ktops.top;

import com.kaboomenko.ktops.data.PlayerRecord;
import com.kaboomenko.ktops.data.RowSnapshot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Единственная точка изменения данных игроков. Все методы вызываются из главного потока сервера.
 */
public final class TopManager {

    private final Map<UUID, PlayerRecord> records = new HashMap<>();
    private final EnumMap<TopType, Ranking> rankings = new EnumMap<>(TopType.class);
    private final Set<PlayerRecord> dirty = new LinkedHashSet<>();
    private Set<String> excludedNames;
    private Set<UUID> excludedUuids;

    public TopManager(int baseDepth, boolean hideZero, Set<String> excludedNames, Set<UUID> excludedUuids) {
        this.excludedNames = lower(excludedNames);
        this.excludedUuids = Set.copyOf(excludedUuids);
        for (TopType type : TopType.all()) {
            rankings.put(type, new Ranking(type, baseDepth, hideZero));
        }
    }

    private static Set<String> lower(Set<String> names) {
        Set<String> out = new java.util.HashSet<>();
        for (String n : names) {
            out.add(n.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** Применить новые настройки после reload. */
    public void applySettings(boolean hideZero, Set<String> excludedNames, Set<UUID> excludedUuids) {
        this.excludedNames = lower(excludedNames);
        this.excludedUuids = Set.copyOf(excludedUuids);
        for (Ranking r : rankings.values()) {
            r.setHideZero(hideZero);
        }
        for (PlayerRecord r : records.values()) {
            recomputeHidden(r);
        }
        invalidateAll();
    }

    public void loadAll(Collection<PlayerRecord> loaded) {
        for (PlayerRecord r : loaded) {
            records.put(r.uuid(), r);
            r.setHidden(isExcluded(r));
            if (!r.hidden()) {
                for (Ranking ranking : rankings.values()) {
                    ranking.add(r);
                }
            }
        }
    }

    public PlayerRecord get(UUID uuid) {
        return records.get(uuid);
    }

    public PlayerRecord getOrCreate(UUID uuid, String name) {
        PlayerRecord r = records.get(uuid);
        if (r != null) {
            return r;
        }
        r = new PlayerRecord(uuid, name == null ? uuid.toString().substring(0, 8) : name);
        records.put(uuid, r);
        r.setHidden(isExcluded(r));
        if (!r.hidden()) {
            for (Ranking ranking : rankings.values()) {
                ranking.add(r);
            }
        }
        markDirty(r);
        return r;
    }

    public Collection<PlayerRecord> records() {
        return Collections.unmodifiableCollection(records.values());
    }

    public int recordCount() {
        return records.size();
    }

    public Ranking ranking(TopType type) {
        return rankings.get(type);
    }

    // ---- изменения значений ----

    public void set(TopType type, PlayerRecord r, double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return;
        }
        if (type.value(r) == value) {
            return;
        }
        rankings.get(type).update(r, value);
        markDirty(r);
    }

    public void setBalance(PlayerRecord r, double balance) { set(TopType.BALANCE, r, balance); }
    public void setKills(PlayerRecord r, long kills) { set(TopType.KILLS, r, kills); }
    public void addKills(PlayerRecord r, long delta) { set(TopType.KILLS, r, r.kills() + delta); }
    public void setPlaytime(PlayerRecord r, long millis) { set(TopType.PLAYTIME, r, millis); }
    public void addPlaytime(PlayerRecord r, long deltaMillis) { set(TopType.PLAYTIME, r, r.playtime() + deltaMillis); }

    public void setName(PlayerRecord r, String name) {
        if (name == null || name.equals(r.name())) {
            return;
        }
        r.setName(name);
        markDirty(r);
        boolean wasHidden = r.hidden();
        recomputeHidden(r);
        if (!r.hidden() && !wasHidden) {
            for (Ranking ranking : rankings.values()) {
                ranking.touch(ranking.type().value(r));
            }
        }
    }

    public void setSkin(PlayerRecord r, String value, String signature) {
        if (value == null || value.equals(r.skinValue())) {
            return;
        }
        r.setSkin(value, signature);
        markDirty(r);
    }

    public void touchLastSeen(PlayerRecord r, long now) {
        r.setLastSeen(now);
        markDirty(r);
    }

    public void addFlag(PlayerRecord r, int flag) {
        if (!r.hasFlag(flag)) {
            r.addFlag(flag);
            markDirty(r);
        }
    }

    public void setPermHidden(PlayerRecord r, boolean permHidden) {
        r.setPermHidden(permHidden);
        recomputeHidden(r);
    }

    private void recomputeHidden(PlayerRecord r) {
        boolean hidden = r.permHidden() || isExcluded(r);
        if (hidden == r.hidden()) {
            return;
        }
        r.setHidden(hidden);
        for (Ranking ranking : rankings.values()) {
            if (hidden) {
                ranking.remove(r);
            } else {
                ranking.add(r);
            }
        }
    }

    public boolean isExcluded(PlayerRecord r) {
        return excludedUuids.contains(r.uuid())
                || (r.name() != null && excludedNames.contains(r.name().toLowerCase(Locale.ROOT)));
    }

    // ---- чтение ----

    public Snapshot snapshot(TopType type) {
        return rankings.get(type).snapshot();
    }

    public int placeOf(TopType type, UUID uuid) {
        return rankings.get(type).placeOf(records.get(uuid));
    }

    /** Игроков в топе (при hide-zero-values нулевые не считаются). */
    public int size(TopType type) {
        return rankings.get(type).size();
    }

    /** Обход видимых записей топа по порядку мест. */
    public void forEachVisible(TopType type, Ranking.Visitor visitor) {
        rankings.get(type).forEachVisible(visitor);
    }

    public void setDepth(TopType type, int depth) {
        rankings.get(type).setDepth(depth);
    }

    public void invalidateAll() {
        for (Ranking r : rankings.values()) {
            r.invalidate();
        }
    }

    // ---- сохранение ----

    public void markDirty(PlayerRecord r) {
        dirty.add(r);
    }

    public int dirtyCount() {
        return dirty.size();
    }

    /** Забрать копии изменённых записей для асинхронной записи. */
    public List<RowSnapshot> drainDirty() {
        if (dirty.isEmpty()) {
            return List.of();
        }
        List<RowSnapshot> rows = new ArrayList<>(dirty.size());
        for (PlayerRecord r : dirty) {
            rows.add(r.toRow());
        }
        dirty.clear();
        return rows;
    }

    /** Вернуть записи в очередь после неудачной записи. */
    public void requeueDirty(List<RowSnapshot> rows) {
        for (RowSnapshot row : rows) {
            PlayerRecord r = records.get(row.uuid());
            if (r != null) {
                dirty.add(r);
            }
        }
    }
}
