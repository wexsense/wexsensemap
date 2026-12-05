package ru.wexsense.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.map.Navigation.Target;
import ru.wexsense.client.map.TerrainMap;

final class NavigationHud {
    static final int GUIDANCE_INK = 0xfffafafa;
    private static final int FLOOR_INK = 0xffd4ecff;
    private final TerrainMap terrain;

    NavigationHud(TerrainMap terrain) { this.terrain = terrain; }

    void draw(GuiGraphicsExtractor gui, Minecraft client, MapClip clip, double mapX, double mapZ,
              float pixelsPerBlock, float cos, float sin, Vec3 player, Target target, HudBadge.Glass glass) {
        var navigation = WexSenseClient.navigation();
        boolean floors = terrain.showsFloors();
        if (clip.half() < 24 || (!floors && target == null)) return;
        gui.nextStratum();
        var view = new View(clip, mapX, mapZ, pixelsPerBlock, cos, sin);
        for (Vec3 point : navigation.trailPoints()) {
            var p = view.project(point);
            if (!view.fits(p, 3)) continue;
            int x = Math.round(clip.x() + p.x), y = Math.round(clip.y() + p.y);
            gui.fill(x - 2, y - 2, x + 2, y + 2, 0xd01d3136);
            gui.fill(x - 1, y - 1, x + 1, y + 1, 0xff67ddd0);
        }
        if (floors) {
            int y = terrain.floorY();
            for (var passage : navigation.floorPassages()) {
                if (Math.abs(passage.entry().y - y) > 2) continue;
                Point p = view.project(passage.entry());
                if (!view.fits(p, 9)) continue;
                var arrow = HudText.measure(client.font, passage.direction() > 0 ? "↑" : "↓", 12);
                badge(gui, client, arrow, clip.x() + p.x, clip.y() + p.y - 6, false, null);
            }
            var floor = text(terrain.isFloorSelected() ? "floor_selected" : "floor_auto", y);
            label(gui, client, view, floor.getString(), "Y " + y, false, null);
        }
        if (target == null) return;
        Vec3 point = target.point();
        String name = HudMarkers.plainCaption(target.name().getString(50));
        if (point == null) {
            label(gui, client, view, name, name, true, glass);
            return;
        }
        Point p = view.project(point);
        float side = Math.clamp(clip.half() * .13f, 9, 16);
        if (view.fits(p, side * .9f)) {
            int x = Math.round(clip.x() + p.x), y = Math.round(clip.y() + p.y);
            int offset = Math.max(3, Math.round(side * .46f));
            gui.fill(x - offset, y - offset, x + offset + 1, y - offset + 1, 0xff171a20);
            gui.fill(x - offset, y + offset, x + offset + 1, y + offset + 1, 0xff171a20);
            gui.fill(x - offset, y - offset - 1, x + offset + 1, y - offset, target.color());
            gui.fill(x - offset, y + offset + 1, x + offset + 1, y + offset + 2, target.color());
        } else {
            float length = (float) Math.hypot(p.x, p.y);
            float dx = p.x / length, dy = p.y / length;
            float low = 0, high = Math.min(length, clip.half() * 1.42f);
            for (int i = 0; i < 10; i++) {
                float distance = (low + high) * .5f;
                if (view.fits(new Point(dx * distance, dy * distance), side + 6)) low = distance;
                else high = distance;
            }
            float x = clip.x() + dx * low, y = clip.y() + dy * low;
            gui.pose().pushMatrix().translate(x, y).rotate((float) Math.atan2(dy, dx));
            try {
                gui.fill(-5, -3, 5, 3, 0xe61c2028);
                gui.fill(-5, -1, 5, 1, target.color());
                gui.fill(1, -4, 3, 4, 0xfff1f4fa);
                gui.fill(3, -2, 5, 2, 0xfff1f4fa);
            } finally {
                gui.pose().popMatrix();
            }
        }
        String range = range(player, point);
        label(gui, client, view, name.isBlank() ? range : name + " · " + range, range, true, glass);
    }

    static String range(Vec3 player, Vec3 point) {
        long distance = Math.round(player.distanceTo(point)), height = Math.round(point.y - player.y);
        return height == 0 ? text("distance", distance).getString()
                : text("distance_vertical", distance, height > 0 ? "+" : "−", Math.abs(height)).getString();
    }

    private static void label(GuiGraphicsExtractor gui, Minecraft client, View view, String text, String shortText,
                              boolean guidance, HudBadge.Glass glass) {
        float size = Math.clamp(view.clip.half() * .12f, 10, 15);
        float dy = view.clip.half() * (guidance ? .48f : -.51f);
        float y = view.clip.y() + dy - size * .6f;
        float inner = view.clip.half() - view.clip.radius();
        float cornerY = Math.max(0, Math.abs(dy) + size * .75f + 3 - inner);
        float width = Math.min(view.clip.half() * 1.32f,
                2 * (inner + (float) Math.sqrt(Math.max(0, view.clip.radius() * view.clip.radius() - cornerY * cornerY))) - 10);
        if (width < 10) return;
        var label = HudText.measure(client.font, text, size, true);
        if (label.width() > width) label = HudText.measure(client.font, shortText, size, true);
        if (label.width() > width) label = HudText.measure(client.font, shortText, size * width / label.width(), true);
        badge(gui, client, label, view.clip.x(), y, guidance, glass);
    }

    private static void badge(GuiGraphicsExtractor gui, Minecraft client, HudText.Label label, float x, float top,
                              boolean guidance, HudBadge.Glass glass) {
        float left = x - label.width() * .5f, height = label.size() * 1.35f;
        if (guidance) {
            HudBadge.navigationGlass(gui, left - 5, top - 1, label.width() + 10, height + 2, glass);
        } else {
            HudBadge.plate(gui, left - 5, top - 1, label.width() + 10, height + 2, height * .36f, 0xf21b2028);
        }
        label.drawPlain(gui, client.font, left, top + .5f, guidance ? GUIDANCE_INK : FLOOR_INK);
    }

    private static Component text(String key, Object... args) {
        return Component.translatable("wexsensemap.hud.navigation." + key, args);
    }

    private record Point(float x, float y) { }

    private record View(MapClip clip, double x, double z, float scale, float cos, float sin) {
        Point project(Vec3 point) {
            float dx = (float) (point.x - x) * scale, dz = (float) (point.z - z) * scale;
            return new Point(dx * cos - dz * sin, dx * sin + dz * cos);
        }

        boolean fits(Point p, float padding) {
            return clip.contains(Math.abs(p.x) + padding, Math.abs(p.y) + padding);
        }
    }
}
