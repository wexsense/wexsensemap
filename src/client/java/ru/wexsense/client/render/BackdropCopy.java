package ru.wexsense.client.render;

import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import org.lwjgl.opengl.GL30;

/** Unscaled color copy between separate render targets. Coordinates use the GPU's bottom-left origin. */
final class BackdropCopy {
    private BackdropCopy() { }

    static void copy(GpuTexture src, GpuTexture dst, int sx, int sy, int dx, int dy, int width, int height) {
        var device = RenderSystem.getDevice();
        if (!(device instanceof GlDevice gl) || !(src instanceof GlTexture from) || !(dst instanceof GlTexture to)) {
            device.createCommandEncoder().copyTextureToTexture(src, dst, 0, dx, dy, sx, sy, width, height);
            return;
        }
        // 1.21.11's GL encoder forwards width/height as absolute blit endpoints. For a
        // nonzero crop origin that stretches or flips the source rectangle instead of copying it.
        int source = from.getFbo(gl.directStateAccess(), null), target = to.getFbo(gl.directStateAccess(), null);
        int read = GlStateManager.getFrameBuffer(GL30.GL_READ_FRAMEBUFFER);
        int draw = GlStateManager.getFrameBuffer(GL30.GL_DRAW_FRAMEBUFFER);
        GlStateManager._disableScissorTest();
        try {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, source);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
            GlStateManager._glBlitFrameBuffer(sx, sy, sx + width, sy + height, dx, dy, dx + width, dy + height,
                    GL30.GL_COLOR_BUFFER_BIT, GL30.GL_NEAREST);
        } finally {
            GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
        }
    }
}
