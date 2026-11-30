package ru.wexsense.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.slf4j.LoggerFactory;
import ru.wexsense.client.WexSenseClient;

/** Inter Semibold HUD text backed by a distance-field atlas. */
public final class HudText {
    static final int CAPTION_INK = 0xfffafafa;
    private static final RenderPipeline PIPELINE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/msdf_font"))
                    .withFragmentShader(WexSenseClient.id("core/msdf_font"))
                    .build());
    private static final RenderPipeline MAP_CAPTION = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/map_caption_text"))
                    .withVertexShader(WexSenseClient.id("core/map_caption"))
                    .withFragmentShader(WexSenseClient.id("core/msdf_font"))
                    .withVertexFormat(MapClip.FORMAT, VertexFormat.Mode.QUADS)
                    .withShaderDefine("CLIP_TO_MAP")
                    .build());
    private static final Identifier TEXTURE = WexSenseClient.id("textures/msdf/inter_hud.png");
    private static final float TTF_EM = 12;
    private static Atlas atlas;
    private static boolean attempted;

    private HudText() { }

    public static void registerPipeline() {
        HudBadge.registerPipeline();
    }

    public static Label measure(Font font, String text, float size) {
        return measure(font, text, size, false);
    }

    static Label measure(Font font, String text, float size, boolean tabular) {
        Atlas fontAtlas = atlas();
        if (fontAtlas != null) {
            float width = fontAtlas.width(text, tabular);
            if (!Float.isNaN(width)) return new Label(text, size, width * size, null, tabular);
        }
        Component fallback = MapFont.bold(text);
        return new Label(text, size, font.width(fallback) * size / TTF_EM, fallback, false);
    }

    static void drawDistance(GuiGraphics gui, Minecraft client, double distance, float centerX, float top, float scale,
                             int opacity, BadgeScene capture, HudBadge.Glass terrain) {
        if (opacity == 0) return;
        var font = client.font;
        String text = Component.translatable("wexsensemap.hud.distance", Math.round(distance)).getString();
        var label = measure(font, text, 12 * scale);
        float width = label.width + 12 * scale, height = 20 * scale;
        float left = Math.clamp(centerX - width * .5f, 0, Math.max(0, client.getWindow().getWidth() - width));
        top = Math.clamp(top, 0, Math.max(0, client.getWindow().getHeight() - height));
        if (opacity == 100) terrain = null;
        // Sample the minimap only where the pill overlaps it; outside it, use the scene.
        var clip = terrain == null ? null : terrain.clip();
        if (clip != null && !clip.intersects(left, top, left + width, top + height)) terrain = null;
        var scene = capture == null || terrain != null || opacity == 100 ? null : capture.capture(client, left, top, width, height);
        HudBadge.glass(gui, left, top, width, height, HudBadge.opacity(HudBadge.LIQUID_TINT_COLOR, opacity), 0, 0, scene, terrain);
        label.drawPlain(gui, font, left + 6 * scale, top + 3 * scale, HudBadge.opacity(0xf5f5f5, opacity));
    }

    public record Label(String text, float size, float width, Component fallback, boolean tabular) {
        public void draw(GuiGraphics gui, Font font, float x, float y, int argb) {
            draw(gui, font, x, y, argb, 0, Math.max(.65f, size / 15f), 0xc0111520);
        }

        void drawPlain(GuiGraphics gui, Font font, float x, float y, int argb) {
            draw(gui, font, x, y, argb, 0, 0, 0);
        }

        void drawCaption(GuiGraphics gui, Font font, float x, float y, int opacity, float scale,
                         MapSurface.CaptionGlass glass, MapClip clip, int guiScale) {
            if (text.isEmpty()) return;
            HudBadge.caption(gui, x - 2 * scale, y - scale, width + 4 * scale, size * 1.16f + 2 * scale, opacity, glass, clip);
            if (fallback == null) {
                atlas.draw(gui, this, x, y, .5f * scale, scale, 0xe8000000, CAPTION_INK, clip);
            } else {
                clip.drawFallback(gui, y - scale, y + size * 1.3f + 2 * scale, guiScale,
                        () -> draw(gui, font, x, y, CAPTION_INK, .5f * scale, scale, 0xe8000000));
            }
        }

        private void draw(GuiGraphics gui, Font font, float x, float y, int ink,
                          float shadowX, float shadowY, int shadowColor) {
            if (text.isEmpty()) return;
            if (fallback == null) {
                atlas.draw(gui, this, x, y, shadowX, shadowY, shadowColor, ink, null);
            } else {
                if (shadowColor != 0) drawFallback(gui, font, x + shadowX, y + shadowY, shadowColor);
                drawFallback(gui, font, x, y, ink);
            }
        }

        private void drawFallback(GuiGraphics gui, Font font, float x, float y, int color) {
            gui.pose().pushMatrix().translate(x, y + size * .09f).scale(size / TTF_EM);
            gui.drawString(font, fallback, 0, 0, color, false);
            gui.pose().popMatrix();
        }
    }

    private static Atlas atlas() {
        if (attempted) return atlas;
        attempted = true;
        // These metrics ship together with the atlas; use the built-in metrics even with resource packs.
        try (var stream = HudText.class.getResourceAsStream("/assets/wexsensemap/msdf/inter_hud.json")) {
            if (stream == null) throw new IOException("Missing Inter HUD atlas metadata");
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var info = root.getAsJsonObject("atlas");
            JsonArray variants = root.getAsJsonArray("variants");
            JsonObject main = variants == null ? root : variants.get(0).getAsJsonObject();
            Map<Integer, Glyph> glyphs = new HashMap<>();
            if (variants == null) readGlyphs(main, glyphs);
            else for (var variant : variants) readGlyphs(variant.getAsJsonObject(), glyphs);
            float digitWidth = 0;
            for (int n = '0'; n <= '9'; n++) if (glyphs.containsKey(n)) digitWidth = Math.max(digitWidth, glyphs.get(n).advance);
            atlas = new Atlas(info.get("width").getAsInt(), info.get("height").getAsInt(), info.get("size").getAsFloat(),
                    main.getAsJsonObject("metrics").get("ascender").getAsFloat(), digitWidth, Map.copyOf(glyphs));
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(HudText.class).warn("Could not load HUD atlas, using the bundled TrueType font", e);
        }
        return atlas;
    }

    private static void readGlyphs(JsonObject variant, Map<Integer, Glyph> glyphs) {
        for (var entry : variant.getAsJsonArray("glyphs")) {
            var glyph = entry.getAsJsonObject();
            var plane = glyph.getAsJsonObject("planeBounds");
            var rect = glyph.getAsJsonObject("atlasBounds");
            float advance = glyph.get("advance").getAsFloat();
            Quad quad = plane == null || rect == null ? null : new Quad(plane.get("left").getAsFloat(),
                    plane.get("top").getAsFloat(), rect.get("left").getAsFloat(), rect.get("top").getAsFloat(),
                    Math.round(rect.get("right").getAsFloat() - rect.get("left").getAsFloat()),
                    Math.round(rect.get("top").getAsFloat() - rect.get("bottom").getAsFloat()));
            glyphs.putIfAbsent(glyph.get("unicode").getAsInt(), new Glyph(advance, quad));
        }
    }

    private record Quad(float left, float top, float u, float v, int width, int height) { }
    private record Glyph(float advance, Quad quad) { }

    private record Atlas(int width, int height, float em, float ascender, float digitWidth, Map<Integer, Glyph> glyphs) {
        private float advance(int codePoint, Glyph glyph, boolean tabular) {
            return tabular && codePoint >= '0' && codePoint <= '9' ? digitWidth : glyph.advance;
        }

        float width(String text, boolean tabular) {
            float result = 0;
            for (int i = 0; i < text.length();) {
                int point = text.codePointAt(i);
                i += Character.charCount(point);
                Glyph glyph = glyphs.get(point);
                if (glyph == null) return Float.NaN;
                result += advance(point, glyph, tabular);
            }
            return result;
        }

        void draw(GuiGraphics gui, Label label, float x, float y, float shadowX, float shadowY, int shadowColor, int ink,
                  MapClip clip) {
            float scale = label.size / em;
            Matrix3x2f pose = new Matrix3x2f(gui.pose()).translate(x, y + ascender * label.size).scale(scale);
            ScreenRectangle scissor = gui.scissorStack.peek();
            // Submit the whole label (shadow, then ink) as one GUI element: subpixel glyph bounds
            // must not change the relative order of shadow and ink during Minecraft's GUI batching.
            var bounds = new ScreenRectangle((int) Math.floor(x) - 2, (int) Math.floor(y) - 2,
                    (int) Math.ceil(label.width) + 5, (int) Math.ceil(label.size * 1.3f) + 5)
                    .transformMaxBounds(gui.pose());
            if (scissor != null) bounds = bounds.intersection(scissor);
            if (bounds == null) return;
            var texture = Minecraft.getInstance().getTextureManager().getTexture(TEXTURE);
            var setup = TextureSetup.singleTexture(texture.getTextureView(), texture.getSampler());
            gui.guiRenderState.submitGuiElement(new LabelRender(this, label.text, label.tabular, pose, shadowX / scale, shadowY / scale,
                    shadowColor, ink, clip, x, y + ascender * label.size, scale, setup, scissor, bounds));
        }

        private void writeGlyphs(VertexConsumer vertices, LabelRender render, float offsetX, float offsetY, int color) {
            float cursor = 0;
            String text = render.text;
            for (int i = 0; i < text.length();) {
                int point = text.codePointAt(i);
                i += Character.charCount(point);
                Glyph glyph = glyphs.get(point);
                Quad quad = glyph.quad;
                float advance = advance(point, glyph, render.tabular);
                if (quad != null) {
                    float x = (cursor + quad.left + (advance - glyph.advance) * .5f) * em + offsetX, y = -quad.top * em + offsetY;
                    float x1 = x + quad.width, y1 = y + quad.height;
                    float u = quad.u / width, u1 = (quad.u + quad.width) / width;
                    float v = (height - quad.v) / height, v1 = (height - quad.v + quad.height) / height;
                    render.vertex(vertices, x, y, u, v, color);
                    render.vertex(vertices, x, y1, u, v1, color);
                    render.vertex(vertices, x1, y1, u1, v1, color);
                    render.vertex(vertices, x1, y, u1, v, color);
                }
                cursor += advance;
            }
        }
    }

    private record LabelRender(Atlas atlas, String text, boolean tabular, Matrix3x2f pose, float shadowX, float shadowY,
                               int shadowColor, int ink, MapClip clip,
                               float originX, float originY, float scale, TextureSetup textureSetup,
                               ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return clip == null ? PIPELINE : MAP_CAPTION; }

        @Override public void buildVertices(VertexConsumer vertices) {
            if (shadowColor != 0) atlas.writeGlyphs(vertices, this, shadowX, shadowY, shadowColor);
            atlas.writeGlyphs(vertices, this, 0, 0, ink);
        }

        private void vertex(VertexConsumer vertices, float x, float y, float u, float v, int color) {
            var vertex = vertices.addVertexWith2DPose(pose, x, y).setUv(u, v).setColor(color);
            if (clip != null) {
                clip.vertex(vertex.setNormal(0, 0, 0), originX + x * scale, originY + y * scale);
            }
        }
    }
}
