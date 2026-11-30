package ru.wexsense.client.map;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import net.minecraft.core.SectionPos;

/** Lazily classified blocks shared by all cave scans, including their neighboring chunk columns. */
final class CaveSectionCache {
    private static final int MAX_SECTIONS = 1024;
    private final Long2ObjectLinkedOpenHashMap<byte[]> sections = new Long2ObjectLinkedOpenHashMap<>();

    byte[] section(int x, int y, int z) {
        long key = SectionPos.asLong(x, y, z);
        byte[] samples = sections.getAndMoveToLast(key);
        if (samples != null) return samples;
        if (sections.size() == MAX_SECTIONS) sections.removeFirst();
        samples = new byte[16 * 16 * 16];
        sections.put(key, samples);
        return samples;
    }

    static int index(int x, int y, int z) {
        return ((z & 15) << 8) | ((x & 15) << 4) | (y & 15);
    }

    void invalidate(int x, int y, int z) {
        byte[] samples = sections.get(SectionPos.asLong(x >> 4, y >> 4, z >> 4));
        if (samples != null) samples[index(x, y, z)] = 0;
    }

    void clearChunk(int x, int z, int minY, int maxY) {
        if (sections.isEmpty()) return;
        for (int y = minY >> 4; y <= maxY >> 4; y++) sections.remove(SectionPos.asLong(x, y, z));
    }

    void clear() { sections.clear(); }
}
