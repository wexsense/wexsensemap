package ru.wexsense.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.TextureSetup;

/** One world-color snapshot shared by the HUD elements that requested glass in this frame. */
public final class BackdropCopy {
    private static TextureTarget target;
    private static TextureSetup textures;
    private static boolean requested;
    private static boolean failed;

    private BackdropCopy() { }

    public static void beginFrame() { requested = false; }

    static TextureSetup request(Minecraft client) {
        if (failed) return null;
        var source = client.gameRenderer.mainRenderTarget();
        if (source.width <= 0 || source.height <= 0 || source.getColorTexture() == null) return null;
        try {
            if (target == null || target.width != source.width || target.height != source.height
                    || target.getColorTexture().getFormat() != source.getColorTexture().getFormat()) {
                close();
                target = new TextureTarget("WexSense world backdrop", source.width, source.height,
                        source.getColorTexture().getFormat(), null);
                textures = TextureSetup.singleTexture(target.getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            }
            requested = true;
            return textures;
        } catch (RuntimeException e) {
            fail(e);
            return null;
        }
    }

    // GUI extraction precedes the world pass; the texture must be filled at draw time instead.
    public static void capture(RenderTarget source) {
        if (!requested || failed || target == null) return;
        requested = false;
        if (target.width != source.width || target.height != source.height) return;
        try {
            // The OpenGL backend treats the supplied width and height as absolute blit endpoints.
            // A full zero-origin copy has the same semantics there and in the Vulkan backend.
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(source.getColorTexture(),
                    target.getColorTexture(), 0, 0, 0, 0, 0, source.width, source.height);
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    private static void fail(RuntimeException error) {
        failed = true;
        LogUtils.getLogger().warn("WexSense could not capture the glass backdrop; later frames will use tint only", error);
    }

    public static void close() {
        if (target != null) target.destroyBuffers();
        target = null;
        textures = null;
        requested = false;
    }
}
