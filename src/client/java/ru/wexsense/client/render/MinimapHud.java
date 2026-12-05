package ru.wexsense.client.render;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.PlayerMarker;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.gui.LayoutEditorScreen;
import ru.wexsense.client.gui.WorldMapScreen;
import ru.wexsense.client.map.TerrainMap;

public final class MinimapHud implements AutoCloseable {
    private static final Component[] DIRECTIONS = {
            Component.translatable("wexsensemap.hud.n"),
            Component.translatable("wexsensemap.hud.e"),
            Component.translatable("wexsensemap.hud.s"),
            Component.translatable("wexsensemap.hud.w")
    };
    private static final RenderPipeline COMPASS_BADGE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/compass_badge"))
                    .withVertexShader("core/position_tex_color")
                    .withFragmentShader(WexSenseClient.id("core/compass_badge"))
                    .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR).withPrimitiveTopology(PrimitiveTopology.QUADS)
                    .build());
    private static final Identifier CROSS = iconTexture("plus"), DIAMOND = iconTexture("diamond");
    private static final Identifier ARROW = iconTexture("navigation");
    private static final RenderPipeline ARROW_PIPELINE = RenderPipelines.register(
            RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
                    .withLocation(WexSenseClient.id("pipeline/player_arrow"))
                    .withFragmentShader(WexSenseClient.id("core/player_arrow"))
                    .build());
    private static final int INK = 0xfff5f5f5;
    private static final int COMPASS_INK = 0xff0b0b0b;
    private static final float HELD_MAP_SPAN = 64f, MIN_HELD_MAP_SPAN = 16f;
    private static final double ZOOM_STEP = Math.log(2) / 3; // Three wheel notches double the magnification.
    private static final double MAX_PAN = 48; // Keep a panned view within the player-centered terrain atlas.
    private static final int EDGE_GAP = 12, REFERENCE_SHORT_SIDE = 720, MARKER_REFERENCE_SIZE = 272;
    private final MapSurface surface;
    private final NavigationHud navigation;
    private final HudMarkers markers = new HudMarkers();
    private final MapMotion motion = new MapMotion();
    private final List<HudText.RadarCaption> captions = new ArrayList<>();
    private final WaypointOverlay waypoints = new WaypointOverlay();
    private final BadgeScene mapDistanceScene = new BadgeScene(1);
    private float zoom, heldSpan = HELD_MAP_SPAN, animatedHeldSpan = HELD_MAP_SPAN;
    private boolean zoomSession, dragging, hideNeko;
    private double panX, panZ;
    private String coords;
    private int lastX, lastY, lastZ;

    public record Layout(int x, int y, int size) { }
    private record Pointer(double x, double y) { }
    private record Hover(int index, float x, float y, int side) { }

    public MinimapHud(TerrainMap terrain) {
        surface = new MapSurface(terrain);
        navigation = new NavigationHud(terrain);
    }

    public void reset() {
        endZoom();
        zoom = 0f;
        animatedHeldSpan = heldSpan = HELD_MAP_SPAN;
        panX = panZ = 0;
        waypoints.clearAim();
        coords = null;
        markers.reset();
        motion.reset();
    }

    public void handleRadarChat(Component message) {
        if (!hideNeko && message.getString().contains("asurankascs")) hideNeko = true;
    }

    public void resetRadarChat() { hideNeko = false; }

    public void tick(Minecraft client, Settings settings, boolean worldMapRadar) {
        updateZoomSession(client, settings);
        markers.collect(client, settings, worldMapRadar);
    }

    HudMarkers markers() { return markers; }

    public double zoomedReach() {
        // During the zoom transition both the pan offset and the view radius interpolate together.
        return Math.max(Math.abs(panX), Math.abs(panZ)) + Math.max(heldSpan, animatedHeldSpan) * Math.sqrt(.5);
    }

    public static Layout layout(Minecraft client, Settings settings) {
        var window = client.getWindow();
        return layout(settings, window.getWidth(), window.getHeight());
    }

    private static double resolutionScale(int width, int height) {
        return Math.max(1, Math.min(width, height)) / (double) REFERENCE_SHORT_SIDE;
    }

    public static int layoutInset(int width, int height) {
        return (int) Math.round(EDGE_GAP * resolutionScale(width, height));
    }

    static Layout layout(Settings settings, int width, int height) {
        int inset = layoutInset(width, height);
        int size = Math.min((int) Math.round(settings.size), Math.min(width, height) - 2 * inset);
        int travelX = width - size - 2 * inset, travelY = height - size - 2 * inset;
        int dx = Math.min(settings.offsetX, travelX), dy = Math.min(settings.offsetY, travelY);
        int x = settings.centerX ? travelX / 2 : switch (settings.corner) {
            case TOP_LEFT, BOTTOM_LEFT -> dx;
            case TOP_RIGHT, BOTTOM_RIGHT -> travelX - dx;
        };
        int y = settings.centerY ? travelY / 2 : switch (settings.corner) {
            case TOP_LEFT, TOP_RIGHT -> dy;
            case BOTTOM_LEFT, BOTTOM_RIGHT -> travelY - dy;
        };
        return new Layout(inset + x, inset + y, size);
    }

    public void render(GuiGraphicsExtractor gui, DeltaTracker time) {
        Minecraft client = Minecraft.getInstance();
        Settings settings = WexSenseClient.config().active();
        if (!settings.enabled || !hasWorld(client) || client.gui.screen() instanceof LayoutEditorScreen || client.gui.screen() instanceof WorldMapScreen) {
            motion.reset();
            return;
        }
        float elapsed = time.getRealtimeDeltaTicks();
        float blend = 1f - (float) Math.exp(-Math.max(0, elapsed) * 0.34);
        boolean active = updateZoomSession(client, settings);
        zoom = Mth.lerp(blend, zoom, active ? 1f : 0f);
        if (active) animatedHeldSpan = Mth.lerp(blend, animatedHeldSpan, heldSpan);
        else if (zoom < .001f) panX = panZ = 0;
        float delta = time.getGameTimeDeltaPartialTick(true);
        var center = client.player.getPosition(delta);
        motion.update(center.x, center.z, client.player.getViewYRot(delta), elapsed);
        Layout position = layout(client, settings);
        var window = client.getWindow();
        Pointer pointer = client.gui.screen() instanceof ChatScreen && !client.mouseHandler.isMouseGrabbed()
                ? new Pointer(client.mouseHandler.getScaledXPos(window) * window.getGuiScale(),
                        client.mouseHandler.getScaledYPos(window) * window.getGuiScale()) : null;
        draw(gui, client, settings, position.x, position.y, position.size, delta, false, motion.x, motion.z, motion.yaw, pointer);
    }

    public void renderWaypoints(GuiGraphicsExtractor gui, DeltaTracker time) {
        Minecraft client = Minecraft.getInstance();
        Settings settings = WexSenseClient.config().active();
        if (!showWorldWaypoints(client, settings)) {
            waypoints.clearAim();
            return;
        }
        gui.nextStratum();
        gui.pose().pushMatrix().scale(1f / client.getWindow().getGuiScale());
        try {
            waypoints.draw(gui, client, layout(client, settings), settings);
        } finally {
            gui.pose().popMatrix();
        }
        // Keep subsequent HUD elements, especially the vanilla crosshair, above the overlay.
        gui.nextStratum();
    }

    public void endZoom() {
        zoomSession = dragging = false;
    }

    private boolean updateZoomSession(Minecraft client, Settings settings) {
        if (!WexSenseClient.zooming() || !canControlMap(client, settings)) {
            endZoom();
            return false;
        }
        if (!zoomSession) {
            zoomSession = true;
            heldSpan = animatedHeldSpan = HELD_MAP_SPAN;
            panX = panZ = 0;
        }
        return true;
    }

    private static boolean canControlMap(Minecraft client, Settings settings) {
        return settings.enabled && hasWorld(client) && !client.gui.hud.isHidden() && !client.isPaused()
                && client.gui.screen() == null && client.gui.overlay() == null && client.isWindowActive()
                && client.mouseHandler.isMouseGrabbed();
    }

    public boolean scrollZoom(Minecraft client, double vertical) {
        Settings settings = WexSenseClient.config().active();
        if (!settings.smartWheel || vertical == 0 || !Double.isFinite(vertical)
                || !updateZoomSession(client, settings)) return false;
        double scroll = client.options.discreteMouseScroll().get() ? Math.signum(vertical) : vertical;
        double steps = scroll * client.options.mouseWheelSensitivity().get();
        heldSpan = (float) Math.clamp(heldSpan * Math.exp(-steps * ZOOM_STEP), MIN_HELD_MAP_SPAN, HELD_MAP_SPAN);
        return true;
    }

    public boolean middlePress(Minecraft client) {
        Settings settings = WexSenseClient.config().active();
        if (!settings.smartWheel) {
            dragging = false;
            waypoints.clearAim();
            return false;
        }
        if (updateZoomSession(client, settings)) {
            dragging = true;
            waypoints.clearAim();
            return true;
        }
        if (client.gui.screen() == null && showWorldWaypoints(client, settings) && !client.isPaused() && client.mouseHandler.isMouseGrabbed()) {
            waypoints.middlePress(client, settings);
        } else {
            waypoints.clearAim();
        }
        return false;
    }

    public void middleRelease() { dragging = false; }

    public boolean dragMap(Minecraft client, double dx, double dy) {
        Settings settings = WexSenseClient.config().active();
        if (!settings.smartWheel) {
            dragging = false;
            return false;
        }
        if (!dragging || !updateZoomSession(client, settings)) return false;
        var window = client.getWindow();
        int size = layout(client, settings).size;
        if (size < 24 || !Double.isFinite(dx) || !Double.isFinite(dy)) return true;
        double blocksPerPixel = mapSpan(settings) / size;
        double x = dx * window.getWidth() / Math.max(1, window.getScreenWidth()) * blocksPerPixel;
        double y = dy * window.getHeight() / Math.max(1, window.getScreenHeight()) * blocksPerPixel;
        float angle = settings.rotateWithPlayer ? -heading(motion.yaw) : 0f;
        double cos = Math.cos(angle), sin = Math.sin(angle);
        // Inverse rotation: dragging right/down moves the map content right/down, not its center.
        panX -= x * cos + y * sin;
        panZ -= y * cos - x * sin;
        double length = Math.hypot(panX, panZ);
        if (length > MAX_PAN) {
            panX *= MAX_PAN / length;
            panZ *= MAX_PAN / length;
        }
        return true;
    }

    private float mapSpan(Settings settings) { return Mth.lerp(zoom, settings.mapSpan, animatedHeldSpan); }

    private static float heading(float yaw) { return (yaw + 180f) * Mth.DEG_TO_RAD; }

    private static boolean showWorldWaypoints(Minecraft client, Settings settings) {
        return settings.enabled && (settings.waypoints || settings.showDeaths(WexSenseClient.worldScope())) && hasWorld(client)
                && !client.gui.hud.isHidden() && (client.gui.screen() == null || client.gui.screen() instanceof ChatScreen) && client.gui.overlay() == null
                && client.options.getCameraType().isFirstPerson();
    }

    public boolean renderPreview(GuiGraphicsExtractor gui, Settings settings, int x, int y, int size, float partialTick,
                                 double mouseX, double mouseY) {
        Minecraft client = Minecraft.getInstance();
        if (!hasWorld(client) || size < 24) return false;
        var center = client.player.getPosition(partialTick);
        draw(gui, client, settings, x, y, size, partialTick, true, center.x, center.z, client.player.getViewYRot(partialTick),
                Double.isFinite(mouseX) && Double.isFinite(mouseY) ? new Pointer(mouseX, mouseY) : null);
        return true;
    }

    private static boolean hasWorld(Minecraft client) {
        return client.player != null && client.level != null && WexSenseClient.dimension() != null;
    }

    static float cornerRadius(int size, int rounding) { return size * (rounding / 200f); }

    private void draw(GuiGraphicsExtractor gui, Minecraft client, Settings settings, int x, int y, int size, float delta,
                      boolean preview, double playerX, double playerZ, float yaw, Pointer pointer) {
        if (size < 24) return;
        float radius = cornerRadius(size, settings.rounding);
        float heading = heading(yaw);
        float angle = settings.rotateWithPlayer ? -heading : 0f;
        float cos = (float) Math.cos(angle), sin = (float) Math.sin(angle);
        float half = size * .5f, cx = x + half, cy = y + half;
        float span = preview ? settings.mapSpan : mapSpan(settings);
        double offsetX = preview ? 0 : zoom * panX, offsetZ = preview ? 0 : zoom * panZ;
        double mapX = playerX + offsetX, mapZ = playerZ + offsetZ;
        float pixelsPerBlock = size / span;
        float markerScale = Math.clamp(size / (float) MARKER_REFERENCE_SIZE, .55f, 1.35f);
        int guiScale = client.getWindow().getGuiScale();
        gui.pose().pushMatrix();
        try {
            gui.pose().scale(1f / guiScale);
            var target = !preview && half >= 24 ? WexSenseClient.navigation().target() : null;
            var terrainGlass = surface.draw(gui, client, settings, x, y, size, radius, mapX, mapZ, span,
                    cos, sin, preview, target != null);
            var badgeGlass = terrainGlass == null || (markers.fixedCount == 0 && target == null)
                    ? null : terrainGlass.asBadgeGlass();
            var waypointGlass = markers.fixedCount == 0 ? null : badgeGlass;
            // The terrain shader stores its corner radius in an eight-bit vertex attribute.
            float clipRadius = Math.round(radius / half * 255) * half / 255;
            var clip = new MapClip(cx, cy, half, clipRadius);
            var hover = drawMarkers(gui, client, settings, clip, mapX, mapZ, pixelsPerBlock, cos, sin,
                    markerScale, delta, waypointGlass, pointer);
            if (!preview) navigation.draw(gui, client, clip, mapX, mapZ, pixelsPerBlock, cos, sin,
                    client.player.getPosition(delta), target, badgeGlass);
            drawCaptions(gui, client, settings.captionOpacity, clip, preview ? null : terrainGlass, guiScale);
            if (settings.compass) drawCompass(gui, client, cx, cy, half, radius, cos, sin);
            if (settings.playerMarker != PlayerMarker.OFF) {
                float dx = (float) -offsetX * pixelsPerBlock, dz = (float) -offsetZ * pixelsPerBlock;
                float markerX = dx * cos - dz * sin, markerY = dx * sin + dz * cos;
                float markerHeading = settings.rotateWithPlayer ? 0f : heading;
                float padding = 12 * markerScale * (Math.abs(Mth.cos(markerHeading)) + Math.abs(Mth.sin(markerHeading))) + 1;
                if (fits(markerX, markerY, half, clipRadius, padding)) {
                    gui.nextStratum();
                    drawHeading(gui, client, cx + markerX, cy + markerY, settings.playerMarker,
                            markerHeading, markerScale, 0xff000000 | settings.playerMarkerColor);
                }
            }
            if (settings.coordinates) drawCoordinates(gui, client, x, y, size);
            if (hover != null && settings.markerDistanceOpacity > 0) {
                float gap = hover.side * .5f + 4 * markerScale;
                float top = hover.y - gap - 20 * markerScale;
                if (top < 0) top = hover.y + gap;
                gui.nextStratum();
                mapDistanceScene.beginFrame();
                HudText.drawDistance(gui, client, markers.distance(hover.index, client.player.getPosition(delta)),
                        markers.fixedName(hover.index), hover.x, top, markerScale, settings.markerDistanceOpacity,
                        settings.blur && !preview ? mapDistanceScene : null,
                        waypointGlass == null ? null : waypointGlass.clipped(clip));
            }
        } finally {
            gui.pose().popMatrix();
        }
    }

    private Hover drawMarkers(GuiGraphicsExtractor gui, Minecraft client, Settings settings, MapClip clip,
                              double mapX, double mapZ, float pixelsPerBlock, float cos, float sin,
                              float markerScale, float delta, HudBadge.Glass waypointGlass, Pointer pointer) {
        float cx = clip.x(), cy = clip.y(), half = clip.half(), radius = clip.radius();
        float baseSize = Math.clamp(markerScale * 12.5f, 10.5f, 15f);
        int limit = settings.radar ? markers.count : markers.fixedCount;
        Hover hover = null;
        captions.clear();
        boolean pointerOnMap = pointer != null && clip.contains((float) Math.abs(pointer.x - cx), (float) Math.abs(pointer.y - cy));
        for (int i = limit - 1; i >= 0; i--) {
            if (!markers.isVisible(client, i) || (hideNeko && markers.isPlayerNamed(i, "1WantNEKO"))) continue;
            var category = markers.category[i];
            var style = category == null ? null : settings.radarStyle(category);
            if (style != null && !style.visible()) continue;
            float dx = (float) (markers.x(i, delta) - mapX) * pixelsPerBlock;
            float dz = (float) (markers.z(i, delta) - mapZ) * pixelsPerBlock;
            float mx = cx + dx * cos - dz * sin, my = cy + dx * sin + dz * cos;
            boolean showIcon = style == null || style.icons;
            int side = showIcon ? markers.iconSize(i, markerScale, style) : 0;
            // Captions may reach the map even when their icon would cross the border.
            if (style != null && style.names) {
                addCaption(client, clip, i, captionAnchor(mx, my, side, 1f), baseSize, style.nameScale / 100f);
            }
            boolean fixed = i < markers.fixedCount;
            if (fixed && settings.markerOpacity == 0) continue;
            float stroke = fixed ? 1f : 0f;
            float halfIcon = side * .5f + stroke;
            if (showIcon && fits(mx - cx, my - cy, half, radius, halfIcon + 1f)) {
                float hitHalf = halfIcon + 2f;
                if (fixed && pointerOnMap
                        && Math.abs(pointer.x - mx) <= hitHalf && Math.abs(pointer.y - my) <= hitHalf) {
                    hover = new Hover(i, mx, my, side);
                }
                switch (markers.type[i]) {
                    case HudMarkers.WAYPOINT, HudMarkers.DEATH -> WaypointBadge.draw(gui, client, mx, my, side,
                            markers.color[i], markers.fixedName(i), stroke, settings.markerOpacity, null, waypointGlass);
                    case HudMarkers.ENTITY -> markers.drawEntityIcon(gui, client, i, mx, my, side, style.rounding);
                    default -> { }
                }
            }
        }
        return hover;
    }

    private void addCaption(Minecraft client, MapClip clip, int index, Anchor anchor, float baseSize, float scale) {
        float size = baseSize * scale;
        float pad = 2 * scale + 1;
        float top = anchor.y - pad, bottom = anchor.y + size * 1.3f + pad;
        if (top >= clip.y() + clip.half() || bottom <= clip.y() - clip.half()) return;
        String name = markers.caption(index);
        if (name.isEmpty()) return;
        var label = HudText.measureRadar(client.font, name, size);
        float left = anchor.x - label.width() * .5f;
        if (clip.intersects(left - pad, top, left + label.width() + pad, bottom)) {
            captions.add(new HudText.RadarCaption(label, left, anchor.y, scale, 2 * scale, scale,
                    size * 1.16f + 2 * scale));
        }
    }

    private void drawCaptions(GuiGraphicsExtractor gui, Minecraft client, int opacity, MapClip clip,
                              MapSurface.CaptionGlass glass, int guiScale) {
        if (captions.isEmpty()) return;
        // Names closer to A have priority: draw in reverse alphabetical order so they end up on top,
        // their glass stays translucent and shows the names drawn beneath.
        captions.sort(Comparator.comparing((HudText.RadarCaption c) -> c.label().text(),
                String.CASE_INSENSITIVE_ORDER).reversed());
        // GUI bounds keep overlapping elements in submission order and batch disjoint captions.
        gui.nextStratum();
        boolean legacyCaptionLayers = Boolean.getBoolean("wexsense.test.legacyCaptionLayers");
        for (int i = 0; i < captions.size(); i++) {
            if (legacyCaptionLayers) gui.nextStratum();
            HudText.drawCaption(gui, client, captions.get(i), opacity, glass, clip, guiScale);
        }
    }

    static Anchor captionAnchor(float x, float y, int side, float scale) {
        return new Anchor(x, y + side * .5f + 3 * scale);
    }

    record Anchor(float x, float y) { }

    private static boolean fits(float x, float y, float half, float radius, float padding) {
        // In the first quadrant this is the far corner of the icon's square.
        float dx = Math.abs(x) + padding - (half - radius), dy = Math.abs(y) + padding - (half - radius);
        float outerX = Math.max(0, dx), outerY = Math.max(0, dy);
        return Math.sqrt(outerX * outerX + outerY * outerY) + Math.min(Math.max(dx, dy), 0) <= radius;
    }

    private static Identifier iconTexture(String name) {
        return WexSenseClient.id("textures/gui/sprites/hud/" + name + ".png");
    }

    static void drawHeading(GuiGraphicsExtractor gui, Minecraft client, float cx, float cy, PlayerMarker marker,
                                    float heading, float scale, int tint) {
        Identifier texture = switch (marker) {
            case CROSS -> CROSS;
            case DIAMOND -> DIAMOND;
            case ARROW -> ARROW;
            case OFF -> null;
        };
        if (texture == null) return;
        RenderPipeline pipeline = marker == PlayerMarker.ARROW ? ARROW_PIPELINE : RenderPipelines.GUI_TEXTURED;
        float side = marker == PlayerMarker.DIAMOND ? Math.round(24 * scale) : 24 * scale;
        gui.pose().pushMatrix().translate(cx, cy).rotate(heading);
        try {
            HudQuads.smoothSquare(gui, pipeline, HudQuads.smoothTexture(client, texture), 0, 0, side, tint);
        } finally {
            gui.pose().popMatrix();
        }
    }

    private static void drawCompass(GuiGraphicsExtractor gui, Minecraft client, float cx, float cy, float half, float radius,
                                    float cos, float sin) {
        int side = Math.clamp(Math.round(half * .12f), 13, 19);
        float size = side * .78f;
        for (int i = 0; i < DIRECTIONS.length; i++) {
            float dx = switch (i) { case 0 -> sin; case 1 -> cos; case 2 -> -sin; default -> -cos; };
            float dy = switch (i) { case 0 -> -cos; case 1 -> sin; case 2 -> cos; default -> -sin; };
            float low = 0, high = half * Mth.SQRT_OF_TWO;
            for (int step = 0; step < 12; step++) {
                float r = (low + high) * .5f;
                if (fits(dx * r, dy * r, half, radius, side * .5f + 2.5f)) low = r;
                else high = r;
            }
            float x = cx + dx * low, y = cy + dy * low;
            HudQuads.square(gui, COMPASS_BADGE, TextureSetup.noTexture(), x - side * .5f, y - side * .5f,
                    side, 0, 1, 0, 1, COMPASS_INK);
            var label = HudText.measure(client.font, DIRECTIONS[i].getString(), size);
            label.draw(gui, client.font, x - label.width() * .5f, y - size * .58f, INK);
        }
    }

    private void drawCoordinates(GuiGraphicsExtractor gui, Minecraft client, int x, int y, int size) {
        var player = client.player;
        int bx = player.getBlockX(), by = player.getBlockY(), bz = player.getBlockZ();
        if (coords == null || bx != lastX || by != lastY || bz != lastZ) {
            coords = bx + " " + by + " " + bz;
            lastX = bx;
            lastY = by;
            lastZ = bz;
        }
        float textSize = Math.clamp(size * .065f, 12f, 18f);
        var label = HudText.measure(client.font, coords, textSize);
        float available = Math.max(1f, size - 6f);
        if (label.width() > available) label = HudText.measure(client.font, coords, textSize * available / label.width());
        int gap = 3;
        int line = (int) Math.ceil(label.size() * 1.23f) + gap;
        int textY = y + size + gap;
        if (textY + line > client.getWindow().getHeight()) textY = y >= line ? y - line : Math.max(0, y + size - line);
        label.draw(gui, client.font, x + (size - label.width()) / 2, textY, INK);
    }

    @Override public void close() {
        surface.close();
    }
}
