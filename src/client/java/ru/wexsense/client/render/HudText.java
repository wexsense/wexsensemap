package ru.wexsense.client.render;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GlyphRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix3x2f;
import org.slf4j.LoggerFactory;
import ru.wexsense.client.WexSenseClient;

/** Inter HUD text backed by distance-field atlases. */
public final class HudText {
    static final int CAPTION_INK = 0xfffafafa;
    private static final RenderPipeline PIPELINE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/msdf_font"))
                    .withVertexShader(WexSenseClient.id("core/map_caption"))
                    .withFragmentShader(WexSenseClient.id("core/msdf_font"))
                    .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build());
    private static final RenderPipeline MAP_CAPTION = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/map_caption_text"))
                    .withVertexShader(WexSenseClient.id("core/map_caption"))
                    .withFragmentShader(WexSenseClient.id("core/msdf_font"))
                    .withVertexBinding(0, MapClip.FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .withShaderDefine("CLIP_TO_MAP")
                    .build());
    private static final RenderPipeline FALLBACK_COLOR = fallbackPipeline("hud_text_color", false);
    private static final RenderPipeline FALLBACK_INTENSITY = fallbackPipeline("hud_text_intensity", true);
    private static final AtlasResource HUD = new AtlasResource("inter_hud");
    private static final AtlasResource RADAR = new AtlasResource("inter_radar_bold");
    // Atlas advances are independent of GUI scale, language selection, and the fallback font.
    private static final LinkedHashMap<String, RadarText> RADAR_TEXT = new LinkedHashMap<>(128, .75f, true);
    private static final int RADAR_TEXT_LIMIT = HudMarkers.CAPACITY;
    private static final float TTF_EM = 12;

    private HudText() { }

    public static void registerPipeline() {
        HudBadge.registerPipeline();
    }

    private static RenderPipeline fallbackPipeline(String name, boolean intensity) {
        var pipeline = RenderPipeline.builder(RenderPipelines.GUI_TEXT_SNIPPET)
                .withLocation(WexSenseClient.id("pipeline/" + name))
                .withVertexShader("core/position_tex_color")
                .withFragmentShader(WexSenseClient.id("core/hud_fallback_text")) ;
        if (intensity) pipeline.withShaderDefine("INTENSITY_TEXTURE");
        return RenderPipelines.register(pipeline.build());
    }

    public static Label measure(Font font, String text, float size) {
        return measure(font, text, size, false);
    }

    static Label measure(Font font, String text, float size, boolean tabular) {
        return measure(font, text, size, tabular, HUD.get());
    }

    static Label measureRadar(Font font, String text, float size) {
        Atlas atlas = RADAR.get();
        if (atlas == null) return measure(font, text, size, false, null);
        RadarText measured = RADAR_TEXT.get(text);
        if (measured == null) {
            String normalized = Normalizer.normalize(text, Normalizer.Form.NFC);
            measured = new RadarText(normalized, atlas.width(normalized, false));
            RADAR_TEXT.put(text, measured);
            if (RADAR_TEXT.size() > RADAR_TEXT_LIMIT) RADAR_TEXT.pollFirstEntry();
        }
        if (Float.isNaN(measured.advance)) return measureFallback(font, measured.text, size);
        return new Label(measured.text, size, measured.advance * size, null, false, atlas);
    }

    private static Label measure(Font font, String text, float size, boolean tabular, Atlas fontAtlas) {
        text = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (fontAtlas != null) {
            float width = fontAtlas.width(text, tabular);
            if (!Float.isNaN(width)) return new Label(text, size, width * size, null, tabular, fontAtlas);
        }
        return measureFallback(font, text, size);
    }

    private static Label measureFallback(Font font, String text, float size) {
        FormattedCharSequence fallback = MapFont.bold(text).getVisualOrderText();
        return new Label(text, size, font.getSplitter().stringWidth(fallback) * size / TTF_EM, fallback, false, null);
    }

    private record RadarText(String text, float advance) { }

    static void drawDistance(GuiGraphicsExtractor gui, Minecraft client, double distance, String name, float centerX, float top,
                             float scale, int opacity, BadgeScene capture, HudBadge.Glass terrain) {
        if (opacity == 0) return;
        var font = client.font;
        String range = Component.translatable("wexsensemap.hud.distance", Math.round(distance)).getString();
        String caption = name == null ? null : HudMarkers.plainCaption(name);
        String text = caption == null || caption.codePointCount(0, caption.length()) <= 1
                ? range : caption + " - " + range;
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

    record RadarCaption(Label label, float x, float y, float scale, float padX, float padTop, float height) {
        float left() { return x - padX; }
        float top() { return y - padTop; }
        float width() { return label.width + 2 * padX; }

        boolean overlapsEarlier(List<RadarCaption> captions, int index) {
            float left = left(), top = top(), right = left + width(), bottom = top + height;
            for (int i = 0; i < index; i++) {
                var other = captions.get(i);
                float otherLeft = other.left(), otherTop = other.top();
                if (left < otherLeft + other.width() && right > otherLeft
                        && top < otherTop + other.height && bottom > otherTop) return true;
            }
            return false;
        }
    }

    public record Label(String text, float size, float width, FormattedCharSequence fallback, boolean tabular, Atlas atlas) {
        public void draw(GuiGraphicsExtractor gui, Font font, float x, float y, int argb) {
            draw(gui, font, x, y, argb, 0, Math.max(.65f, size / 15f), 0xc0111520);
        }

        void drawPlain(GuiGraphicsExtractor gui, Font font, float x, float y, int argb) {
            draw(gui, font, x, y, argb, 0, 0, 0);
        }

        private void draw(GuiGraphicsExtractor gui, Font font, float x, float y, int ink,
                          float shadowX, float shadowY, int shadowColor) {
            if (text.isEmpty()) return;
            if (fallback == null) {
                atlas.draw(gui, this, x, y, shadowX, shadowY, shadowColor, ink, null);
            } else {
                if (shadowColor != 0) drawFallback(gui, font, x + shadowX, y + shadowY, shadowColor);
                drawFallback(gui, font, x, y, ink);
            }
        }

        private void drawFallback(GuiGraphicsExtractor gui, Font font, float x, float y, int color) {
            var pose = new Matrix3x2f(gui.pose()).translate(x, y + size * .09f).scale(size / TTF_EM);
            var scissor = gui.scissorStack.peek();
            font.prepareText(fallback, 0, 0, color, false, false, 0).visit(new Font.GlyphVisitor() {
                @Override public void acceptGlyph(TextRenderable.Styled glyph) {
                    int left = (int) Math.floor(glyph.left()), top = (int) Math.floor(glyph.top());
                    var bounds = new ScreenRectangle(left, top,
                            (int) Math.ceil(glyph.right()) - left, (int) Math.ceil(glyph.bottom()) - top).transformMaxBounds(pose);
                    if (scissor != null) bounds = bounds.intersection(scissor);
                    if (bounds != null) {
                        gui.guiRenderState.addGuiElement(new SmoothedGlyph(new GlyphRenderState(pose, glyph, scissor), bounds));
                    }
                }
            });
        }
    }

    private record SmoothedGlyph(GlyphRenderState glyph, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() {
            return glyph.pipeline() == RenderPipelines.GUI_TEXT_GRAYSCALE ? FALLBACK_INTENSITY : FALLBACK_COLOR;
        }
        @Override public ScreenRectangle scissorArea() { return glyph.scissorArea(); }
        @Override public void buildVertices(VertexConsumer vertices) { glyph.buildVertices(vertices); }

        @Override public TextureSetup textureSetup() {
            return TextureSetup.singleTexture(glyph.renderable().textureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        }
    }

    private static final class AtlasResource {
        private final String name;
        private Atlas atlas;
        private boolean attempted;

        private AtlasResource(String name) { this.name = name; }

        Atlas get() {
            if (!attempted) {
                attempted = true;
                atlas = loadAtlas(name);
            }
            return atlas;
        }
    }

    private static Atlas loadAtlas(String name) {
        // These metrics ship together with the atlas; use the built-in metrics even with resource packs.
        try (var stream = HudText.class.getResourceAsStream("/assets/wexsensemap/msdf/" + name + ".json")) {
            if (stream == null) throw new IOException("Missing Inter atlas metadata: " + name);
            var root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            var info = root.getAsJsonObject("atlas");
            JsonArray variants = root.getAsJsonArray("variants");
            JsonObject main = variants == null ? root : variants.get(0).getAsJsonObject();
            Map<Integer, Glyph> glyphs = new HashMap<>();
            if (variants == null) readGlyphs(main, glyphs);
            else for (var variant : variants) readGlyphs(variant.getAsJsonObject(), glyphs);
            float digitWidth = 0;
            for (int n = '0'; n <= '9'; n++) if (glyphs.containsKey(n)) digitWidth = Math.max(digitWidth, glyphs.get(n).advance);
            return new Atlas(WexSenseClient.id("textures/msdf/" + name + ".png"),
                    info.get("width").getAsInt(), info.get("height").getAsInt(), info.get("size").getAsFloat(),
                    main.getAsJsonObject("metrics").get("ascender").getAsFloat(), digitWidth, Map.copyOf(glyphs));
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger(HudText.class).warn("Could not load atlas {}, using the bundled TrueType font", name, e);
            return null;
        }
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

    private record Atlas(Identifier textureId, int width, int height, float em, float ascender, float digitWidth,
                         Map<Integer, Glyph> glyphs) {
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

        void draw(GuiGraphicsExtractor gui, Label label, float x, float y, float shadowX, float shadowY, int shadowColor, int ink,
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
            var texture = Minecraft.getInstance().getTextureManager().getTexture(textureId);
            var setup = TextureSetup.singleTexture(texture.getTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            gui.guiRenderState.addGuiElement(new LabelRender(this, label.text, label.tabular, pose, shadowX / scale, shadowY / scale,
                    shadowColor, ink, clip, x, y + ascender * label.size, scale, setup, scissor, bounds));
        }

        private void writeGlyphs(VertexConsumer vertices, String text, boolean tabular, Matrix3x2f pose,
                                 float offsetX, float offsetY, int color, MapClip clip,
                                 float originX, float originY, float scale) {
            float cursor = 0;
            for (int i = 0; i < text.length();) {
                int point = text.codePointAt(i);
                i += Character.charCount(point);
                Glyph glyph = glyphs.get(point);
                Quad quad = glyph.quad;
                float advance = advance(point, glyph, tabular);
                if (quad != null) {
                    float x = (cursor + quad.left + (advance - glyph.advance) * .5f) * em + offsetX, y = -quad.top * em + offsetY;
                    float x1 = x + quad.width, y1 = y + quad.height;
                    float u = quad.u / width, u1 = (quad.u + quad.width) / width;
                    float v = (height - quad.v) / height, v1 = (height - quad.v + quad.height) / height;
                    glyphVertex(vertices, pose, clip, originX, originY, scale, x, y, u, v, 0, 0, color);
                    glyphVertex(vertices, pose, clip, originX, originY, scale, x, y1, u, v1, 0, 1, color);
                    glyphVertex(vertices, pose, clip, originX, originY, scale, x1, y1, u1, v1, 1, 1, color);
                    glyphVertex(vertices, pose, clip, originX, originY, scale, x1, y, u1, v, 1, 0, color);
                }
                cursor += advance;
            }
        }
    }

    private static void glyphVertex(VertexConsumer vertices, Matrix3x2f pose, MapClip clip,
                                    float originX, float originY, float scale,
                                    float x, float y, float u, float v, int cornerX, int cornerY, int color) {
        var vertex = vertices.addVertexWith2DPose(pose, x, y).setUv(u, v).setColor(color).setNormal(cornerX, cornerY, 0);
        if (clip == null) vertex.setUv1(0, 0).setUv2(0, 0);
        else clip.vertex(vertex, originX + x * scale, originY + y * scale);
    }

    /** Draws a radar nameplate as one element: the rounded badge and its MSDF text share a single draw. */
    static void drawCaption(GuiGraphicsExtractor gui, Minecraft client, RadarCaption caption, int opacity,
                            MapSurface.CaptionGlass glass, MapClip clip, int guiScale) {
        Label label = caption.label();
        if (label.fallback != null) {
            // Glyphs missing from the atlas keep the vanilla font, which cannot join the merged element.
            HudBadge.caption(gui, caption.left(), caption.top(), caption.width(), caption.height(), opacity, glass, clip);
            clip.drawFallback(gui, caption.y() - caption.scale(), caption.y() + label.size * 1.3f + 2 * caption.scale(),
                    guiScale, () -> label.draw(gui, client.font, caption.x(), caption.y(), CAPTION_INK,
                            .5f * caption.scale(), caption.scale(), 0xe8000000));
            return;
        }
        boolean solid = glass == null || opacity == 100;
        int alpha = Math.round(opacity * 255 / 100f);
        // Textured captions use red for the terrain shade and green for the neutral tint.
        int rgb = solid ? HudBadge.LIQUID_TINT_COLOR & 0xffffff
                : glass.shade() << 16 | (HudBadge.LIQUID_TINT_COLOR & 0xff00);
        int params = alpha << 24 | rgb;
        var atlas = label.atlas;
        float glyphScale = label.size / atlas.em;
        float originY = caption.y() + atlas.ascender * label.size;
        var pose = new Matrix3x2f(gui.pose());
        var glyphPose = new Matrix3x2f(pose).translate(caption.x(), originY).scale(glyphScale);
        var texture = Minecraft.getInstance().getTextureManager().getTexture(atlas.textureId).getTextureView();
        var clamp = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
        var setup = solid ? TextureSetup.singleTexture(texture, clamp) : glass.textTextures(texture, clamp);
        float left = caption.x() - 2, top = caption.y() - 2;
        float right = caption.x() + label.width + 3, bottom = caption.y() + label.size * 1.3f + 3;
        if (opacity > 0) {
            left = Math.min(left, caption.left() - 1);
            top = Math.min(top, caption.top() - 1);
            right = Math.max(right, caption.left() + caption.width() + 1);
            bottom = Math.max(bottom, caption.top() + caption.height() + 1);
        }
        int floorLeft = (int) Math.floor(left), floorTop = (int) Math.floor(top);
        var bounds = new ScreenRectangle(floorLeft, floorTop,
                (int) Math.ceil(right) - floorLeft, (int) Math.ceil(bottom) - floorTop).transformMaxBounds(pose);
        var scissor = gui.scissorStack.peek();
        if (scissor != null) bounds = bounds.intersection(scissor);
        if (bounds == null) return;
        float scale = caption.scale();
        gui.guiRenderState.addGuiElement(new CaptionLabel(solid ? HudBadge.CAPTION_SOLID_TEXT : HudBadge.CAPTION_GLASS_TEXT,
                setup, pose, glyphPose, scissor, bounds, opacity > 0,
                caption.left(), caption.top(), caption.width(), caption.height(), params, glass, clip,
                atlas, label.text, label.tabular, caption.x(), originY, glyphScale,
                .5f * scale / glyphScale, scale / glyphScale, 0xe8000000, CAPTION_INK));
    }

    private record CaptionLabel(RenderPipeline pipeline, TextureSetup textureSetup, Matrix3x2f pose, Matrix3x2f glyphPose,
                                ScreenRectangle scissorArea, ScreenRectangle bounds, boolean badge,
                                float badgeX, float badgeY, float badgeW, float badgeH, int badgeParams,
                                MapSurface.CaptionGlass glass, MapClip clip,
                                Atlas atlas, String text, boolean tabular,
                                float originX, float originY, float glyphScale,
                                float shadowX, float shadowY, int shadowColor, int ink) implements GuiElementRenderState {
        @Override public void buildVertices(VertexConsumer vertices) {
            if (badge) {
                badgeVertex(vertices, badgeX - 1, badgeY - 1, 0, 0);
                badgeVertex(vertices, badgeX - 1, badgeY + badgeH + 1, 0, 1);
                badgeVertex(vertices, badgeX + badgeW + 1, badgeY + badgeH + 1, 1, 1);
                badgeVertex(vertices, badgeX + badgeW + 1, badgeY - 1, 1, 0);
            }
            atlas.writeGlyphs(vertices, text, tabular, glyphPose, shadowX, shadowY, shadowColor, clip, originX, originY, glyphScale);
            atlas.writeGlyphs(vertices, text, tabular, glyphPose, 0, 0, ink, clip, originX, originY, glyphScale);
        }

        private void badgeVertex(VertexConsumer vertices, float x, float y, int px, int py) {
            float u = (x - badgeX) / badgeW, v = (y - badgeY) / badgeH;
            if (glass != null) {
                float dx = x - glass.cx(), dy = y - glass.cy();
                u = glass.u() + glass.c() * dx + glass.s() * dy;
                v = glass.v() - glass.s() * dx + glass.c() * dy;
            }
            clip.vertex(vertices.addVertexWith2DPose(pose, x, y).setUv(u, v).setColor(badgeParams).setNormal(px, py, 1), x, y);
        }
    }

    private record LabelRender(Atlas atlas, String text, boolean tabular, Matrix3x2f pose, float shadowX, float shadowY,
                               int shadowColor, int ink, MapClip clip,
                               float originX, float originY, float scale, TextureSetup textureSetup,
                               ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return clip == null ? PIPELINE : MAP_CAPTION; }

        @Override public void buildVertices(VertexConsumer vertices) {
            if (shadowColor != 0) atlas.writeGlyphs(vertices, text, tabular, pose, shadowX, shadowY, shadowColor, clip, originX, originY, scale);
            atlas.writeGlyphs(vertices, text, tabular, pose, 0, 0, ink, clip, originX, originY, scale);
        }
    }
}
