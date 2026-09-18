package com.kaboomenko.ktops.display;

import org.bukkit.Chunk;

/**
 * Ключ чанка (имя мира + упакованные координаты) для индекса дисплеев.
 * Имя, а не UID, чтобы индексировать дисплеи в мирах, которые ещё не загружены.
 */
public record ChunkKey(String world, long key) {

    public static ChunkKey of(String world, double x, double z) {
        int cx = ((int) Math.floor(x)) >> 4;
        int cz = ((int) Math.floor(z)) >> 4;
        return new ChunkKey(world, Chunk.getChunkKey(cx, cz));
    }

    public static ChunkKey of(Chunk chunk) {
        return new ChunkKey(chunk.getWorld().getName(), chunk.getChunkKey());
    }
}
