package ru.wexsense.client.mixin;

import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import ru.wexsense.client.render.RadarIconRender;

@Mixin(GuiRenderState.class)
abstract class GuiRenderStateMixin {
    @ModifyArg(method = "addBlitToCurrentLayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/state/gui/GuiRenderState$Node;addGuiElement(Lnet/minecraft/client/renderer/state/gui/GuiElementRenderState;)V"))
    private GuiElementRenderState wexsense$filterRadarItem(GuiElementRenderState blit) {
        return RadarIconRender.filterItemBlit(blit);
    }
}
