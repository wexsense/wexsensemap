package ru.wexsense.client.render;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import ru.wexsense.client.WexSenseClient;

/** Shared badge for a saved waypoint or death, on the map and in the world. */
final class WaypointBadge {
    static final int DEATH_COLOR = 0xffff7777;
    private static final Identifier SKULL = WexSenseClient.id("textures/gui/sprites/hud/skull.png");

    private WaypointBadge() { }

    static void draw(GuiGraphicsExtractor gui, Minecraft client, float x, float y, float side, int color, String name,
                     float stroke, int opacity, BadgeScene capture, HudBadge.Glass terrain) {
        if (opacity == 0) return;
        float left = x - side * .5f, top = y - side * .5f;
        var scene = capture == null || opacity == 100 ? null : capture.capture(client, left, top, side, side);
        int ink = HudBadge.opacity(inkColor(color), opacity);
        HudBadge.glass(gui, left, top, side, side, HudBadge.opacity(color, opacity), ink, stroke, scene,
                opacity == 100 ? null : terrain);
        if (name == null) {
            HudQuads.smoothSquare(gui, RenderPipelines.GUI_TEXTURED, HudQuads.smoothTexture(client, SKULL),
                    x, y, side * .66f, ink);
        } else {
            String text = HudMarkers.plainCaption(name);
            String initial = text.isEmpty() ? "?" : Character.toString(Character.toUpperCase(text.codePointAt(0)));
            var letter = HudText.measure(client.font, initial, side * .77f);
            letter.drawPlain(gui, client.font, x - letter.width() * .5f, y - letter.size() * .61f, ink);
        }
    }

    private static int inkColor(int color) {
        return ARGB.red(color) * 3 + ARGB.green(color) * 6 + ARGB.blue(color) >= 1330 ? 0xff11151e : 0xfff5f5f5;
    }
}
