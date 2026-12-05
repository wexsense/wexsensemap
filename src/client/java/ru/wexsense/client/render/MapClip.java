package ru.wexsense.client.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Rounded map mask in framebuffer pixels, shared by caption text and backgrounds. */
record MapClip(float x, float y, float half, float radius) {
    static final VertexFormat FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("UV0", GpuFormat.RG32_FLOAT)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("UV1", GpuFormat.RG16_SINT)
            .addAttribute("UV2", GpuFormat.RG16_SINT)
            .addAttribute("Normal", GpuFormat.RGBA8_SNORM).build();

    void vertex(VertexConsumer vertex, float px, float py) {
        vertex.setUv1(fixed(px - x), fixed(py - y)).setUv2(fixed(half), fixed(radius));
    }

    private static int fixed(float value) { return Math.clamp(Math.round(value * 4), -32768, 32767); }

    boolean intersects(float left, float top, float right, float bottom) {
        float dx = Math.max(0, Math.max(left - x, x - right));
        float dy = Math.max(0, Math.max(top - y, y - bottom));
        return contains(dx, dy);
    }

    boolean contains(float dx, float dy) {
        return contains(dx, dy, half, radius);
    }

    static boolean contains(double dx, double dy, float half, float radius) {
        float inner = half - radius;
        return dx <= half && dy <= half && Math.hypot(Math.max(0, dx - inner), Math.max(0, dy - inner)) <= radius;
    }

    // The vanilla fallback (glyphs not in our atlas) cannot take custom mask attributes.
    // Clip it to inward-rounded strips; only the strips overlapping this short label are relevant.
    void drawFallback(GuiGraphicsExtractor gui, float top, float bottom, int scale, Runnable draw) {
        int start = (int) Math.ceil((y - half) / scale), end = (int) Math.floor((y + half) / scale);
        int first = Math.max(start, (int) Math.floor(top / scale));
        int last = Math.min(end, (int) Math.ceil(bottom / scale));
        for (int row = first; row < last;) {
            int inset = inset(row, scale);
            int next = row + 1;
            while (next < last && inset(next, scale) == inset) next++;
            int left = (int) Math.ceil((x - half + inset) / scale);
            int right = (int) Math.floor((x + half - inset) / scale);
            if (left < right) {
                gui.enableScissor(left * scale, row * scale, right * scale, next * scale);
                try { draw.run(); } finally { gui.disableScissor(); }
            }
            row = next;
        }
    }

    private int inset(int row, int scale) {
        float dy = Math.max(Math.abs(row * scale - y), Math.abs((row + 1) * scale - y));
        float corner = Math.max(0, dy - (half - radius));
        return (int) Math.ceil(radius - Math.sqrt(Math.max(0, radius * radius - corner * corner)));
    }
}
