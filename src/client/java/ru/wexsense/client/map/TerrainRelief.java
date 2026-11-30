package ru.wexsense.client.map;

/** Packed heightfield and worker-side shading. No world access. */
final class TerrainRelief {
    static final int TILE_SIDE = 16;
    static final int SUN_REACH = 4;
    // The northwest horizon needs four extra columns; the normal needs one on the other edges.
    static final int SAMPLE_SIDE = SUN_REACH + TILE_SIDE + 1;
    static final int HEIGHT_UNIT = 16;
    static final int LAND = 0, CANOPY = 1, WATER = 2, LAVA = 3;
    // Minecraft's valid world heights are far from these sentinels at the packed height limit.
    static final int NO_SAMPLE = Integer.MIN_VALUE, CAVE_ROCK = NO_SAMPLE + 1, CAVE_SHAFT = NO_SAMPLE + 2;
    static final int ROCK_INDEX = 1, WALL_INDEX = 2, SHAFT_INDEX = 3;
    // Two blocks of headroom allow a floor up to three blocks above the focus. Look farther down for drops.
    static final int CAVE_ABOVE = 4, CAVE_BELOW = 7;
    private static final int DEPTH_SHIFT = 2, HEIGHT_SHIFT = 5;

    private TerrainRelief() { }

    static int pack(int height, int surface, int depth) {
        return height << HEIGHT_SHIFT | depth << DEPTH_SHIFT | surface;
    }

    static int surface(int sample) { return sample & 3; }
    static int depth(int sample) { return (sample >> DEPTH_SHIFT) & 7; }
    private static int height(int sample) { return sample >> HEIGHT_SHIFT; }

    static int index(int x, int z) {
        return (z + SUN_REACH) * SAMPLE_SIDE + x + SUN_REACH;
    }

    static float shade(int[] raw, int i, boolean depth) {
        int sample = raw[i], surface = surface(sample);
        double scale = depth || surface == CANOPY ? 0.35 : 0.60;
        double dx = scale * gradient(raw, i, surface, 1, SAMPLE_SIDE);
        double dz = scale * gradient(raw, i, surface, SAMPLE_SIDE, 1);
        // Lambertian relief with northwest light at 35 degrees, normalized so level land stays neutral.
        double light = (1 + dx + dz) / Math.sqrt(1 + dx * dx + dz * dz);
        if (depth) {
            // Fixed ambient outline underground; a wall isn't a roof-height sample or a sunlight caster.
            if (borders(raw, i, CAVE_ROCK) || borders(raw, i, CAVE_SHAFT)) light -= 0.18;
            return TerrainPalette.relief(light, true);
        }
        if (surface == CANOPY) {
            // Keep the soft outline without turning a foliage/land height gap into a cliff.
            if (differentSurface(raw[i - 1], CANOPY) || differentSurface(raw[i + 1], CANOPY)
                    || differentSurface(raw[i - SAMPLE_SIDE], CANOPY) || differentSurface(raw[i + SAMPLE_SIDE], CANOPY)) {
                light -= 0.15;
            }
        }
        double beforeShadow = light;
        if (surface == CANOPY) {
            light -= 0.27 * shadow(raw, i, height(sample));
        } else if (surface == LAND) {
            int y = height(sample);
            light -= 0.48 * shadow(raw, i, y);
            // A one-block ledge can be too short to cast a horizon shadow, but its shaded
            // foot should still read as a contour line. Blend a lone step more softly.
            int west = raw[i - 1], north = raw[i - SAMPLE_SIDE];
            boolean westStep = sameSurface(west, LAND) && height(west) - y >= HEIGHT_UNIT;
            boolean northStep = sameSurface(north, LAND) && height(north) - y >= HEIGHT_UNIT;
            if (westStep || northStep) light = Math.min(light, westStep && northStep ? 0.53 : 0.75);
        }
        // Ease only the darkening from cast shadows and shaded ledge feet. Adjusting the
        // light before quantization would either do nothing or jump to a whole lighter band.
        float shaded = TerrainPalette.relief(light, false);
        return shaded + 0.08f * (TerrainPalette.relief(beforeShadow, false) - shaded);
    }

    private static double gradient(int[] raw, int i, int surface, int axis, int crossAxis) {
        // A 3x3 Sobel-style derivative averages along the cross-axis, weighting the center row twice.
        double sum = 0;
        int weights = 0;
        for (int row = -1; row <= 1; row++) {
            int center = i + row * crossAxis;
            int before = raw[center - axis], after = raw[center + axis];
            boolean hasBefore = sameSurface(before, surface), hasAfter = sameSurface(after, surface);
            if (!hasBefore && !hasAfter) continue;
            int middle = raw[center];
            if ((!hasBefore || !hasAfter) && !sameSurface(middle, surface)) continue;
            int low = height(hasBefore ? before : middle), high = height(hasAfter ? after : middle);
            double slope = (high - low) / (double) (hasBefore && hasAfter ? 2 * HEIGHT_UNIT : HEIGHT_UNIT);
            int weight = row == 0 ? 2 : 1;
            sum += weight * Math.clamp(slope, -3.0, 3.0);
            weights += weight;
        }
        return weights == 0 ? 0 : sum / weights;
    }

