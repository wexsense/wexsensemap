package ru.wexsense.client.map;

import net.minecraft.util.ARGB;

/** Applies relief to texture colors without changing the color of flat daylight terrain. */
final class TerrainPalette {
    static final int SOLID_ROCK = 0xff242932;
    private static final float[] SURFACE_RELIEF = {.48f, .68f, 1f, 1.06f};
    private static final float[] CAVE_RELIEF = {.81f, .89f, 1f, 1.04f};

    private TerrainPalette() { }

    static float relief(double light, boolean depth) {
        int band = light >= 1.12 ? 3 : light >= 0.90 ? 2 : light >= 0.60 ? 1 : 0;
        return (depth ? CAVE_RELIEF : SURFACE_RELIEF)[band];
    }

    static int water(int color, int depth) {
        return ARGB.scaleRGB(color, 1f - .065f * depth);
    }

    static int cave(int index, int materialColor) {
        if (index == TerrainRelief.SHAFT_INDEX) return TerrainMap.CAVE_SHAFT_COLOR;
        int rock = materialColor != 0 ? materialColor : 0xff808080;
        // Keep wall material at the edge of a passage. Solid interiors have a single color.
        return switch (index) {
            case TerrainRelief.ROCK_INDEX -> SOLID_ROCK;
            case TerrainRelief.WALL_INDEX -> ARGB.scaleRGB(rock, .55f);
            default -> 0;
        };
    }
}
