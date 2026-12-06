package ru.wexsense.client.mixin;

import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.util.SmoothDouble;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.WexSenseClient;

@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
    @Inject(method = "onScroll", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/ScrollWheelHandler;onMouseScroll(DD)Lorg/joml/Vector2i;"), cancellable = true)
    private void wexsense$onZoomScroll(long window, double horizontal, double vertical, CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        var hud = WexSenseClient.hud();
        // This point is in the gameplay branch, before vanilla scroll accumulation or slot changes.
        if (hud != null && hud.scrollZoom(client, vertical)) callback.cancel();
    }

    @Shadow private double xpos, ypos, accumulatedDX, accumulatedDY;
    @Shadow @Final private SmoothDouble smoothTurnX, smoothTurnY;

    @Inject(method = "onButton", at = @At("HEAD"))
    private void wexsense$onMiddleRelease(long window, MouseButtonInfo button, int action, CallbackInfo callback) {
        var hud = WexSenseClient.hud();
        if (hud != null && button.button() == InputConstants.MOUSE_BUTTON_MIDDLE && action == InputConstants.RELEASE
                && window != 0 && window == Minecraft.getInstance().getWindow().handle()) hud.middleRelease();
    }

    @WrapWithCondition(method = "onButton", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/KeyMapping;click(Lcom/mojang/blaze3d/platform/InputConstants$Key;)V"))
    private boolean wexsense$allowButtonClick(InputConstants.Key key) {
        var hud = WexSenseClient.hud();
        // Keep vanilla's press/release state (including when zoom itself is bound to middle mouse),
        // but don't queue pick-block or a waypoint deletion click for a captured drag.
        if (hud == null || !key.equals(InputConstants.Type.MOUSE.getOrCreate(InputConstants.MOUSE_BUTTON_MIDDLE))
                || !hud.middlePress(Minecraft.getInstance())) return true;
        accumulatedDX = accumulatedDY = 0;
        smoothTurnX.reset();
        smoothTurnY.reset();
        return false;
    }

    @Inject(method = "onMove", at = @At(value = "FIELD",
            target = "Lnet/minecraft/client/MouseHandler;accumulatedDX:D", opcode = Opcodes.GETFIELD, ordinal = 0),
            cancellable = true)
    private void wexsense$onMapDrag(long window, double x, double y, double dx, double dy, CallbackInfo callback) {
        var hud = WexSenseClient.hud();
        // This is the grabbed-mouse branch: SDL's relative motion drives the camera, not x/y.
        if (hud != null && hud.dragMap(Minecraft.getInstance(), dx, dy)) {
            xpos = x;
            ypos = y;
            callback.cancel();
        }
    }
}