    private static double shadow(int[] raw, int i, int y) {
        double center = 0, westSide = 0, northSide = 0;
        for (int step = 1; step <= SUN_REACH; step++) {
            int nw = i - step * (SAMPLE_SIDE + 1);
            int rise = step * HEIGHT_UNIT; // At this angle the ray rises one block per NW diagonal step.
            double fade = 1 - (step - 1) * 0.12;
            center = Math.max(center, occlusion(raw[nw], y, rise) * fade);
            westSide = Math.max(westSide, occlusion(raw[nw + SAMPLE_SIDE], y, rise - HEIGHT_UNIT / 2) * fade);
            northSide = Math.max(northSide, occlusion(raw[nw + 1], y, rise - HEIGHT_UNIT / 2) * fade);
        }
        // Blend the center ray with its two flanks so a one-column obstacle doesn't cast a hard diagonal stripe.
        return (center + westSide + northSide) / 3;
    }

    private static double occlusion(int caster, int y, int rise) {
        // Water, lava, missing chunks, and tree crowns aren't solid-land shadow casters.
        if (!sameSurface(caster, LAND)) return 0;
        int clearance = height(caster) - y - rise - HEIGHT_UNIT / 4;
        return Math.clamp(clearance / (1.5 * HEIGHT_UNIT), 0.0, 1.0);
    }

    static int caveIndex(int[] raw, int i) {
        return switch (raw[i]) {
            case CAVE_SHAFT -> SHAFT_INDEX;
            case CAVE_ROCK -> isCaveOpen(raw[i - 1]) || isCaveOpen(raw[i + 1])
                    || isCaveOpen(raw[i - SAMPLE_SIDE]) || isCaveOpen(raw[i + SAMPLE_SIDE]) ? WALL_INDEX : ROCK_INDEX;
            default -> 0;
        };
    }

    private static boolean borders(int[] raw, int i, int sample) {
        return raw[i - 1] == sample || raw[i + 1] == sample
                || raw[i - SAMPLE_SIDE] == sample || raw[i + SAMPLE_SIDE] == sample;
    }

    private static boolean isCaveOpen(int sample) {
        return sample != NO_SAMPLE && sample != CAVE_ROCK;
    }

    private static boolean sameSurface(int sample, int surface) {
        return isCaveOpen(sample) && sample != CAVE_SHAFT && surface(sample) == surface;
    }

    private static boolean differentSurface(int sample, int surface) {
        return sample != NO_SAMPLE && surface(sample) != surface;
    }

    // Incremental bottom-up search over a bounded Y band. Prefer the closest usable opening over
    // the first block in a slice. Keep one candidate per column, independent of tile position.
    static final class CaveColumn {
        static final int OPEN = 0, FLOOR = 1, WET_WATER = 2, WET_LAVA = 3;
        private static final int MAX_OPEN_DISTANCE = 3;
        private int support, supportY, waterDepth, openCount;
        private int best, bestY, bestDistance, bestWaterDepth;

        void reset() {
            support = CAVE_SHAFT;
            supportY = bestY = 0;
            best = CAVE_ROCK;
            bestDistance = Integer.MAX_VALUE;
            waterDepth = openCount = bestWaterDepth = 0;
        }

        void accept(int y, int focusY, int kind) {
            if (kind == OPEN) {
                acceptAir(y, y, focusY);
                return;
            }
            support = kind;
            supportY = y;
            openCount = 0;
            waterDepth = kind == WET_WATER ? Math.min(8, waterDepth + 1) : 0;
            // An underground river may completely fill its channel. Compare the underlying
            // fluid blocks by distance, but only within the same tolerance as nearby dry passages.
            if (isFluid(kind)) offer(kind, Math.abs(y - focusY));
        }

        void acceptAir(int low, int high, int focusY) {
            // Require two consecutive clear blocks to avoid showing pockets in otherwise solid rock.
            if (openCount + high - low + 1 >= 2) {
                int first = low - (openCount == 1 ? 1 : 0);
                int distance = Math.max(0, Math.max(first - focusY, focusY - high));
                // A pool further below can define the bottom of an open drop, but shouldn't be
                // drawn as a river on the player's level merely because the air above reaches it.
                offer(isFluid(support) && Math.abs(supportY - focusY) > MAX_OPEN_DISTANCE ? CAVE_SHAFT : support, distance);
            }
            openCount = Math.min(2, openCount + high - low + 1);
            // Keep the preceding water run available while traversing the air above it.
        }

        int result() { return best; }
        int y() { return bestY; }
        int depth() { return bestWaterDepth; }

        private static boolean isFluid(int kind) { return kind == WET_WATER || kind == WET_LAVA; }

        private void offer(int kind, int distance) {
            if (distance > MAX_OPEN_DISTANCE) return;
            // On a tie prefer a real floor to a drop, then the higher of stacked floors or fluids.
            if (distance < bestDistance || (distance == bestDistance && kind != CAVE_SHAFT)) {
                best = kind;
                bestY = supportY;
                bestDistance = distance;
                bestWaterDepth = Math.max(0, waterDepth - 1);
            }
        }
    }
}
