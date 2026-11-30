package ru.wexsense.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.TextureSetup;

/** Small framebuffer crops. A slot cannot be overwritten until the submitted HUD is drawn. */
final class BadgeScene implements AutoCloseable {
    private static final int PAD = 8;
    private final TextureTarget[] crops;
    private int used;
    private boolean failed;

    BadgeScene(int slots) { crops = new TextureTarget[slots]; }

    void beginFrame() { used = 0; }

    HudBadge.Glass capture(Minecraft client, float x, float y, float width, float height) {
        if (failed || used == crops.length) return null;
        var source = client.getMainRenderTarget();
        int left = Math.max(0, (int) Math.floor(x) - PAD);
        int right = Math.min(source.width, (int) Math.ceil(x + width) + PAD);
        int top = Math.max(0, (int) Math.floor(y) - PAD);
        int bottom = Math.min(source.height, (int) Math.ceil(y + height) + PAD);
        int w = right - left, h = bottom - top;
        if (w <= 0 || h <= 0) return null;
        int slot = used++;
        try {
            var crop = crops[slot];
            if (crop == null || crop.width < w || crop.height < h) {
                int capacityX = Math.max(crop == null ? 0 : crop.width, (w + 31) & ~31);
                int capacityY = Math.max(crop == null ? 0 : crop.height, (h + 31) & ~31);
                if (crop != null) crop.destroyBuffers();
                crops[slot] = null;
                crops[slot] = crop = new TextureTarget("WexSense waypoint backdrop", capacityX, capacityY, false);
            }
            // Put a clipped crop against the texture edge on the clipped side so the sampler
            // cannot read stale padding, including when a window is smaller than the slot.
            int dstX = right == source.width && left > 0 ? crop.width - w : 0;
            int dstY = top == 0 && bottom < source.height ? crop.height - h : 0;
            BackdropCopy.copy(source.getColorTexture(), crop.getColorTexture(), left, source.height - bottom,
                    dstX, dstY, w, h);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            return new HudBadge.Glass(TextureSetup.singleTexture(crop.getColorTextureView(), sampler),
                    left, bottom, (float) dstX / crop.width, (float) dstY / crop.height,
                    1f / crop.width, 0, 0, -1f / crop.height, 1f, null);
        } catch (RuntimeException e) {
            failed = true;
            LogUtils.getLogger().warn("WexSense waypoint glass capture failed; using the unblurred tint", e);
            return null;
        }
    }

    @Override public void close() {
        for (var crop : crops) if (crop != null) crop.destroyBuffers();
    }
}
