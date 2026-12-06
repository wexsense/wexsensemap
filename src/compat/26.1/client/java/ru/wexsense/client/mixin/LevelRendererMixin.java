package ru.wexsense.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.state.GameRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.render.WaypointProjection;

// Keep the registered mixin name; the world draw now runs after HUD extraction.
@Mixin(GameRenderer.class)
abstract class LevelRendererMixin implements WaypointProjection {
    @Shadow @Final private GameRenderState gameRenderState;
    @Shadow @Final private Minecraft minecraft;
    @Shadow private float spinningEffectTime, spinningEffectSpeed;
    @Shadow private void bobHurt(CameraRenderState camera, PoseStack pose) { throw new AssertionError(); }
    @Shadow private void bobView(CameraRenderState camera, PoseStack pose) { throw new AssertionError(); }

    @Unique private final Matrix4f wexsense$worldToClip = new Matrix4f();
    @Unique private final PoseStack wexsense$cameraEffects = new PoseStack();
    @Unique private Vec3 wexsense$projectionEye;

    @Inject(method = "extract", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GameRenderer;extractGui(Lnet/minecraft/client/DeltaTracker;ZZ)V"))
    private void wexsense$captureWorldProjection(DeltaTracker time, boolean renderWorld, CallbackInfo callback) {
        var level = gameRenderState.levelRenderState;
        var camera = level.cameraRenderState;
        wexsense$projectionEye = null;
        if (!renderWorld || !camera.initialized || minecraft.level == null || minecraft.player == null) return;

        // Match GameRenderer.renderLevel using this frame's extracted camera/player/options.
        var options = gameRenderState.optionsRenderState;
        wexsense$cameraEffects.setIdentity();
        bobHurt(camera, wexsense$cameraEffects);
        if (options.bobView) bobView(camera, wexsense$cameraEffects);
        wexsense$worldToClip.set(camera.projectionMatrix).mul(wexsense$cameraEffects.last().pose());

        var player = minecraft.player;
        float delta = time.getGameTimeDeltaPartialTick(false);
        float portal = Mth.lerp(delta, player.oPortalEffectIntensity, player.portalEffectIntensity);
        float nausea = player.getEffectBlendFactor(MobEffects.NAUSEA, delta);
        float intensity = Math.max(portal, nausea)
                * options.screenEffectScale * options.screenEffectScale;
        if (intensity > 0) {
            float stretch = 5f / (intensity * intensity + 5f) - intensity * .04f;
            stretch *= stretch;
            float angle = (spinningEffectTime + delta * spinningEffectSpeed) * Mth.DEG_TO_RAD;
            var axis = new Vector3f(0, Mth.SQRT_OF_TWO / 2f, Mth.SQRT_OF_TWO / 2f);
            wexsense$worldToClip.rotate(angle, axis).scale(1f / stretch, 1f, 1f).rotate(-angle, axis);
        }
        wexsense$worldToClip.mul(camera.viewRotationMatrix);
        wexsense$projectionEye = camera.pos;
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
