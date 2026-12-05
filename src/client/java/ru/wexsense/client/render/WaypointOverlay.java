package ru.wexsense.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.DeathMark;
import ru.wexsense.client.config.ConfigStore.Marker;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.config.ConfigStore.Waypoint;
import ru.wexsense.client.config.MarkerDoubleClick;

/** In-view markers projected from the live camera, independent of terrain and map zoom. */
final class WaypointOverlay implements AutoCloseable {
    private static final int MAX_BLURRED_BADGES = 16;
    private static final long MAX_AIM_AGE_NS = 300_000_000L;
    private static final float MARKER_SIDE = 16f, BADGE_PADDING = 3f;
    private final List<Target> candidates = new ArrayList<>();
    private final BadgeScene scene = new BadgeScene(MAX_BLURRED_BADGES + 1);
    private final Vector4f clip = new Vector4f();
    private final MarkerDoubleClick deletion = new MarkerDoubleClick();
    private Marker aimed;
    private ClientLevel aimLevel;
    private long aimTime;

    void clearAim() {
        aimed = null;
        aimLevel = null;
        deletion.clear();
    }

    void middlePress(Minecraft client, Settings settings) {
        long now = System.nanoTime();
        if (settings.markerOpacity == 0 || aimed == null || aimLevel != client.level || now - aimTime > MAX_AIM_AGE_NS
                || client.gameRenderer.getMainCamera().entity() != client.player) {
            clearAim();
            return;
        }
        var config = WexSenseClient.config();
        String world = WexSenseClient.worldScope(), dimension = WexSenseClient.dimension();
        Marker target = aimed;
        boolean valid = switch (target) {
            case Waypoint mark -> settings.waypoints && mark.enabled && mark.world.equals(world)
                    && mark.dimension.equals(dimension) && config.waypoints().contains(mark);
            case DeathMark mark -> settings.showDeaths(world) && mark.enabled && mark.world.equals(world)
                    && mark.dimension.equals(dimension) && config.deaths().contains(mark);
            default -> false;
        };
        if (!valid) {
            clearAim();
            return;
        }
        if (!deletion.press(target, now)) return;
        clearAim();
        if (!config.removeMarker(target)) return;
        if (target instanceof Waypoint mark) {
            client.gui.setOverlayMessage(Component.translatable("wexsensemap.hud.waypoint_deleted", mark.name), false);
        } else {
            client.gui.setOverlayMessage(Component.translatable("wexsensemap.hud.death_deleted"), false);
        }
    }

    void draw(GuiGraphics gui, Minecraft client, MinimapHud.Layout map, Settings settings) {
        var camera = client.gameRenderer.getMainCamera();
        if (settings.markerOpacity == 0 || !camera.isInitialized() || camera.entity() != client.player) {
            clearAim();
            return;
        }
        var frame = (WaypointProjection) client.levelRenderer;
        var eye = frame.wexsense$projectionEye();
        if (eye == null) {
            clearAim();
            return;
        }
        var window = client.getWindow();
        int width = window.getWidth(), height = window.getHeight(), guiScale = window.getGuiScale();
        float cx = width * .5f, cy = height * .5f;
        float scale = Math.clamp(Math.min(width, height) / 720f, .8f, 1.5f);
        float margin = 8 * scale;
        Box view = new Box(margin, margin, width - margin, height - margin);
        List<Box> reserved = List.of(mapBounds(map, height, settings.coordinates),
                new Box(cx - 116 * guiScale, height - 42 * guiScale, cx + 116 * guiScale, height));
        Projection projection = new Projection(eye, frame.wexsense$worldToClip(), cx, cy, scale, view, reserved);
        String world = WexSenseClient.worldScope(), dimension = WexSenseClient.dimension();
        var config = WexSenseClient.config();
        candidates.clear();
        scene.beginFrame();
        BadgeScene capture = settings.blur ? scene : null;
        if (settings.waypoints) {
            for (var mark : config.waypoints()) {
                if (mark.enabled && mark.world.equals(world) && mark.dimension.equals(dimension)) {
                    project(projection, mark.x, mark.y, mark.z, mark.name, ARGB.opaque(mark.color), mark);
                }
            }
        }
        if (settings.showDeaths(world)) {
            var deaths = config.deaths();
            for (int i = deaths.size() - 1; i >= 0; i--) {
                var death = deaths.get(i);
                if (death.enabled && death.world.equals(world) && death.dimension.equals(dimension)) {
                    project(projection, death.x, death.y, death.z, null, WaypointBadge.DEATH_COLOR, death);
                }
            }
        }
        // Use the same order for compositing and aiming: the nearest badge is on top.
        candidates.sort(Comparator.comparingDouble(Target::distanceSquared));
        // Match the center of vanilla's 15-GUI-pixel crosshair, including GUI-scale rounding.
        float aimX = ((gui.guiWidth() - 15) / 2 + 7.5f) * guiScale;
        float aimY = ((gui.guiHeight() - 15) / 2 + 7.5f) * guiScale;
        float half = MARKER_SIDE * scale * .5f;
        boolean canAim = client.screen == null;
        int hovered = -1;
        float closest = Float.POSITIVE_INFINITY;
        for (int i = 0; canAim && i < candidates.size(); i++) {
            Target target = candidates.get(i);
            if (Math.abs(aimX - target.x) <= half + 2 * scale && Math.abs(aimY - target.y) <= half + 2 * scale) {
                hovered = i;
                break;
            }
            // Looking straight at the world anchor also works if no badge covers the crosshair.
            float dx = aimX - target.x, dy = aimY - target.anchorY;
            float score = dx * dx + dy * dy;
            if (score <= 100 * scale * scale && score < closest) {
                closest = score;
                hovered = i;
            }
        }
        for (int i = candidates.size() - 1; i >= 0; i--) {
            Target target = candidates.get(i);
            WaypointBadge.draw(gui, client, target.x, target.y, 2 * half, target.color, target.name,
                    1.3f, settings.markerOpacity, i < MAX_BLURRED_BADGES ? capture : null, null);
        }
        Marker nextAim = hovered < 0 ? null : candidates.get(hovered).marker;
        deletion.retain(aimLevel == client.level ? nextAim : null);
        aimed = nextAim;
        aimLevel = client.level;
        aimTime = System.nanoTime();
        if (hovered >= 0 && settings.markerDistanceOpacity > 0) {
            Target target = candidates.get(hovered);
            gui.nextStratum();
            HudText.drawDistance(gui, client, Math.sqrt(target.distanceSquared), target.name, target.x,
                    target.y - half - 22 * scale, scale, settings.markerDistanceOpacity, capture, null);
        }
    }

