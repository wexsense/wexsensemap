package ru.wexsense.client.render;

import net.minecraft.util.Mth;

/** A short, frame-rate-independent filter for the map's shared horizontal origin and heading. */
final class MapMotion {
    private static final double SNAP_DISTANCE_SQUARED = 8 * 8;
    private boolean ready;
    double x, z;
    float yaw;

    void reset() { ready = false; }

    void update(double targetX, double targetZ, float targetYaw, float elapsedTicks) {
        double dx = targetX - x, dz = targetZ - z;
        if (!ready || elapsedTicks >= 4f || dx * dx + dz * dz > SNAP_DISTANCE_SQUARED) {
            x = targetX;
            z = targetZ;
            yaw = targetYaw;
            ready = true;
            return;
        }
        // Roughly a 25 ms half-life; keep the terrain, icons and captions on the same transform.
        double weight = -Math.expm1(-1.4 * Math.max(0, elapsedTicks));
        x += dx * weight;
        z += dz * weight;
        yaw = Mth.wrapDegrees(yaw + Mth.wrapDegrees(targetYaw - yaw) * (float) weight);
    }
}
