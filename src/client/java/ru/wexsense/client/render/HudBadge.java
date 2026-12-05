package ru.wexsense.client.render;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import org.joml.Matrix3x2f;
import ru.wexsense.client.WexSenseClient;

/** Rounded panel in physical HUD pixels, with one pixel of room for edge coverage. */
final class HudBadge {
    private static final RenderPipeline CLIPPED = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/map_caption_badge"))
            .withVertexShader(WexSenseClient.id("core/map_caption"))
            .withFragmentShader(WexSenseClient.id("core/rounded_badge"))
            .withShaderDefine("CLIP_TO_MAP")
            .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build());
    private static final RenderPipeline GLASS = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/caption_glass"))
            .withVertexShader(WexSenseClient.id("core/map_caption"))
            .withFragmentShader(WexSenseClient.id("core/caption_glass"))
            .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build());
    // Nameplates render badge and text as one element; the shader picks the material per quad.
    static final RenderPipeline CAPTION_SOLID_TEXT = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/caption_solid_text"))
            .withVertexShader(WexSenseClient.id("core/map_caption"))
            .withFragmentShader(WexSenseClient.id("core/caption_text"))
            .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .build());
    static final RenderPipeline CAPTION_GLASS_TEXT = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/caption_glass_text"))
            .withVertexShader(WexSenseClient.id("core/map_caption"))
            .withFragmentShader(WexSenseClient.id("core/caption_text"))
            .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
            .withShaderDefine("TERRAIN_GLASS")
            .build());
    private static final RenderPipeline BADGE_TINT = badgePipeline("waypoint_glass_tint", false);
    private static final RenderPipeline BADGE_SCENE = badgePipeline("waypoint_glass_scene", true, "SCENE_GLASS");
    private static final RenderPipeline BADGE_TERRAIN = badgePipeline("waypoint_glass_terrain", true, "TERRAIN_GLASS");
    private static final RenderPipeline PILL_TERRAIN = badgePipeline("distance_glass_terrain", true, "TERRAIN_GLASS", "OVER_SCENE");
    private static final RenderPipeline LIQUID_TINT = badgePipeline("liquid_glass_tint", false, "LIQUID_GLASS");
    private static final RenderPipeline LIQUID_TERRAIN = badgePipeline("liquid_glass_terrain", true, "LIQUID_GLASS", "TERRAIN_GLASS");
    static final int LIQUID_TINT_COLOR = 0xc40a0a0a;
    private static final RenderPipeline MAP_PLATE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/world_map_plate"))
            .withVertexShader(WexSenseClient.id("core/waypoint_glass"))
            .withFragmentShader(WexSenseClient.id("core/world_map_plate"))
            .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS).build());

    private static RenderPipeline badgePipeline(String name, boolean textured, String... defines) {
        var builder = RenderPipeline.builder(textured ? RenderPipelines.GUI_TEXTURED_SNIPPET : RenderPipelines.GUI_SNIPPET)
                .withLocation(WexSenseClient.id("pipeline/" + name))
                .withVertexShader(WexSenseClient.id("core/waypoint_glass"))
                .withFragmentShader(WexSenseClient.id("core/waypoint_glass"))
                .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS);
        for (String define : defines) builder.withShaderDefine(define);
        return RenderPipelines.register(builder.build());
    }

    /** Affine transform from physical HUD pixels to the scene crop or map atlas. */
    record Glass(TextureSetup textures, float x, float y, float u, float v,
                 float ux, float uy, float vx, float vy, float shade, MapClip clip) {
        Glass clipped(MapClip mask) { return new Glass(textures, x, y, u, v, ux, uy, vx, vy, shade, mask); }
    }

    private HudBadge() { }

    static void registerPipeline() { }

    static int opacity(int color, int percent) {
        return (color & 0xffffff) | Math.round(percent * 255 / 100f) << 24;
    }

    static void glass(GuiGraphicsExtractor gui, float x, float y, float width, float height, int tint, int outline, float stroke,
                      Glass scene, Glass terrain) {
        boolean clipped = terrain != null && terrain.clip() != null;
        var backdrop = terrain != null ? terrain : scene;
        var pipeline = clipped ? PILL_TERRAIN : terrain != null ? BADGE_TERRAIN : scene != null ? BADGE_SCENE : BADGE_TINT;
        submit(gui, x, y, width, height, tint, outline, stroke + 1, stroke, 100, pipeline, backdrop);
    }

    static void plate(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius, int color) {
        submit(gui, x, y, width, height, color, 0, 1, radius, 100, MAP_PLATE, null);
    }

    static void navigationGlass(GuiGraphicsExtractor gui, float x, float y, float width, float height, Glass terrain) {
        liquidGlass(gui, x, y, width, height, height * .5f, LIQUID_TINT_COLOR, 100, terrain);
    }

    static void liquidGlass(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius,
                            int tint, int opacity, Glass terrain) {
        submit(gui, x, y, width, height, tint, 0, 1, radius, opacity,
                terrain == null ? LIQUID_TINT : LIQUID_TERRAIN, terrain);
    }

    private static void submit(GuiGraphicsExtractor gui, float x, float y, float width, float height, int tint, int outline, float pad,
                               float shape, int opacity, RenderPipeline pipeline, Glass backdrop) {
        var pose = new Matrix3x2f(gui.pose());
        var scissor = gui.scissorStack.peek();
        int left = (int) Math.floor(x - pad), top = (int) Math.floor(y - pad);
        var bounds = new ScreenRectangle(left, top, (int) Math.ceil(x + width + pad) - left,
                (int) Math.ceil(y + height + pad) - top).transformMaxBounds(pose);
        if (scissor != null) bounds = bounds.intersection(scissor);
        if (bounds == null) return;
        gui.guiRenderState.addGuiElement(new GlassBadge(pipeline, backdrop, pose, x, y, width, height,
                tint, outline, pad, shape, opacity, scissor, bounds));
    }

    private record GlassBadge(RenderPipeline pipeline, Glass glass, Matrix3x2f pose, float x, float y,
                              float width, float height, int tint, int outline, float pad, float shape, int opacity, ScreenRectangle scissorArea,
                              ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public TextureSetup textureSetup() { return glass == null ? TextureSetup.noTexture() : glass.textures(); }

        @Override public void buildVertices(VertexConsumer vertices) {
            vertex(vertices, x - pad, y - pad, 0, 0);
            vertex(vertices, x - pad, y + height + pad, 0, 1);
            vertex(vertices, x + width + pad, y + height + pad, 1, 1);
            vertex(vertices, x + width + pad, y - pad, 1, 0);
        }

        private void vertex(VertexConsumer vertices, float x, float y, int px, int py) {
            float u = 0, v = 0;
            if (glass != null) {
                float dx = x - glass.x(), dy = y - glass.y();
                u = glass.u() + glass.ux() * dx + glass.uy() * dy;
                v = glass.v() + glass.vx() * dx + glass.vy() * dy;
            }
            var vert = vertices.addVertexWith2DPose(pose, x, y).setUv(u, v).setColor(tint)
                    .setNormal(px, py, glass == null ? 1 : glass.shade());
            if (glass != null && glass.clip() != null) glass.clip().vertex(vert, x, y);
            else vert.setUv1(Math.round(shape * 256), opacity).setUv2(outline >>> 16 & 255, outline & 65535);
        }
    }

    /** Fallback for captions without atlas glyphs: the badge alone, with the text drawn separately. */
    static void caption(GuiGraphicsExtractor gui, float x, float y, float width, float height, int opacity,
                        MapSurface.CaptionGlass glass, MapClip clip) {
        if (opacity == 0) return;
        int alpha = Math.round(opacity * 255 / 100f);
        var pose = new Matrix3x2f(gui.pose());
        var scissor = gui.scissorStack.peek();
        int left = (int) Math.floor(x - 1), top = (int) Math.floor(y - 1);
        var bounds = new ScreenRectangle(left, top, (int) Math.ceil(x + width + 1) - left,
                (int) Math.ceil(y + height + 1) - top).transformMaxBounds(pose);
        if (scissor != null) bounds = bounds.intersection(scissor);
        // Textured captions use red for the terrain shade and green for the neutral tint.
        int rgb = LIQUID_TINT_COLOR & 0xffffff;
        if (glass != null) rgb = glass.shade() << 16 | (rgb & 0xff00);
        int params = alpha << 24 | rgb;
        if (bounds != null) gui.guiRenderState.addGuiElement(new CaptionBadge(glass, clip, pose,
                x, y, width, height, params, scissor, bounds));
    }

    private record CaptionBadge(MapSurface.CaptionGlass glass, MapClip clip, Matrix3x2f pose, float x, float y,
                                float width, float height, int params, ScreenRectangle scissorArea,
                                ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return glass == null ? CLIPPED : GLASS; }
        @Override public TextureSetup textureSetup() { return glass == null ? TextureSetup.noTexture() : glass.textures(); }

        @Override public void buildVertices(VertexConsumer vertices) {
            vertex(vertices, x - 1, y - 1, 0, 0);
            vertex(vertices, x - 1, y + height + 1, 0, 1);
            vertex(vertices, x + width + 1, y + height + 1, 1, 1);
            vertex(vertices, x + width + 1, y - 1, 1, 0);
        }

        private void vertex(VertexConsumer vertices, float x, float y, int px, int py) {
            float u = (x - this.x) / width, v = (y - this.y) / height;
            if (glass != null) {
                float dx = x - glass.cx(), dy = y - glass.cy();
                u = glass.u() + glass.c() * dx + glass.s() * dy;
                v = glass.v() - glass.s() * dx + glass.c() * dy;
            }
            clip.vertex(vertices.addVertexWith2DPose(pose, x, y).setUv(u, v).setColor(params).setNormal(px, py, 0), x, y);
        }
    }
}
