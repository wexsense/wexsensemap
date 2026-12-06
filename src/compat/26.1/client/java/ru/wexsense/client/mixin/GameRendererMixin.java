package ru.wexsense.client.mixin;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.wexsense.client.gui.WorldMapScreen;
import ru.wexsense.client.render.BackdropCopy;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
    @Shadow @Final private Minecraft minecraft;

    @ModifyVariable(method = {"extract", "render"}, at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private boolean wexsense$skipHiddenWorld(boolean renderWorld) {
        return renderWorld && !(minecraft.screen instanceof WorldMapScreen);
    }

    @Inject(method = "extract", at = @At("HEAD"))
    private void wexsense$beginGlassFrame(DeltaTracker time, boolean renderWorld, CallbackInfo callback) {
        BackdropCopy.beginFrame();
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void wexsense$captureWorldBeforeGui(CallbackInfo callback) {
        BackdropCopy.capture(minecraft.getMainRenderTarget());
    }
}
