package ru.wexsense.client.render;

import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.BlitRenderState;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.gui.render.state.GuiItemRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2f;
import org.joml.Matrix3x2fc;
import ru.wexsense.client.WexSenseClient;

public final class RadarIconRender {
    private static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("UV0", VertexFormatElement.UV0)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2)
            .add("Normal", VertexFormatElement.NORMAL)
            .padding(1)
            .build();
    static final RenderPipeline RECT_PORTRAIT = RenderPipelines.register(pipeline("radar_rect_portrait").build());
    static final RenderPipeline PLAYER_PORTRAIT = RenderPipelines.register(pipeline("radar_player_portrait")
            .withShaderDefine("RADAR_SKIN_OVERLAY")
            .build());
    static final RenderPipeline PROJECTED_PORTRAIT = RenderPipelines.register(pipeline("radar_projected_portrait")
            .withShaderDefine("RADAR_PROJECTED_PORTRAIT")
            .build());
    static final RenderPipeline WARDEN_PORTRAIT = RenderPipelines.register(pipeline("warden_portrait")
            .withShaderDefine("RADAR_PROJECTED_PORTRAIT")
            .withShaderDefine("RADAR_WARDEN")
            .build());
    private static final RenderPipeline ITEM = RenderPipelines.register(pipeline("radar_item")
            .withShaderDefine("RADAR_PREMULTIPLIED")
            .withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
            .build());

    private RadarIconRender() { }

    private static RenderPipeline.Builder pipeline(String name) {
        return RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                .withLocation(WexSenseClient.id("pipeline/" + name))
                .withVertexShader(WexSenseClient.id("core/radar_portrait"))
                .withFragmentShader(WexSenseClient.id("core/radar_portrait"))
                .withVertexFormat(FORMAT, VertexFormat.Mode.QUADS);
    }

    static void drawItem(GuiGraphics gui, Minecraft client, ItemStack stack, int side, int seed) {
        if (stack.isEmpty()) return;
        var model = new TrackingItemStackRenderState();
        client.getItemModelResolver().updateForTopItem(model, stack, ItemDisplayContext.GUI, client.level, null, seed);
        var pose = new ItemPose(gui.pose(), side);
        gui.guiRenderState.submitItem(new GuiItemRenderState(stack.getItem().getName().toString(), pose, model,
                0, 0, gui.scissorStack.peek()));
    }

    /** Replace only our item blits, after vanilla has rendered the model and chosen its atlas slot. */
    public static GuiElementRenderState filterItemBlit(GuiElementRenderState element) {
        if (!(element instanceof BlitRenderState blit) || !(blit.pose() instanceof ItemPose)
                || blit.pipeline() != RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA) return element;
        return new ItemBlit(blit);
    }

    // Both vanilla atlas and oversized-item blits keep this exact pose; it's not part of the model cache key.
    private static final class ItemPose extends Matrix3x2f {
        final float pad;
        ItemPose(Matrix3x2fc pose, int side) {
            super(pose);
            scale(side / 16f);
            // Radar icons are axis-aligned and use physical pixels, irrespective of GUI scale.
            pad = 16f / side;
        }
    }

    private record ItemBlit(BlitRenderState blit) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return ITEM; }
        @Override public TextureSetup textureSetup() { return blit.textureSetup(); }
        @Override public ScreenRectangle scissorArea() { return blit.scissorArea(); }
        @Override public ScreenRectangle bounds() {
            int pad = (int) Math.ceil(((ItemPose) blit.pose()).pad);
            var bounds = new ScreenRectangle(blit.x0() - pad, blit.y0() - pad,
                    blit.x1() - blit.x0() + 2 * pad, blit.y1() - blit.y0() + 2 * pad).transformMaxBounds(blit.pose());
            bounds = new ScreenRectangle(bounds.left(), bounds.top(), bounds.width() + 1, bounds.height() + 1);
            return scissorArea() == null ? bounds : bounds.intersection(scissorArea());
        }

        @Override
        public void buildVertices(VertexConsumer consumer) {
            float pad = ((ItemPose) blit.pose()).pad;
            float du = (blit.u1() - blit.u0()) * pad / (blit.x1() - blit.x0());
            float dv = (blit.v1() - blit.v0()) * pad / (blit.y1() - blit.y0());
            var texels = Texels.of(textureSetup(), blit.u0(), blit.v0(), blit.u1(), blit.v1());
            float x0 = blit.x0() - pad, x1 = blit.x1() + pad, y0 = blit.y0() - pad, y1 = blit.y1() + pad;
            float u0 = blit.u0() - du, u1 = blit.u1() + du, v0 = blit.v0() - dv, v1 = blit.v1() + dv;
            vertex(consumer, texels, x0, y0, u0, v0);
            vertex(consumer, texels, x0, y1, u0, v1);
            vertex(consumer, texels, x1, y1, u1, v1);
            vertex(consumer, texels, x1, y0, u1, v0);
        }

        private void vertex(VertexConsumer consumer, Texels texels, float x, float y, float u, float v) {
            texels.write(consumer.addVertexWith2DPose(blit.pose(), x, y).setUv(u, v).setColor(blit.color()))
                    .setNormal(0, 0, 0);
        }
    }

    // UV1/UV2 carry inclusive texel bounds so neither filtering nor alpha can leak between atlas regions.
    record Texels(int x0, int y0, int x1, int y1) {
        static Texels of(TextureSetup texture, float u0, float v0, float u1, float v1) {
            var view = texture.texure0();
            int width = view.getWidth(0), height = view.getHeight(0);
            int x = Math.clamp(Math.round(Math.min(u0, u1) * width), 0, width - 1);
            int y = Math.clamp(Math.round(Math.min(v0, v1) * height), 0, height - 1);
            return new Texels(x, y, Math.clamp(Math.round(Math.max(u0, u1) * width) - 1, x, width - 1),
                    Math.clamp(Math.round(Math.max(v0, v1) * height) - 1, y, height - 1));
        }

        VertexConsumer write(VertexConsumer vertex) {
            return vertex.setUv1(x0, y0).setUv2(x1, y1);
        }
    }
}
