package ru.wexsense.client.mixin;

import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.render.WaypointProjection;

@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin implements WaypointProjection {
    @Unique private final Matrix4f wexsense$worldToClip = new Matrix4f();
    @Unique private Vec3 wexsense$projectionEye;

    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void wexsense$captureWorldProjection(GraphicsResourceAllocator allocator, DeltaTracker time,
                                                 boolean blockOutline, Camera camera, Matrix4f view,
                                                 Matrix4f projection, Matrix4f cullProjection, GpuBufferSlice fog,
                                                 Vector4f fogColor, boolean renderSky, CallbackInfo callback) {
        // Capture the draw matrix, not the culling/hand matrix or a second FOV evaluation in the HUD.
        projection.mul(view, wexsense$worldToClip);
        wexsense$projectionEye = camera.position();
    }

    @Override
    public Vec3 wexsense$projectionEye() {
        return wexsense$projectionEye;
    }

    @Override
    public Matrix4fc wexsense$worldToClip() {
        return wexsense$worldToClip;
    }
}