    @Override public void close() { scene.close(); }

    private void project(Projection p, int bx, int by, int bz, String name, int color, Marker marker) {
        double dx = bx + .5 - p.eye.x, dy = by + 1.15 - p.eye.y, dz = bz + .5 - p.eye.z;
        double distanceSquared = dx * dx + dy * dy + dz * dz;
        if (distanceSquared < 1) return;
        p.worldToClip.transform((float) dx, (float) dy, (float) dz, 1f, clip);
        // Divide by positive clip W only. Don't clip against the terrain render distance.
        if (!(clip.w > .05f)) return;
        float x = p.cx * (1f + clip.x / clip.w);
        float y = p.cy * (1f - clip.y / clip.w);
        if (!Float.isFinite(x) || !Float.isFinite(y) || x < p.view.left || x > p.view.right
                || y < p.view.top || y > p.view.bottom) return;
        float half = MARKER_SIDE * p.scale * .5f;
        // Anchor above the point so aiming toward a waypoint doesn't cover the crosshair.
        float badgeY = y - half - 8 * p.scale;
        Box bounds = new Box(x - half - BADGE_PADDING, badgeY - half - BADGE_PADDING,
                x + half + BADGE_PADDING, badgeY + half + BADGE_PADDING);
        if (!p.view.contains(bounds) || p.reserved.stream().anyMatch(bounds::overlaps)) return;
        candidates.add(new Target(name, color, marker, distanceSquared, x, badgeY, y));
    }

    private static Box mapBounds(MinimapHud.Layout map, int height, boolean coordinates) {
        int top = map.y(), bottom = top + map.size();
        if (coordinates) {
            float textSize = Math.clamp(map.size() * .065f, 12f, 18f);
            int row = (int) Math.ceil(textSize * 1.23f) + 6;
            if (bottom + row <= height) bottom += row;
            else if (top >= row) top -= row;
        }
        return new Box(map.x() - 3, top - 3, map.x() + map.size() + 3, bottom + 3);
    }

    private record Box(float left, float top, float right, float bottom) {
        boolean overlaps(Box other) {
            return left < other.right && right > other.left && top < other.bottom && bottom > other.top;
        }

        boolean contains(Box other) {
            return left <= other.left && right >= other.right && top <= other.top && bottom >= other.bottom;
        }
    }

    private record Projection(Vec3 eye, Matrix4fc worldToClip, float cx, float cy, float scale,
                              Box view, List<Box> reserved) { }

    private record Target(String name, int color, Marker marker, double distanceSquared, float x, float y, float anchorY) { }
}
