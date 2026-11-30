package ru.wexsense.client.render;

import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;

/** The rendered world's camera-relative transform, available to the HUD later in the same frame. */
public interface WaypointProjection {
    Vec3 wexsense$projectionEye();
    Matrix4fc wexsense$worldToClip();
}
