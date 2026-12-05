package ru.wexsense.client.render;

import net.minecraft.client.Minecraft;

/** Limits glass badges per HUD pass; all badges reuse the current world snapshot. */
final class BadgeScene {
    private final int slots;
    private int used;

    BadgeScene(int slots) { this.slots = slots; }

    void beginFrame() { used = 0; }

    HudBadge.Glass capture(Minecraft client, float x, float y, float width, float height) {
        if (used == slots) return null;
        var source = client.gameRenderer.mainRenderTarget();
        if (x + width <= 0 || y + height <= 0 || x >= source.width || y >= source.height) return null;
        var textures = BackdropCopy.request(client);
        if (textures == null) return null;
        used++;
        return new HudBadge.Glass(textures, 0, 0, 0, 1,
                1f / source.width, 0, 0, -1f / source.height, 1f, null);
    }
}
