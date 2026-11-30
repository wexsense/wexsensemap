package ru.wexsense.client.map;

/** Bounded revision history shared by the client tick and HUD draw on the client thread. */
final class AtlasChanges {
    private static final int HISTORY = 512;
    private int[] slots;
    private boolean enabled;
    private long revision, fullRevision;

    long revision() { return revision; }

    void enable(boolean enabled) {
        if (enabled && !this.enabled) {
            if (slots == null) slots = new int[HISTORY];
            fullRevision = revision; // Changes while disabled were not recorded.
        }
        this.enabled = enabled;
    }

    void full() { fullRevision = ++revision; }

    void tile(int x, int z) {
        if (enabled) {
            slots[(int) revision & (HISTORY - 1)] = TerrainMap.atlasSlot(z) * TerrainMap.SIDE + TerrainMap.atlasSlot(x);
        }
        revision++;
    }

    boolean collect(long since, int[] rows) {
        if (!enabled || since < fullRevision || since > revision || revision - since > HISTORY) return false;
        for (long i = since; i < revision; i++) {
            int slot = slots[(int) i & (HISTORY - 1)];
            rows[slot / TerrainMap.SIDE] |= 1 << (slot % TerrainMap.SIDE);
        }
        return true;
    }
}
