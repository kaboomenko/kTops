package com.kaboomenko.ktops.top;

import java.util.List;

/** Неизменяемый срез первых N мест топа. version совпадает с версией Ranking на момент построения. */
public record Snapshot(TopType type, long version, List<TopEntry> entries) {

    public TopEntry entry(int place) {
        return place >= 1 && place <= entries.size() ? entries.get(place - 1) : null;
    }

    public int size() {
        return entries.size();
    }
}
