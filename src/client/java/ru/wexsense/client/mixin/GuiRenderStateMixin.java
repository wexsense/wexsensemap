package ru.wexsense.client.mixin;

import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.gui.render.state.GuiRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import ru.wexsense.client.render.RadarIconRender;

@Mixin(GuiRenderState.class)
abstract class GuiRenderStateMixin {
    @ModifyArg(method = "submitBlitToCurrentLayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/state/GuiRenderState$Node;submitGuiElement(Lnet/minecraft/client/gui/render/state/GuiElementRenderState;)V"))
    private GuiElementRenderState wexsense$filterRadarItem(GuiElementRenderState blit) {
        return RadarIconRender.filterItemBlit(blit);
    }
}
