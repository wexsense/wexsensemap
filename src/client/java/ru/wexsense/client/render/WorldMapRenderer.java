package ru.wexsense.client.render;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3x2f;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.Marker;
import ru.wexsense.client.config.ConfigStore.PlayerMarker;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.config.ConfigStore.Waypoint;
import ru.wexsense.client.map.WorldArchive;
import ru.wexsense.client.map.WorldArchive.Page;

import static ru.wexsense.client.map.WorldArchive.PAGE_PIXELS;
import static ru.wexsense.client.map.TerrainMap.FLOOR_STEP;

public final class WorldMapRenderer implements AutoCloseable {
    private static final RenderPipeline PAGE_PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/map_page"))
            .withFragmentShader(WexSenseClient.id("core/map_page"))
            .build());
    private static final int MAX_PAGES = 160, REQUESTS = 2;
    private static final int GLASS_MAX_SIDE = 192, GLASS_PADDING = 12;
    public static final int GLASS_TINT = HudBadge.LIQUID_TINT_COLOR;
    private static final int INK = 0xfffafafa;
    private static final String[] DIRECTIONS = {"N", "E", "S", "W"};
    private static final float COMPASS_INSET = 10, COMPASS_SIZE = 157, COMPASS_BADGE = 23;
    private final Map<Page, CachedPage> pages = new LinkedHashMap<>(64, .75f, true);
    private final Map<Page, WorldArchive.Request> pending = new LinkedHashMap<>();
    private final Minecraft client;
    private WorldArchive.View view;
    private Layer displayedLayer, requestedLayer, backdropLayer;
    private long changedAt;
    private long pageRevision;
    // Reserve samples for the controls when many entity names are visible.
    private final GlassTile[] panelGlass = new GlassTile[32], captionGlass = new GlassTile[48];
    private int panelSamples, captionSamples;
    private Viewport glassArea;
    private PageWindow visibleWindow;
    private List<Page> visiblePages = List.of();
    private final List<HudText.RadarCaption> radarCaptions = new ArrayList<>();
    private final int[] glassColumn = new int[GLASS_MAX_SIDE], glassTexelX = new int[GLASS_MAX_SIDE];

    private record Layer(int stride, Integer y) { }
    private record PageWindow(Layer layer, int left, int top, int right, int bottom, int centerX, int centerZ) {
        List<Page> orderedPages() {
            var ordered = new ArrayList<Page>((right - left + 1) * (bottom - top + 1));
            int reach = Math.max(Math.max(centerX - left, right - centerX), Math.max(centerZ - top, bottom - centerZ));
            for (int ring = 0; ring <= reach; ring++) {
                int minX = centerX - ring, maxX = centerX + ring;
                int minZ = centerZ - ring, maxZ = centerZ + ring;
                for (int z = Math.max(top, minZ); z <= Math.min(bottom, maxZ); z++) {
                    if (z == minZ || z == maxZ) {
                        for (int x = Math.max(left, minX); x <= Math.min(right, maxX); x++) {
                            ordered.add(new Page(x, z, layer.stride, layer.y));
                        }
                    } else {
                        if (minX >= left) ordered.add(new Page(minX, z, layer.stride, layer.y));
                        if (maxX <= right) ordered.add(new Page(maxX, z, layer.stride, layer.y));
                    }
                }
            }
            return ordered;
        }
    }
    private record GlassCrop(Layer layer, int left, int top, int right, int bottom) {
        int width() { return right - left; }
        int height() { return bottom - top; }
    }

    private static final class GlassTile {
        GlassCrop crop;
        DynamicTexture texture;
        TextureSetup setup;
        int width, height;
        boolean hasTerrain;
        long checkedRevision;
        long[] pageRevisions;

        void fit(int samplesX, int samplesY) {
            if (samplesX <= width && samplesY <= height) return;
            width = Math.max(width, Math.ceilDiv(samplesX, 16) * 16);
            height = Math.max(height, Math.ceilDiv(samplesY, 16) * 16);
            if (texture != null) texture.close();
            texture = new DynamicTexture("WexSense map glass", width, height, false);
            setup = TextureSetup.singleTexture(texture.getTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
        }
    }

    private static final class CachedPage {
        DynamicTexture texture;
        TextureSetup setup;
        boolean dirty;
        long revision;

        boolean upload(int[] pixels) {
            if (pixels == null) return false;
            boolean first = texture == null;
            if (first) {
                texture = new DynamicTexture("WexSense world map page", PAGE_PIXELS, PAGE_PIXELS, false);
                setup = TextureSetup.singleTexture(texture.getTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            }
            boolean changed = first;
            var image = texture.getPixels();
            for (int z = 0; z < PAGE_PIXELS; z++) for (int x = 0; x < PAGE_PIXELS; x++) {
                int color = pixels[z * PAGE_PIXELS + x];
                // An incomplete cache read must not erase terrain already drawn at this height.
                if (first || color != 0 && color != image.getPixel(x, z)) {
                    image.setPixel(x, z, color);
                    changed = true;
                }
            }
            if (changed) texture.upload();
            return changed;
        }

        void close() {
            if (texture != null) texture.close();
            texture = null;
            setup = null;
        }
    }

    public record Viewport(double x, double z, double zoom, int width, int height) {
        public float screenX(double block) { return (float) (width * .5 + (block - x) * zoom); }
        public float screenY(double block) { return (float) (height * .5 + (block - z) * zoom); }
        public double worldX(double pixel) { return x + (pixel - width * .5) / zoom; }
        public double worldZ(double pixel) { return z + (pixel - height * .5) / zoom; }
    }

    public WorldMapRenderer(Minecraft client) { this.client = client; }

    public void open(WorldArchive archive, WorldArchive.Source source) {
        close();
        view = archive.open(source);
    }

    public WorldArchive.View view() { return view; }

    public void drawTerrain(GuiGraphicsExtractor gui, Viewport area, Integer caveY, boolean activeWorld) {
        glassArea = null;
        panelSamples = captionSamples = 0;
        if (view == null || !view.ready()) return;
        if (WexSenseClient.config().active().blur) glassArea = area;
        var changes = view.takeChanges();
        if (!changes.isEmpty()) pages.forEach((key, page) -> page.dirty |= changes.contains(key.region()));
        int stride = 1;
        while (area.zoom * stride < .9 && stride < 8) stride *= 2;
        if (requestedLayer != null && requestedLayer.stride <= 8) {
            double density = area.zoom * requestedLayer.stride;
            if (density >= .82 && density < 1.96) stride = requestedLayer.stride;
        }
        // At high resolutions, use a coarser level until the visible set fits the GPU cache.
        while (stride < 16 && (area.width / (PAGE_PIXELS * stride * area.zoom) + 2)
                * (area.height / (PAGE_PIXELS * stride * area.zoom) + 2) > MAX_PAGES - REQUESTS) stride *= 2;
        long now = System.nanoTime();
        if (requestedLayer == null || requestedLayer.stride != stride || !Objects.equals(requestedLayer.y, caveY)) {
            backdropLayer = displayedLayer;
            requestedLayer = new Layer(stride, caveY);
            changedAt = now;
        }
        Layer layer = requestedLayer;
        int span = PAGE_PIXELS * stride;
        int left = pageIndex(area.worldX(0), span), top = pageIndex(area.worldZ(0), span);
        int right = pageIndex(area.worldX(area.width), span), bottom = pageIndex(area.worldZ(area.height), span);
        int centerX = pageIndex(area.x, span), centerZ = pageIndex(area.z, span);
        for (var iterator = pending.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            Page key = entry.getKey();
            boolean nearFloor = caveY != null && key.caveY() != null && Math.abs(caveY - key.caveY()) == FLOOR_STEP;
            if (!visible(key, stride, caveY, left, top, right, bottom)
                    && !(nearFloor && visible(key, stride, key.caveY(), left, top, right, bottom))) {
                entry.getValue().cancel();
                CachedPage old = pages.get(entry.getKey());
                if (old != null) old.dirty = true;
                iterator.remove();
                continue;
            }
            var result = entry.getValue().result();
            if (!result.isDone()) continue;
            var page = pages.computeIfAbsent(entry.getKey(), ignored -> new CachedPage());
            if (!result.isCompletedExceptionally() && page.upload(result.getNow(null))) {
                page.revision = ++pageRevision;
            }
            iterator.remove();
        }
        trim(stride, caveY, left, top, right, bottom);
        if (backdropLayer != null && !layer.equals(backdropLayer)) {
            if (!layer.equals(displayedLayer) && (activeWorld && WexSenseClient.terrain().preparingMapFloor(caveY)
                    || pending.keySet().stream().anyMatch(key -> Objects.equals(key.caveY(), caveY)))) {
                changedAt = Math.max(changedAt, now - 680_000_000L);
            }
            float elapsed = (now - changedAt) / 1_000_000f;
            float opacity = Math.clamp((1180 - elapsed) / 440, 0, 1);
            if (!Objects.equals(backdropLayer.y, caveY)) opacity *= .66f;
            if (opacity > 0) drawBackdrop(gui, area, backdropLayer, opacity);
        }
        var window = new PageWindow(layer, left, top, right, bottom, centerX, centerZ);
        if (!window.equals(visibleWindow)) {
            visibleWindow = window;
            visiblePages = window.orderedPages();
        }
        for (Page key : visiblePages) {
            CachedPage page = pages.get(key);
            if (page != null && page.setup != null) {
                drawPage(gui, area, key, page.setup, 0xffffffff);
                displayedLayer = layer;
            }
            request(key, page);
        }
        if (caveY != null && pending.size() < REQUESTS) {
            // Prepare already archived adjacent levels in the center before the next scroll step.
            for (int ring = 0; ring <= 1 && pending.size() < REQUESTS; ring++) {
                for (int z = Math.max(top, centerZ - ring); z <= Math.min(bottom, centerZ + ring); z++) {
                    for (int x = Math.max(left, centerX - ring); x <= Math.min(right, centerX + ring); x++) {
                        if (Math.max(Math.abs(x - centerX), Math.abs(z - centerZ)) != ring) continue;
                        var above = new Page(x, z, stride, caveY + FLOOR_STEP);
                        var below = new Page(x, z, stride, caveY - FLOOR_STEP);
                        request(above, pages.get(above));
                        request(below, pages.get(below));
                    }
                }
            }
        }
    }

    private void request(Page key, CachedPage page) {
        if (pending.size() >= REQUESTS || page != null && !page.dirty || pending.containsKey(key) || !view.mightHave(key)) return;
        if (page == null) {
            page = new CachedPage();
            pages.put(key, page);
        }
        page.dirty = false;
        pending.put(key, view.load(key));
    }

    private void drawBackdrop(GuiGraphicsExtractor gui, Viewport area, Layer layer, float opacity) {
        int span = PAGE_PIXELS * layer.stride;
        int left = pageIndex(area.worldX(0), span), top = pageIndex(area.worldZ(0), span);
        int right = pageIndex(area.worldX(area.width), span), bottom = pageIndex(area.worldZ(area.height), span);
        int tint = Math.round(255 * opacity) << 24 | 0xffffff;
        for (int z = top; z <= bottom; z++) for (int x = left; x <= right; x++) {
            var key = new Page(x, z, layer.stride, layer.y);
            CachedPage old = pages.get(key);
            if (old != null && old.setup != null) drawPage(gui, area, key, old.setup, tint);
        }
        gui.nextStratum();
    }

    private void trim(int stride, Integer caveY, int left, int top, int right, int bottom) {
        if (pages.size() <= MAX_PAGES - REQUESTS) return;
        for (var iter = pages.entrySet().iterator(); pages.size() > MAX_PAGES - REQUESTS && iter.hasNext();) {
            var entry = iter.next();
            Page key = entry.getKey();
            if (visible(key, stride, caveY, left, top, right, bottom)) continue;
            if (entry.getValue().texture != null) pageRevision++;
            entry.getValue().close();
            iter.remove();
        }
    }

    private static boolean visible(Page key, int stride, Integer y, int left, int top, int right, int bottom) {
        return key.stride() == stride && Objects.equals(key.caveY(), y)
                && key.x() >= left && key.x() <= right && key.z() >= top && key.z() <= bottom;
    }

    private static int pageIndex(double coordinate, int span) { return (int) Math.floor(coordinate / span); }

    private static void drawPage(GuiGraphicsExtractor gui, Viewport view, Page key, TextureSetup setup, int tint) {
        float x = view.screenX((double) key.x() * key.span()), z = view.screenY((double) key.z() * key.span());
        float side = (float) (key.span() * view.zoom);
        var pose = new Matrix3x2f(gui.pose()).translate(x, z).scale(side);
        var state = new BlitRenderState(PAGE_PIPELINE, setup, pose, 0, 0, 1, 1,
                0, 1, 0, 1, tint, gui.scissorStack.peek());
        if (state.bounds() != null) gui.guiRenderState.addGuiElement(state);
    }

    private HudBadge.Glass glassBackdrop(float x, float y, float width, float height, GlassTile[] tiles, int index) {
        Viewport area = glassArea;
        Layer layer = requestedLayer;
        if (area == null || index >= tiles.length) return null;
        if (x + width <= 0 || y + height <= 0 || x >= area.width || y >= area.height) return null;
        int stride = layer.stride;
        var crop = new GlassCrop(layer, pageIndex(area.worldX(x - GLASS_PADDING), stride),
                pageIndex(area.worldZ(y - GLASS_PADDING), stride),
                (int) Math.ceil(area.worldX(x + width + GLASS_PADDING) / stride),
                (int) Math.ceil(area.worldZ(y + height + GLASS_PADDING) / stride));
        int samplesX = Math.min(crop.width(), GLASS_MAX_SIDE), samplesY = Math.min(crop.height(), GLASS_MAX_SIDE);
        // GUI rendering is deferred, so each submitted panel keeps its own crop for this frame.
        GlassTile tile = tiles[index];
        if (tile == null) tiles[index] = tile = new GlassTile();
        boolean sameCrop = crop.equals(tile.crop);
        if (!sameCrop || tile.checkedRevision != pageRevision) updateGlass(tile, crop, samplesX, samplesY, sameCrop);
        if (!tile.hasTerrain) return null;
        float pixelsPerTexel = (float) (area.zoom * stride);
        return new HudBadge.Glass(tile.setup, area.screenX((double) crop.left * stride),
                area.screenY((double) crop.top * stride), 0, 0,
                samplesX / (tile.width * crop.width() * pixelsPerTexel), 0, 0,
                samplesY / (tile.height * crop.height() * pixelsPerTexel), 1, null);
    }

    private void updateGlass(GlassTile tile, GlassCrop crop, int samplesX, int samplesY, boolean sameCrop) {
        int pageX = Math.floorDiv(crop.left, PAGE_PIXELS), pageZ = Math.floorDiv(crop.top, PAGE_PIXELS);
        int columns = Math.floorDiv(crop.right - 1, PAGE_PIXELS) - pageX + 1;
        int rows = Math.floorDiv(crop.bottom - 1, PAGE_PIXELS) - pageZ + 1;
        var sources = new NativeImage[columns * rows];
        if (tile.pageRevisions == null || tile.pageRevisions.length != sources.length) {
            tile.pageRevisions = new long[sources.length];
        }
        boolean changed = !sameCrop;
        boolean hasTerrain = false;
        for (int z = 0; z < rows; z++) for (int x = 0; x < columns; x++) {
            var page = pages.get(new Page(pageX + x, pageZ + z, crop.layer.stride, crop.layer.y));
            int i = z * columns + x;
            long revision = 0;
            if (page != null && page.texture != null) {
                sources[i] = page.texture.getPixels();
                hasTerrain = true;
                revision = page.revision;
            }
            changed |= tile.pageRevisions[i] != revision;
            tile.pageRevisions[i] = revision;
        }
        tile.checkedRevision = pageRevision;
        tile.crop = crop;
        tile.hasTerrain = hasTerrain;
        if (!hasTerrain || !changed) return;
        tile.fit(samplesX, samplesY);
        var image = tile.texture.getPixels();
        for (int x = 0; x < samplesX; x++) {
            int tx = crop.left + (int) ((x + .5) * crop.width() / samplesX);
            glassColumn[x] = Math.floorDiv(tx, PAGE_PIXELS) - pageX;
            glassTexelX[x] = Math.floorMod(tx, PAGE_PIXELS);
        }
        for (int z = 0; z < samplesY; z++) {
            int tz = crop.top + (int) ((z + .5) * crop.height() / samplesY);
            int row = (Math.floorDiv(tz, PAGE_PIXELS) - pageZ) * columns;
            int srcZ = Math.floorMod(tz, PAGE_PIXELS);
            for (int x = 0; x < samplesX; x++) {
                var source = sources[row + glassColumn[x]];
                int color = source == null ? 0 : source.getPixel(glassTexelX[x], srcZ);
                int a = ARGB.alpha(color);
                if (a != 255) {
                    color = ARGB.color(a, ARGB.red(color) * a / 255, ARGB.green(color) * a / 255, ARGB.blue(color) * a / 255);
                }
                image.setPixel(x, z, color);
            }
        }
        tile.texture.upload();
    }

    public void glassPlate(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius, int tint) {
        HudBadge.liquidGlass(gui, x, y, width, height, radius, tint, 100,
                glassBackdrop(x, y, width, height, panelGlass, panelSamples++));
    }

    private void captionPlate(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius, int opacity) {
        HudBadge.liquidGlass(gui, x, y, width, height, radius, GLASS_TINT, opacity,
                glassBackdrop(x, y, width, height, captionGlass, captionSamples++));
    }

    public void previewGlassPlate(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius, int tint,
                                  ChunkPreviewRenderer preview) {
        var backdrop = preview == null || !WexSenseClient.config().active().blur ? null : preview.glassBackdrop();
        HudBadge.liquidGlass(gui, x, y, width, height, radius, tint, 100, backdrop);
    }

    public void plate(GuiGraphicsExtractor gui, float x, float y, float width, float height, float radius, int color) {
        HudBadge.plate(gui, x, y, width, height, radius, color);
    }

    public void icon(GuiGraphicsExtractor gui, Identifier texture, float x, float y, float size, int color) {
        HudQuads.smoothSquare(gui, RenderPipelines.GUI_TEXTURED, HudQuads.smoothTexture(client, texture), x, y, size, color);
    }

    public float textWidth(String text, float size) {
        return HudText.measure(client.font, text, size).width();
    }

    public void text(GuiGraphicsExtractor gui, String text, float x, float y, float size, int color) {
        HudText.measure(client.font, text, size).drawPlain(gui, client.font, x, y, color);
    }

    public float tabularWidth(String text, float size) { return HudText.measure(client.font, text, size, true).width(); }

    public void tabularText(GuiGraphicsExtractor gui, String text, float x, float y, float size, int color) {
        HudText.measure(client.font, text, size, true).drawPlain(gui, client.font, x, y, color);
    }

    public void chunkGrid(GuiGraphicsExtractor gui, Viewport area, float mouseX, float mouseY, boolean grid, boolean hover) {
        double spacing = 16 * area.zoom;
        if (grid && spacing >= 10) {
            int color = (int) Math.min(45, (spacing - 9) * 2.1) << 24 | 0xd6e0ed;
            double startX = Math.floor(area.worldX(0) / 16) * 16;
            double startZ = Math.floor(area.worldZ(0) / 16) * 16;
            for (double x = area.screenX(startX); x < area.width; x += spacing) {
                int px = (int) Math.round(x);
                gui.fill(px, 0, px + 1, area.height, color);
            }
            for (double z = area.screenY(startZ); z < area.height; z += spacing) {
                int py = (int) Math.round(z);
                gui.fill(0, py, area.width, py + 1, color);
            }
        }
        if (!hover) return;
        double chunkX = Math.floor(area.worldX(mouseX) / 16) * 16;
        double chunkZ = Math.floor(area.worldZ(mouseY) / 16) * 16;
        int left = Math.round(area.screenX(chunkX)), right = Math.round(area.screenX(chunkX + 16));
        int top = Math.round(area.screenY(chunkZ)), bottom = Math.round(area.screenY(chunkZ + 16));
        gui.fill(left, top, right, bottom, 0x24cfdaea);
        gui.nextStratum();
        int edge = 0xb7d9e2ef;
        gui.fill(left, top, right, top + 1, edge);
        gui.fill(left, bottom - 1, right, bottom, edge);
        gui.fill(left, top + 1, left + 1, bottom - 1, edge);
        gui.fill(right - 1, top + 1, right, bottom - 1, edge);
    }

    public void player(GuiGraphicsExtractor gui, float x, float y, float scale, Settings settings, float delta) {
        float yaw = settings.playerMarker == PlayerMarker.ARROW
                ? (client.player.getViewYRot(delta) + 180) * net.minecraft.util.Mth.DEG_TO_RAD : 0;
        MinimapHud.drawHeading(gui, client, x, y, settings.playerMarker, yaw, scale, 0xff000000 | settings.playerMarkerColor);
    }

    public static boolean markerContains(Marker mark, float side, double dx, double dy) {
        float half = mark.pinned ? side * .64f : side * .5f + 1;
        float radius = mark.pinned ? side * .36f : side * .26f + 1;
        return MapClip.contains(Math.abs(dx), Math.abs(dy), half, radius);
    }

    public void marker(GuiGraphicsExtractor gui, Marker mark, float x, float y, float side, int opacity, boolean hovered) {
        int color = mark instanceof Waypoint point ? 0xff000000 | point.color : WaypointBadge.DEATH_COLOR;
        if (hovered) {
            float outer = side * (mark.pinned ? .75f : .65f) + 1;
            int light = ARGB.srgbLerp(.65f, color, INK) & 0xffffff;
            HudBadge.plate(gui, x - outer, y - outer, 2 * outer, 2 * outer, outer * .62f,
                    Math.round(.74f * opacity) << 24 | light);
        }
        if (mark.pinned) HudBadge.plate(gui, x - side * .64f, y - side * .64f, side * 1.28f, side * 1.28f, side * .36f, INK);
        String name = mark instanceof DeathMark ? null : ((Waypoint) mark).name;
        WaypointBadge.draw(gui, client, x, y, side, color, name, 1, opacity, null, null);
    }

    public void radar(GuiGraphicsExtractor gui, Viewport area, float scale, float delta, Settings settings) {
        if (!settings.radar) return;
        var markers = WexSenseClient.hud().markers();
        radarCaptions.clear();
        float baseSize = Math.clamp(scale * 12.5f, 10.5f, 15f);
        for (int i = markers.count - 1; i >= markers.fixedCount; i--) {
            float x = area.screenX(markers.x(i, delta)), y = area.screenY(markers.z(i, delta));
            if (x < -30 || x > area.width + 30 || y < -40 || y > area.height + 30 || !markers.isVisible(client, i)) continue;
            var style = settings.radarStyle(markers.category[i]);
            int side = style.icons ? markers.iconSize(i, scale, style) : 0;
            if (side > 0) markers.drawEntityIcon(gui, client, i, x, y, side, style.rounding);
            if (!style.names) continue;
            var label = HudText.measureRadar(client.font, markers.caption(i), baseSize * style.nameScale / 100f);
            if (label.width() == 0) continue;
            radarCaptions.add(new HudText.RadarCaption(label, x - label.width() * .5f, y + side * .5f + 3 * scale,
                    scale, 3, 1, label.size() * 1.23f + 2));
        }
        int opacity = settings.captionOpacity;
        for (int i = 0; i < radarCaptions.size(); i++) {
            var caption = radarCaptions.get(i);
            boolean coversCaption = caption.overlapsEarlier(radarCaptions, i);
            gui.nextStratum();
            if (opacity > 0 || coversCaption) {
                float x = caption.left(), y = caption.top(), width = caption.width(), height = caption.height();
                var backdrop = glassBackdrop(x, y, width, height, captionGlass, captionSamples++);
                int tint = coversCaption && backdrop != null ? HudBadge.opacity(GLASS_TINT, Math.max(18, opacity)) : GLASS_TINT;
                HudBadge.liquidGlass(gui, x, y, width, height, 4, tint, coversCaption ? 100 : opacity, backdrop);
                gui.nextStratum();
            }
            caption.label().draw(gui, client.font, caption.x(), caption.y(), HudText.CAPTION_INK);
        }
    }

    public void navigation(GuiGraphicsExtractor gui, Viewport area, float scale, Vec3 player, Integer caveY) {
        var navigation = WexSenseClient.navigation();
        for (Vec3 point : navigation.trailPoints()) {
            int x = Math.round(area.screenX(point.x)), y = Math.round(area.screenY(point.z));
            if (x >= 0 && x < area.width && y >= 0 && y < area.height) gui.fill(x - 2, y - 2, x + 2, y + 2, 0xffa5ccc5);
        }
        if (caveY != null) for (var passage : navigation.floorPassages()) {
            var at = passage.entry();
            float x = area.screenX(at.x), y = area.screenY(at.z);
            if (Math.abs(at.y - caveY) <= 2 && x >= 0 && x < area.width && y >= 0 && y < area.height) {
                centerText(gui, passage.direction() > 0 ? "+" : "-", x, y - 6, 17 * scale, INK);
            }
        }
        var target = navigation.target();
        if (target == null) return;
        String name = HudMarkers.plainCaption(target.name().getString(50));
        if (target.point() != null) {
            float x = area.screenX(target.point().x), y = area.screenY(target.point().z);
            if (x >= 0 && x < area.width && y >= 0 && y < area.height) {
                gui.fill(Math.round(x) - 5, Math.round(y) + 10, Math.round(x) + 6, Math.round(y) + 12, target.color());
            } else targetArrow(gui, area, x, y, scale, target.color());
            name += " · " + NavigationHud.range(player, target.point());
        }
        gui.nextStratum();
        var label = HudText.measure(client.font, name, 20 * scale, true);
        float left = (area.width - label.width()) * .5f, y = area.height - 40 * scale;
        float width = label.width() + 10, height = label.size() * 1.26f + 4;
        glassPlate(gui, left - 5, y - 2, width, height, height * .5f, GLASS_TINT);
        label.drawPlain(gui, client.font, left, y, INK);
    }

    private void targetArrow(GuiGraphicsExtractor gui, Viewport area, float x, float y, float scale, int color) {
        float centerX = area.width * .5f, centerY = area.height * .5f;
        float dx = x - centerX, dy = y - centerY;
        float ratio = Math.min((centerX - 82 * scale) / Math.max(1, Math.abs(dx)),
                (centerY - 75 * scale) / Math.max(1, Math.abs(dy)));
        MinimapHud.drawHeading(gui, client, centerX + dx * ratio, centerY + dy * ratio,
                PlayerMarker.ARROW,
                (float) Math.atan2(dy, dx) + net.minecraft.util.Mth.HALF_PI, Math.max(.65f, scale * .9f), color);
    }

    public static float compassEdge(float ui) { return (COMPASS_INSET + COMPASS_SIZE) * ui; }

    public static boolean overCompass(double x, double y, float ui) {
        float edge = compassEdge(ui), inset = COMPASS_INSET * ui;
        return x >= inset && y >= inset && x < edge && y < edge;
    }

    public void compass(GuiGraphicsExtractor gui, float ui) {
        float inset = COMPASS_INSET * ui, size = COMPASS_SIZE * ui, badge = COMPASS_BADGE * ui;
        float center = inset + size * .5f, radius = (COMPASS_SIZE * .5f - COMPASS_BADGE * .5f - 5) * ui;
        glassPlate(gui, inset, inset, size, size, 23 * ui, GLASS_TINT);
        for (int i = 0; i < DIRECTIONS.length; i++) {
            float x = center + (i == 1 ? radius : i == 3 ? -radius : 0);
            float y = center + (i == 0 ? -radius : i == 2 ? radius : 0);
            HudBadge.plate(gui, x - badge * .5f, y - badge * .5f, badge, badge, 5 * ui, INK);
            var label = HudText.measure(client.font, DIRECTIONS[i], 19 * ui);
            // For Inter's capital letters the center of the ink is 0.60 em below the text origin.
            label.drawPlain(gui, client.font, x - label.width() * .5f, y - label.size() * .60f, 0xff101113);
        }
    }

    private void centerText(GuiGraphicsExtractor gui, String text, float x, float y, float size, int color) {
        var label = HudText.measure(client.font, text, size, true);
        float left = x - label.width() * .5f;
        captionPlate(gui, left - 5, y - 2, label.width() + 10, label.size() * 1.26f + 4, 8, 100);
        label.drawPlain(gui, client.font, left, y, color);
    }

    @Override public void close() {
        if (view != null) view.close();
        view = null;
        displayedLayer = requestedLayer = backdropLayer = null;
        visibleWindow = null;
        visiblePages = List.of();
        pending.values().forEach(WorldArchive.Request::cancel);
        pending.clear();
        for (CachedPage page : pages.values()) page.close();
        pages.clear();
        glassArea = null;
        closeGlass(panelGlass);
        closeGlass(captionGlass);
    }

    private static void closeGlass(GlassTile[] tiles) {
        for (int i = 0; i < tiles.length; i++) {
            GlassTile tile = tiles[i];
            if (tile != null && tile.texture != null) tile.texture.close();
            tiles[i] = null;
        }
    }
}
