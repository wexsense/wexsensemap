package ru.wexsense.client.render;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import ru.wexsense.client.map.ChunkPreview;

/** Voxel surfaces shared by the GPU preview and its software fallback. */
final class ChunkPreviewRaster {
    static final int WEST = 1, EAST = 2, DOWN = 4, UP = 8, NORTH = 16, SOUTH = 32, FACE_BITS = 6;
    final int width, height;
    final int[] pixels;
    private final float[] depth;
    final IntArrayList surface = new IntArrayList();
    final IntArrayList translucent = new IntArrayList();
    int surfaceLayers = -1;
    int translucentFacing;

    ChunkPreviewRaster(int width, int height) {
        this.width = width;
        this.height = height;
        pixels = new int[width * height];
        depth = new float[pixels.length];
    }

    int resolve(int x, int y) {
        int a = y * 2 * width + x * 2, b = a + width;
        int c0 = pixels[a], c1 = pixels[a + 1], c2 = pixels[b], c3 = pixels[b + 1];
        if (c0 == c1 && c0 == c2 && c0 == c3) return c0;
        // Empty samples are transparent black. Average in premultiplied form at silhouettes.
        return (averageChannel(c0, c1, c2, c3, 24) << 24) | (averageChannel(c0, c1, c2, c3, 16) << 16)
                | (averageChannel(c0, c1, c2, c3, 8) << 8) | averageChannel(c0, c1, c2, c3, 0);
    }

    private static int averageChannel(int a, int b, int c, int d, int shift) {
        return ((a >>> shift & 255) + (b >>> shift & 255) + (c >>> shift & 255) + (d >>> shift & 255) + 2) / 4;
    }

    void project(ChunkPreview chunk, int layers, double yaw, double pitch, double zoom, float panX, float panY) {
        project(chunk, layers, Double.NaN, yaw, pitch, zoom, panX, panY);
    }

    void project(ChunkPreview chunk, int layers, double focusY, double yaw, double pitch, double zoom,
                 float panX, float panY) {
        Arrays.fill(pixels, 0);
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        int side = chunk.side(), layer = chunk.layer();
        if (surfaceLayers != layers) collectSurface(chunk, layers);
        float scale = (float) (.88 * zoom * Math.min(width, height) / Math.hypot(side * Math.sqrt(2), chunk.height()));
        float sx = (float) Math.sin(yaw), cx = (float) Math.cos(yaw);
        float sy = (float) Math.sin(pitch), cy = (float) Math.cos(pitch);
        var stepX = new Point(cx * scale, -sx * sy * scale, -sx * cy);
        var stepY = new Point(0, -cy * scale, sy);
        var stepZ = new Point(sx * scale, cx * sy * scale, cx * cy);
        boolean positiveX = stepX.depth >= 0, positiveY = stepY.depth >= 0, positiveZ = stepZ.depth >= 0;
        int faceX = positiveX ? EAST : WEST, faceY = positiveY ? UP : DOWN, faceZ = positiveZ ? SOUTH : NORTH;
        int facing = faceX | faceY | faceZ;
        if (translucentFacing != facing && !translucent.isEmpty()) {
            // Along an orthographic ray every coordinate moves monotonically toward the viewer.
            // Sort voxels far to near by their coordinates in that direction.
            translucent.unstableSort((a, b) -> Integer.compare(viewOrder(a, side, layer, positiveX, positiveY, positiveZ),
                    viewOrder(b, side, layer, positiveX, positiveY, positiveZ)));
            translucentFacing = facing;
        }
        float centerY = Double.isNaN(focusY) ? layers * .5f
                : (float) Math.clamp(focusY - chunk.minY() + .5, .5, layers - .5);
        float offsetX = width * .5f - side * .5f * (stepX.x + stepZ.x) + panX;
        float offsetY = height * .5f - side * .5f * (stepX.y + stepZ.y) - centerY * stepY.y + panY;
        var alongX = new Face(stepY, stepZ, positiveX ? .65f : .82f);
        var alongY = new Face(stepX, stepZ, positiveY ? 1f : .53f);
        var alongZ = new Face(stepX, stepY, positiveZ ? .72f : .87f);

        for (int pass = 0; pass < 2; pass++) {
            IntArrayList blocks = pass == 0 ? surface : translucent;
            for (int i = 0; i < blocks.size(); i++) {
                int block = blocks.getInt(i), faces = block & facing;
                if (faces == 0) continue;
                int index = block >>> FACE_BITS;
                int x = index % side, y = index / layer, z = index / side % side;
                int color = chunk.colors()[index];
                float px = offsetX + x * stepX.x + z * stepZ.x;
                float py = offsetY + x * stepX.y + y * stepY.y + z * stepZ.y;
                float pz = x * stepX.depth + y * stepY.depth + z * stepZ.depth;
                // Keep block boundaries visible on broad surfaces of the same material.
                int grain = (x * 73 ^ y * 151 ^ z * 199) & 7;
                float light = 1 - grain * .006f;
                if ((faces & faceX) != 0) {
                    alongX.rasterize(px, py, pz, positiveX ? stepX : null, color, light);
                }
                if ((faces & faceY) != 0) {
                    alongY.rasterize(px, py, pz, positiveY ? stepY : null, color, light);
                }
                if ((faces & faceZ) != 0) {
                    alongZ.rasterize(px, py, pz, positiveZ ? stepZ : null, color, light);
                }
            }
        }
    }

