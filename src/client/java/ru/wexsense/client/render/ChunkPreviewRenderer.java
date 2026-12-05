package ru.wexsense.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.logging.LogUtils;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.buffers.TransientMemory;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.CompiledRenderPipeline;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.IndexType;
import com.mojang.renderpearl.api.pipeline.PolygonMode;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.FilterMode;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.Arrays;
import java.util.Optional;
import java.util.OptionalDouble;
import net.fabricmc.fabric.api.client.rendering.v1.PictureInPictureRendererRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.pip.PictureInPictureRenderer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.pip.PictureInPictureRenderState;
import org.joml.Matrix3x2f;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.map.ChunkPreview;

public final class ChunkPreviewRenderer implements AutoCloseable {
    private static final int MAX_TEXTURE_SIDE = 800;
    private static final Optional<Vector4fc> TRANSPARENT = Optional.of(new Vector4f());
    private static final RenderPipeline GPU_OPAQUE = gpuPipeline("chunk_preview_opaque", false, false);
    private static final RenderPipeline GPU_TRANSLUCENT = gpuPipeline("chunk_preview_translucent", true, false);
    private static final RenderPipeline GPU_OPAQUE_WIREFRAME = gpuPipeline("chunk_preview_opaque_wireframe", false, true);
    private static final RenderPipeline GPU_TRANSLUCENT_WIREFRAME = gpuPipeline("chunk_preview_translucent_wireframe", true, true);
    private final ChunkPreview chunk;
    private final int side, layer;
    private TextureTarget target, depthTarget;
    private TextureSetup setup;
    private Raster raster;
    private ByteBufferBuilder meshStorage;
    private View lastView;
    private float sceneX, sceneY, sceneWidth, sceneHeight;
    private boolean gpuFailed;

    private static RenderPipeline gpuPipeline(String name, boolean translucent, boolean wireframe) {
        return RenderPipeline.builder()
                .withLocation(WexSenseClient.id("pipeline/" + name))
                .withVertexShader(WexSenseClient.id("core/chunk_preview"))
                .withFragmentShader(WexSenseClient.id("core/chunk_preview"))
                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withColorTargetState(translucent ? new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
                        : ColorTargetState.DEFAULT)
                .withDepthStencilState(new DepthStencilState(
                        translucent ? CompareOp.LESS_THAN_OR_EQUAL : CompareOp.LESS_THAN, !translucent))
                .withPolygonMode(wireframe ? PolygonMode.WIREFRAME : PolygonMode.FILL)
                .withCull(false)
                .build();
    }

    public static void registerPictureInPicture() {
        PictureInPictureRendererRegistry.register(context -> new PreviewRenderer());
    }

    public ChunkPreviewRenderer(ChunkPreview chunk) {
        this.chunk = chunk;
        side = chunk.side();
        layer = chunk.layer();
    }

