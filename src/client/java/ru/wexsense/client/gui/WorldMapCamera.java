package ru.wexsense.client.gui;

import ru.wexsense.client.config.ConfigStore.MapView;
import ru.wexsense.client.render.WorldMapRenderer.Viewport;

final class WorldMapCamera {
    private static final double LIMIT = 30_000_000;
    static final double MIN_ZOOM = .125, DEFAULT_ZOOM = 2, MAX_ZOOM = 8;
    private double x, z, blocksPerPixel = 1 / DEFAULT_ZOOM;
    private double targetX, targetZ, targetBlocksPerPixel = 1 / DEFAULT_ZOOM;

    Viewport viewport(int width, int height) { return new Viewport(x, z, 1 / blocksPerPixel, width, height); }
    double targetZoom() { return 1 / targetBlocksPerPixel; }

    MapView savedView(Integer caveY) { return new MapView(targetX, targetZ, targetZoom(), caveY); }

    void restore(MapView view) {
        move(view.x(), view.z(), true);
        blocksPerPixel = targetBlocksPerPixel = 1 / Math.clamp(view.zoom(), MIN_ZOOM, MAX_ZOOM);
    }

    void move(double x, double z, boolean snap) {
        targetX = Math.clamp(x, -LIMIT, LIMIT);
        targetZ = Math.clamp(z, -LIMIT, LIMIT);
        if (snap) {
            this.x = targetX;
            this.z = targetZ;
        }
    }

    void drag(double dx, double dz) { move(targetX - dx * blocksPerPixel, targetZ - dz * blocksPerPixel, false); }

    void zoom(Viewport viewport, double px, double py, boolean in) {
        double next = Math.clamp(targetBlocksPerPixel * (in ? .5 : 2), 1 / MAX_ZOOM, 1 / MIN_ZOOM);
        if (next == targetBlocksPerPixel) return;
        targetBlocksPerPixel = next;
        move(viewport.worldX(px) - (px - viewport.width() * .5) * next,
                viewport.worldZ(py) - (py - viewport.height() * .5) * next, false);
    }

    void update(float elapsedMs) {
        // Interpolating inverse zoom and center with the same weight preserves the point under the cursor.
        double weight = -Math.expm1(-elapsedMs / 48.0);
        x = interpolate(x, targetX, weight, .025 * blocksPerPixel);
        z = interpolate(z, targetZ, weight, .025 * blocksPerPixel);
        blocksPerPixel = interpolate(blocksPerPixel, targetBlocksPerPixel, weight, .00001);
    }

    private static double interpolate(double current, double target, double weight, double threshold) {
        return Math.abs(target - current) <= threshold ? target : current + (target - current) * weight;
    }
}