    static int viewOrder(int block, int side, int layer, boolean positiveX, boolean positiveY, boolean positiveZ) {
        int index = block >>> FACE_BITS;
        int x = index % side, y = index / layer, z = index / side % side;
        return (positiveY ? y : -y) * layer + (positiveZ ? z : -z) * side + (positiveX ? x : -x);
    }

    void collectSurface(ChunkPreview chunk, int layers) {
        surface.clear();
        translucent.clear();
        translucentFacing = 0;
        int[] colors = chunk.colors();
        int side = chunk.side(), layer = chunk.layer();
        // Test adjacency across the whole area, including where two chunks meet.
        for (int y = 0, index = 0; y < layers; y++) for (int z = 0; z < side; z++) for (int x = 0; x < side; x++, index++) {
            int color = colors[index];
            if (color == 0) continue;
            int faces = 0;
            if (x == 0 || showsFace(color, colors[index - 1])) faces |= WEST;
            if (x == side - 1 || showsFace(color, colors[index + 1])) faces |= EAST;
            if (y == 0 || showsFace(color, colors[index - layer])) faces |= DOWN;
            if (y == layers - 1 || showsFace(color, colors[index + layer])) faces |= UP;
            if (z == 0 || showsFace(color, colors[index - side])) faces |= NORTH;
            if (z == side - 1 || showsFace(color, colors[index + side])) faces |= SOUTH;
            if (faces != 0) (color >>> 24 == 255 ? surface : translucent).add(index << FACE_BITS | faces);
        }
        surfaceLayers = layers;
    }

    private static boolean showsFace(int color, int neighbor) {
        return neighbor >>> 24 < 255 && neighbor != color;
    }

    private static int over(int front, int back, int transmitted) {
        return front + (((back >>> 24) * transmitted + 127) / 255 << 24)
                + (((back >>> 16 & 255) * transmitted + 127) / 255 << 16)
                + (((back >>> 8 & 255) * transmitted + 127) / 255 << 8)
                + ((back & 255) * transmitted + 127) / 255;
    }

    private final class Face {
        private final Point u, v;
        private final float shade, inverse, left, right, top, bottom;

        Face(Point u, Point v, float shade) {
            this.u = u;
            this.v = v;
            this.shade = shade;
            float determinant = u.x * v.y - u.y * v.x;
            inverse = Math.abs(determinant) < 1e-5f ? 0 : 1 / determinant;
            left = Math.min(0, u.x) + Math.min(0, v.x);
            right = Math.max(0, u.x) + Math.max(0, v.x);
            top = Math.min(0, u.y) + Math.min(0, v.y);
            bottom = Math.max(0, u.y) + Math.max(0, v.y);
        }

        void rasterize(float x, float y, float z, Point offset, int color, float light) {
            if (inverse == 0) return;
            if (offset != null) {
                x += offset.x;
                y += offset.y;
                z += offset.depth;
            }
            int x0 = Math.max(0, (int) Math.ceil(x + left - .5f));
            int x1 = Math.min(width - 1, (int) Math.floor(x + right - .5f));
            int y0 = Math.max(0, (int) Math.ceil(y + top - .5f));
            int y1 = Math.min(height - 1, (int) Math.floor(y + bottom - .5f));
            int alpha = color >>> 24;
            int transmitted = 255 - alpha;
            float illumination = shade * light * (alpha / 255f);
            int red = Math.round((color >> 16 & 255) * illumination);
            int green = Math.round((color >> 8 & 255) * illumination);
            int blue = Math.round((color & 255) * illumination);
            int shaded = alpha << 24 | red << 16 | green << 8 | blue;
            for (int row = y0; row <= y1; row++) for (int col = x0; col <= x1; col++) {
                float dx = col + .5f - x, dy = row + .5f - y;
                float a = (dx * v.y - dy * v.x) * inverse;
                float b = (dy * u.x - dx * u.y) * inverse;
                if (a < -.0001f || a > 1.0001f || b < -.0001f || b > 1.0001f) continue;
                float distance = z + a * u.depth + b * v.depth;
                int index = row * width + col;
                if (distance <= depth[index] + (transmitted == 0 ? 0 : .0001f)) continue;
                // Keep the nearest processed depth so a shared edge cannot apply the same layer twice.
                depth[index] = distance;
                if (transmitted == 0) {
                    pixels[index] = shaded;
                } else {
                    pixels[index] = over(shaded, pixels[index], transmitted);
                }
            }
        }
    }
    record Point(float x, float y, float depth) { }
}