    public void draw(GuiGraphicsExtractor gui, int x, int y, int width, int height, int layers, double focusY,
                     double yaw, double pitch, double zoom, double panX, double panY) {
        sceneX = x;
        sceneY = y;
        sceneWidth = width;
        sceneHeight = height;
        if (width <= 0 || height <= 0) return;
        var pose = new Matrix3x2f(gui.pose());
        var scissor = gui.scissorStack.peek();
        var bounds = PictureInPictureRenderState.getBounds(x, y, x + width, y + height, pose, scissor);
        if (bounds == null) return;

        double resolution = Math.min(1, MAX_TEXTURE_SIDE / (double) Math.max(width, height));
        int w = Math.max(1, (int) Math.round(width * resolution)) * 2;
        int h = Math.max(1, (int) Math.round(height * resolution)) * 2;
        if (target == null || target.width != w || target.height != h) {
            close();
            // Allocate during extraction so the glass overlays can reference the same texture this frame.
            target = new TextureTarget("WexSense chunk preview", w, h, GpuFormat.RGBA8_UNORM, null);
            setup = TextureSetup.singleTexture(target.getColorTextureView(),
                    RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
            raster = new Raster(w, h);
        }
        boolean wireframe = !gpuFailed && Minecraft.getInstance().wireframe && RenderSystem.isWireframeAvailable();
        var view = new View(layers, focusY, yaw, pitch, zoom, (float) (panX * w / width), (float) (panY * h / height), wireframe);
        gui.guiRenderState.addPicturesInPictureState(new PreviewState(this, view, x, y, x + width, y + height,
                pose, scissor, bounds));
    }

    HudBadge.Glass glassBackdrop() {
        if (setup == null || sceneWidth <= 0 || sceneHeight <= 0) return null;
        return new HudBadge.Glass(setup, sceneX, sceneY, 0, 1, 1 / sceneWidth, 0, 0, -1 / sceneHeight, 1, null);
    }

    private void render(View view) {
        if (view.equals(lastView)) return;
        if (!gpuFailed) {
            try {
                renderGpu(view);
                lastView = view;
                return;
            } catch (RuntimeException e) {
                gpuFailed = true;
                closeGpu();
                LogUtils.getLogger().warn("WexSense GPU chunk preview failed; using CPU rendering", e);
            }
        }
        renderCpu(view);
        lastView = view.withoutWireframe();
    }

    private void renderCpu(View view) {
        raster.project(chunk, view.layers, view.focusY, view.yaw, view.pitch, view.zoom, view.panX, view.panY);
        try (var image = new NativeImage(raster.width, raster.height, false)) {
            // Upload bottom row first to match the render target's orientation for the blit and glass.
            for (int row = 0; row < raster.height; row++) {
                for (int col = 0; col < raster.width; col++) {
                    image.setPixel(col, raster.height - 1 - row, raster.pixels[row * raster.width + col]);
                }
            }
            RenderSystem.getDevice().createCommandEncoder().writeToTexture(target.getColorTexture(), image);
        }
    }

    private void renderGpu(View view) {
        if (depthTarget == null) {
            depthTarget = new TextureTarget("WexSense chunk preview depth", target.width, target.height, null, GpuFormat.D32_FLOAT);
            meshStorage = new ByteBufferBuilder(64 * 1024);
        }
        int layers = view.layers;
        double focusY = view.focusY;
        if (raster.surfaceLayers != layers) raster.collectSurface(chunk, layers);
        float scale = (float) (.88 * view.zoom * Math.min(raster.width, raster.height)
                / Math.hypot(side * Math.sqrt(2), chunk.height()));
        float sx = (float) Math.sin(view.yaw), cx = (float) Math.cos(view.yaw);
        float sy = (float) Math.sin(view.pitch), cy = (float) Math.cos(view.pitch);
        var stepX = new Point(cx * scale, -sx * sy * scale, -sx * cy);
        var stepY = new Point(0, -cy * scale, sy);
        var stepZ = new Point(sx * scale, cx * sy * scale, cx * cy);
        boolean positiveX = stepX.depth >= 0, positiveY = stepY.depth >= 0, positiveZ = stepZ.depth >= 0;
        int faceX = positiveX ? Raster.EAST : Raster.WEST, faceY = positiveY ? Raster.UP : Raster.DOWN;
        int faceZ = positiveZ ? Raster.SOUTH : Raster.NORTH, facing = faceX | faceY | faceZ;
        if (raster.translucentFacing != facing && !raster.translucent.isEmpty()) {
            raster.translucent.unstableSort((a, b) -> Integer.compare(
                    Raster.viewOrder(a, side, layer, positiveX, positiveY, positiveZ),
                    Raster.viewOrder(b, side, layer, positiveX, positiveY, positiveZ)));
            raster.translucentFacing = facing;
        }
        float centerY = Double.isNaN(focusY) ? layers * .5f
                : (float) Math.clamp(focusY - chunk.minY() + .5, .5, layers - .5);
        float offsetX = raster.width * .5f - side * .5f * (stepX.x + stepZ.x) + view.panX;
        float offsetY = raster.height * .5f - side * .5f * (stepX.y + stepZ.y) - centerY * stepY.y + view.panY;
        var projection = new GpuProjection(stepX, stepY, stepZ, offsetX, offsetY,
                faceX, faceY, faceZ, facing, positiveX, positiveY, positiveZ);
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var memory = encoder.transientMemory();
        var opaque = gpuMesh(memory, raster.surface, projection);
        var translucent = gpuMesh(memory, raster.translucent, projection);
        int count = Math.max(opaque == null ? 0 : opaque.count, translucent == null ? 0 : translucent.count);
        var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
        GpuBuffer indexBuffer = count == 0 ? null : indices.getBuffer(count);
        // Compiling and uploading may perform GPU work, so do both before opening the pass.
        var opaquePipeline = opaque == null ? null : RenderSystem.getCompiledPipeline(view.wireframe ? GPU_OPAQUE_WIREFRAME : GPU_OPAQUE);
        var translucentPipeline = translucent == null ? null
                : RenderSystem.getCompiledPipeline(view.wireframe ? GPU_TRANSLUCENT_WIREFRAME : GPU_TRANSLUCENT);
        try (RenderPass pass = encoder.createRenderPass(() -> "WexSense GPU chunk preview", target.getColorTextureView(),
                TRANSPARENT, depthTarget.getDepthTextureView(), OptionalDouble.of(1))) {
            if (opaque != null) drawMesh(pass, opaquePipeline, opaque, indexBuffer, indices.type());
            if (translucent != null) drawMesh(pass, translucentPipeline, translucent, indexBuffer, indices.type());
        }
    }

    private UploadedMesh gpuMesh(TransientMemory memory, IntArrayList blocks, GpuProjection projection) {
        if (blocks.isEmpty()) return null;
        var builder = new BufferBuilder(meshStorage, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_COLOR);
        for (int i = 0; i < blocks.size(); i++) {
            int block = blocks.getInt(i), faces = block & projection.facing;
            if (faces == 0) continue;
            int index = block >>> Raster.FACE_BITS;
            int x = index % side, y = index / layer, z = index / side % side;
            int color = chunk.colors()[index];
            float px = projection.offsetX + x * projection.stepX.x + z * projection.stepZ.x;
            float py = projection.offsetY + x * projection.stepX.y + y * projection.stepY.y + z * projection.stepZ.y;
            float pz = x * projection.stepX.depth + y * projection.stepY.depth + z * projection.stepZ.depth;
            int grain = (x * 73 ^ y * 151 ^ z * 199) & 7;
            float light = 1 - grain * .006f;
            if ((faces & projection.faceX) != 0) {
                gpuFace(builder, px, py, pz, projection.stepY, projection.stepZ,
                        projection.positiveX ? projection.stepX : null, color, projection.positiveX ? .65f : .82f, light);
            }
            if ((faces & projection.faceY) != 0) {
                gpuFace(builder, px, py, pz, projection.stepX, projection.stepZ,
                        projection.positiveY ? projection.stepY : null, color, projection.positiveY ? 1f : .53f, light);
            }
            if ((faces & projection.faceZ) != 0) {
                gpuFace(builder, px, py, pz, projection.stepX, projection.stepY,
                        projection.positiveZ ? projection.stepZ : null, color, projection.positiveZ ? .72f : .87f, light);
            }
        }
        try (var mesh = builder.build()) {
            if (mesh == null) return null;
            var vertices = memory.uploadGpu(mesh.vertexBuffer(), Float.BYTES, GpuBuffer.USAGE_VERTEX);
            return new UploadedMesh(vertices, mesh.drawState().indexCount());
        }
    }

    private void gpuFace(VertexConsumer output, float x, float y, float z, Point u, Point v, Point offset,
                         int color, float shade, float light) {
        if (offset != null) {
            x += offset.x;
            y += offset.y;
            z += offset.depth;
        }
        int alpha = color >>> 24;
        float illumination = shade * light * (alpha / 255f);
        int red = Math.round((color >> 16 & 255) * illumination);
        int green = Math.round((color >> 8 & 255) * illumination);
        int blue = Math.round((color & 255) * illumination);
        for (int i = 0; i < 4; i++) {
            float a = i == 1 || i == 2 ? 1 : 0, b = i >= 2 ? 1 : 0;
            float screenX = x + a * u.x + b * v.x, screenY = y + a * u.y + b * v.y;
            float depth = z + a * u.depth + b * v.depth;
            // Keep depth strictly inside [0, 1] for both RenderPearl clip-space conventions.
            output.addVertex(screenX / raster.width * 2 - 1, 1 - screenY / raster.height * 2,
                    .5f - .49f * depth / (side * 2f + chunk.height())).setColor(red, green, blue, alpha);
        }
    }

    private static void drawMesh(RenderPass pass, CompiledRenderPipeline pipeline, UploadedMesh mesh,
                                 GpuBuffer indices, IndexType indexType) {
        pass.setPipeline(pipeline);
        pass.setVertexBuffer(0, mesh.vertices);
        pass.setIndexBuffer(indices, indexType);
        pass.drawIndexed(mesh.count, 1, 0, 0, 0);
    }

    private void closeGpu() {
        if (meshStorage != null) meshStorage.close();
        if (depthTarget != null) depthTarget.destroyBuffers();
        meshStorage = null;
        depthTarget = null;
    }

    @Override public void close() {
        closeGpu();
        if (target != null) target.destroyBuffers();
        target = null;
        setup = null;
        raster = null;
        lastView = null;
    }

    private record View(int layers, double focusY, double yaw, double pitch, double zoom,
                        float panX, float panY, boolean wireframe) {
        View withoutWireframe() {
            return wireframe ? new View(layers, focusY, yaw, pitch, zoom, panX, panY, false) : this;
        }
    }

    private record PreviewState(ChunkPreviewRenderer preview, View view, int x0, int y0, int x1, int y1,
                                Matrix3x2f pose, ScreenRectangle scissorArea, ScreenRectangle bounds)
            implements PictureInPictureRenderState {
        @Override public float scale() { return 1; }
    }

    private static final class PreviewRenderer extends PictureInPictureRenderer<PreviewState> {
        @Override public void prepare(PreviewState state, GuiRenderState gui, FeatureRenderDispatcher dispatcher, int guiScale) {
            var preview = state.preview;
            if (preview.target == null) return;
            // Keep the target per preview so the panel's glass can sample it, even on cached frames.
            preview.render(state.view);
            var blit = new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, preview.setup,
                    state.pose, state.x0, state.y0, state.x1, state.y1, 0, 1, 1, 0, 0xffffffff, state.scissorArea, state.bounds);
            gui.addBlitToCurrentLayer(blit);
        }

        @Override public Class<PreviewState> getRenderStateClass() { return PreviewState.class; }
        @Override protected void renderToTexture(PreviewState state, PoseStack poses, SubmitNodeCollector collector) { }
        @Override protected String getTextureLabel() { return "WexSense chunk preview"; }
    }

    private record UploadedMesh(GpuBufferSlice vertices, int count) { }
    private record Point(float x, float y, float depth) { }
    private record GpuProjection(Point stepX, Point stepY, Point stepZ, float offsetX, float offsetY,
                                 int faceX, int faceY, int faceZ, int facing,
                                 boolean positiveX, boolean positiveY, boolean positiveZ) { }

    static final class Raster {
        private static final int WEST = 1, EAST = 2, DOWN = 4, UP = 8, NORTH = 16, SOUTH = 32, FACE_BITS = 6;
        final int width, height;
        final int[] pixels;
        private final float[] depth;
        private final IntArrayList surface = new IntArrayList();
        private final IntArrayList translucent = new IntArrayList();
        private int surfaceLayers = -1;
        private int translucentFacing;

        Raster(int width, int height) {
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

        private static int viewOrder(int block, int side, int layer, boolean positiveX, boolean positiveY, boolean positiveZ) {
            int index = block >>> FACE_BITS;
            int x = index % side, y = index / layer, z = index / side % side;
            return (positiveY ? y : -y) * layer + (positiveZ ? z : -z) * side + (positiveX ? x : -x);
        }

        private void collectSurface(ChunkPreview chunk, int layers) {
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
    }
}
