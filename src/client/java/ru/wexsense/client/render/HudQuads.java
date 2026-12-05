package ru.wexsense.client.render;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;

final class HudQuads {
    private HudQuads() { }

    static TextureSetup pixelTexture(Minecraft client, Identifier id) {
        return texture(client, id, FilterMode.NEAREST);
    }

    static TextureSetup smoothTexture(Minecraft client, Identifier id) {
        return texture(client, id, FilterMode.LINEAR);
    }

    private static TextureSetup texture(Minecraft client, Identifier id, FilterMode mode) {
        var texture = client.getTextureManager().getTexture(id);
        return TextureSetup.singleTexture(texture.getTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(mode));
    }

    static int snapOrigin(float center, int side) {
        return Math.round(center - side * .5f);
    }

    static void smoothSquare(GuiGraphicsExtractor gui, RenderPipeline pipeline, TextureSetup texture, float x, float y,
                             float side, int color) {
        var pose = new Matrix3x2f(gui.pose()).translate(x - side * .5f, y - side * .5f).scale(side);
        var state = new BlitRenderState(pipeline, texture, pose, 0, 0, 1, 1, 0, 1, 0, 1, color, gui.scissorStack.peek());
        if (state.bounds() != null) gui.guiRenderState.addGuiElement(state);
    }

    static void square(GuiGraphicsExtractor gui, RenderPipeline pipeline, TextureSetup texture, float left, float top,
                       int side, float u0, float u1, float v0, float v1, int color) {
        var pose = new Matrix3x2f(gui.pose()).translate(left, top);
        var state = new BlitRenderState(pipeline, texture, pose, 0, 0, side, side,
                u0, u1, v0, v1, color, gui.scissorStack.peek());
        if (state.bounds() != null) gui.guiRenderState.addGuiElement(state);
    }
}
