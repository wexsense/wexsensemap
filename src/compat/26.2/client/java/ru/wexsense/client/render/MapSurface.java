package ru.wexsense.client.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.PrimitiveTopology;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.joml.Matrix3x2f;
import ru.wexsense.client.WexSenseClient;
import ru.wexsense.client.config.ConfigStore.Settings;
import ru.wexsense.client.map.TerrainMap;

import java.util.Arrays;

final class MapSurface implements AutoCloseable {
    private static final int WIDTH = TerrainMap.SIDE * 16;
    private static final VertexFormat FORMAT = VertexFormat.builder(0)
            .addAttribute("Position", GpuFormat.RGB32_FLOAT)
            .addAttribute("UV0", GpuFormat.RG32_FLOAT)
            .addAttribute("Color", GpuFormat.RGBA8_UNORM)
            .addAttribute("Normal", GpuFormat.RGBA8_SNORM)
            .addAttribute("UV1", GpuFormat.RG16_SINT).build();
    private static final RenderPipeline PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GUI_TEXTURED_SNIPPET)
            .withLocation(WexSenseClient.id("pipeline/map_panel"))
            .withVertexShader(WexSenseClient.id("core/map_panel"))
            .withFragmentShader(WexSenseClient.id("core/map_panel"))
            .withVertexBinding(0, FORMAT).withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
            .build());
    private final TerrainMap terrain;
    private DynamicTexture atlas;
    private long atlasRevision = Long.MIN_VALUE;
    private final int[][] atlasTiles = new int[TerrainMap.SIDE * TerrainMap.SIDE][];
    private final int[] opaqueRows = new int[TerrainMap.SIDE];
    private final int[] dirtyRows = new int[TerrainMap.SIDE];
    private final int[] changedRows = new int[TerrainMap.SIDE];
    private static final int ROW_MASK = (1 << TerrainMap.SIDE) - 1;
    private boolean atlasVisible, atlasDepth;
    private TextureSetup plainTextures, captionTextures;
    private GpuSampler terrainSampler, backdropSampler;

    MapSurface(TerrainMap terrain) { this.terrain = terrain; }

    CaptionGlass draw(GuiGraphicsExtractor gui, Minecraft client, Settings settings, int x, int y, int size,
                      float radius, double centerX, double centerZ, float span, float cos, float sin, boolean preview,
                      boolean navigation) {
        int surfaceShade = settings.nightShade && client.level.dimensionType().hasSkyLight()
                ? nightShade(client.level.getDefaultClockTime()) : 255;
        int shade = terrain.isDepthView() ? 255 : surfaceShade;
        terrain.setMixedSurfaceShade(surfaceShade);
        updateAtlas(settings.terrain, settings.incrementalAtlas);
        // The texture is a ring of world chunks, not a scrolling image. Reduce the position
        // before converting to float, so precision stays stable near the world border.
        double mapX = centerX - (double) terrain.centerX() * 16 + TerrainMap.atlasSlot(terrain.centerX()) * 16;
        double mapZ = centerZ - (double) terrain.centerZ() * 16 + TerrainMap.atlasSlot(terrain.centerZ()) * 16;
        float u = (float) (mapX / WIDTH), v = (float) (mapZ / WIDTH);
        float halfSpan = span / (2 * WIDTH);
        int glass = Math.round(settings.glass * 2.55f);
        TextureSetup backdrop = !preview && settings.blur && glass < 255
                && !completeAroundView(centerX, centerZ, span, cos, sin) ? BackdropCopy.request(client) : null;
        boolean blurred = backdrop != null;
        int packed = glass << 24 | Math.round(radius / size * 510) << 16 | shade << 8 | (blurred ? 1 : 0);
        panel(gui, x, y, size, u, v, cos * halfSpan, sin * halfSpan, packed, backdrop);
        boolean captions = !preview && settings.radar && settings.captionOpacity < 100;
        boolean markers = settings.markerOpacity > 0 && (settings.markerOpacity < 100
                || settings.markerDistanceOpacity > 0 && settings.markerDistanceOpacity < 100)
                && (settings.waypoints || settings.showDeaths(WexSenseClient.worldScope()));
        if (!settings.terrain || !settings.blur || (!captions && !markers && !navigation)) return null;
        if (captionTextures == null) {
            captionTextures = TextureSetup.singleTexture(atlas.getTextureView(), terrainSampler);
        }
        // The captions blur the terrain atlas locally, independently of the minimap's world backdrop.
        return new CaptionGlass(captionTextures, x + size * .5f, y + size * .5f, u, v,
                cos * span / (WIDTH * size), sin * span / (WIDTH * size), shade,
                atlas.getTextureView(), terrainSampler);
    }

    record CaptionGlass(TextureSetup textures, float cx, float cy, float u, float v, float c, float s, int shade,
                        GpuTextureView terrainView, GpuSampler terrainSampler) {
        HudBadge.Glass asBadgeGlass() { return new HudBadge.Glass(textures, cx, cy, u, v, c, s, -s, c, shade / 255f, null); }

        /** Terrain backdrop plus MSDF atlas for the combined caption pipeline. */
        TextureSetup textTextures(GpuTextureView msdfView, GpuSampler clamp) {
            return TextureSetup.doubleTexture(terrainView, terrainSampler, msdfView, clamp);
        }
    }

    private void panel(GuiGraphicsExtractor gui, int x, int y, int size, float u, float v, float c, float s,
                       int packed, TextureSetup backdrop) {
        var samplerCache = RenderSystem.getSamplerCache();
        var repeat = samplerCache.getRepeat(FilterMode.LINEAR);
        var clamp = samplerCache.getClampToEdge(FilterMode.LINEAR);
        if (terrainSampler != repeat || backdropSampler != clamp) {
            terrainSampler = repeat;
            backdropSampler = clamp;
            plainTextures = TextureSetup.doubleTexture(atlas.getTextureView(), repeat, atlas.getTextureView(), clamp);
            captionTextures = null;
        }
        var textures = backdrop == null ? plainTextures
                : TextureSetup.doubleTexture(atlas.getTextureView(), repeat, backdrop.texure0(), backdrop.sampler0());
        float inverseWidth = backdrop == null ? 0 : 1f / backdrop.texure0().getWidth(0);
        float inverseHeight = backdrop == null ? 0 : 1f / backdrop.texure0().getHeight(0);
        Matrix3x2f pose = new Matrix3x2f(gui.pose());
        ScreenRectangle scissor = gui.scissorStack.peek();
        ScreenRectangle bounds = new ScreenRectangle(x, y, size, size).transformMaxBounds(pose);
        if (scissor != null) bounds = bounds.intersection(scissor);
        if (bounds == null) return;
        gui.guiRenderState.addGuiElement(new Panel(textures, pose, x, y, size, u, v, c, s, packed, inverseWidth, inverseHeight, scissor, bounds));
    }

    private void updateAtlas(boolean visible, boolean incremental) {
        long revision = terrain.revision();
        boolean depth = terrain.isDepthView(), depthChanged = depth != atlasDepth;
        if (atlas != null && visible == atlasVisible && (!visible || !depthChanged && revision == atlasRevision)) return;
        boolean fresh = atlas == null;
        if (fresh) atlas = new DynamicTexture("WexSense terrain atlas", WIDTH, WIDTH, true);
        Arrays.fill(changedRows, 0);
        if (!incremental || fresh || !visible || !atlasVisible || depthChanged || !terrain.collectAtlasChanges(atlasRevision, changedRows)) {
            Arrays.fill(changedRows, ROW_MASK);
        }
        atlasVisible = visible;
        atlasDepth = depth;
        atlasRevision = revision;
        Arrays.fill(dirtyRows, 0);
        var pixels = atlas.getPixels();
        int startX = terrain.centerX() - TerrainMap.RADIUS;
        int startZ = terrain.centerZ() - TerrainMap.RADIUS;
        int originX = TerrainMap.atlasSlot(startX), originZ = TerrainMap.atlasSlot(startZ);
        for (int z = 0; z < TerrainMap.SIDE; z++) {
            int pz = z * 16;
            int chunkZ = startZ + Math.floorMod(z - originZ, TerrainMap.SIDE);
            for (int row = changedRows[z]; row != 0; row &= row - 1) {
                int x = Integer.numberOfTrailingZeros(row), px = x * 16;
                int chunkX = startX + Math.floorMod(x - originX, TerrainMap.SIDE);
                int[] tile = visible ? terrain.pixels(chunkX, chunkZ) : null;
                int slot = z * TerrainMap.SIDE + x;
                if (tile == atlasTiles[slot] && (tile == null || !depthChanged)) continue;
                atlasTiles[slot] = tile;
                dirtyRows[z] |= 1 << x;
                boolean opaque = tile != null;
                if (tile == null) {
                    pixels.fillRect(px, pz, 16, 16, 0);
                } else {
                    for (int j = 0; j < 16; j++) {
                        for (int i = 0; i < 16; i++) {
                            int c = atlasColor(tile[j * 16 + i], depth);
                            pixels.setPixel(px + i, pz + j, c);
                            opaque &= c >>> 24 == 255;
                        }
                    }
                }
                if (opaque) opaqueRows[z] |= 1 << x;
                else opaqueRows[z] &= ~(1 << x);
            }
        }
        int regions = uploadRegionCount();
        if (fresh || regions > 12) {
            atlas.upload();
        } else if (regions > 0) {
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            for (int z = 0; z < dirtyRows.length; z++) {
                int mask = dirtyRows[z];
                while (mask != 0) {
                    int x = Integer.numberOfTrailingZeros(mask);
                    int run = Integer.numberOfTrailingZeros(~(mask >>> x));
                    mask &= ~(((1 << run) - 1) << x);
                    int px = x * 16, pz = z * 16;
                    try (var region = new NativeImage(run * 16, 16, false)) {
                        pixels.copyRect(region, px, pz, 0, 0, run * 16, 16, false, false);
                        encoder.writeToTexture(atlas.getTexture(), region, 0, 0, px, pz);
                    }
                }
            }
        }
    }

    static int atlasColor(int color, boolean depth) {
        return color == TerrainMap.VOID_COLOR || (depth && color == TerrainMap.CAVE_SHAFT_COLOR) ? 0 : color;
    }

    private int uploadRegionCount() {
        int regions = 0;
        for (int mask : dirtyRows) regions += Integer.bitCount(mask & ~(mask << 1));
        return regions;
    }

    private boolean completeAroundView(double x, double z, float span, float cos, float sin) {
        if (!atlasVisible) return false;
        // Enclose the rotated panel and include edge blocks in the opacity check.
        double reach = span * .5 * (Math.abs(cos) + Math.abs(sin)) + 2;
        int minX = ((int) Math.floor(x - reach)) >> 4, maxX = ((int) Math.floor(x + reach)) >> 4;
        int minZ = ((int) Math.floor(z - reach)) >> 4, maxZ = ((int) Math.floor(z + reach)) >> 4;
        if (minX < terrain.centerX() - TerrainMap.RADIUS || maxX > terrain.centerX() + TerrainMap.RADIUS
                || minZ < terrain.centerZ() - TerrainMap.RADIUS || maxZ > terrain.centerZ() + TerrainMap.RADIUS) return false;
        int columns = ((1 << (maxX - minX + 1)) - 1) << TerrainMap.atlasSlot(minX);
        columns = (columns & ROW_MASK) | (columns >>> TerrainMap.SIDE);
        for (int chunk = minZ; chunk <= maxZ; chunk++) {
            if ((opaqueRows[TerrainMap.atlasSlot(chunk)] & columns) != columns) return false;
        }
        return true;
    }

    private static int nightShade(long gameTime) {
        long day = Math.floorMod(gameTime, 24000L);
        float night = Math.clamp(Math.min(day - 12000, 24000 - day) / 2200f, 0, 1);
        return 255 - Math.round(night * 89);
    }

    @Override public void close() {
        if (atlas != null) atlas.close();
    }

    private record Panel(TextureSetup textureSetup, Matrix3x2f pose, int x, int y, int size,
                         float u, float v, float c, float s, int params, float inverseWidth, float inverseHeight,
                         ScreenRectangle scissorArea, ScreenRectangle bounds) implements GuiElementRenderState {
        @Override public RenderPipeline pipeline() { return PIPELINE; }
        @Override public void buildVertices(VertexConsumer vertices) {
            // Normals encode unrotated panel corners; UVs use the inverse map rotation.
            vertices.addVertexWith2DPose(pose, x, y).setUv(u - c - s, v + s - c).setColor(params).setNormal(0, 0, 0).setUv1(Math.round((x * inverseWidth) * 32767), Math.round((1 - y * inverseHeight) * 32767));
            vertices.addVertexWith2DPose(pose, x, y + size).setUv(u - c + s, v + s + c).setColor(params).setNormal(0, 1, 0).setUv1(Math.round((x * inverseWidth) * 32767), Math.round((1 - (y + size) * inverseHeight) * 32767));
            vertices.addVertexWith2DPose(pose, x + size, y + size).setUv(u + c + s, v - s + c).setColor(params).setNormal(1, 1, 0).setUv1(Math.round(((x + size) * inverseWidth) * 32767), Math.round((1 - (y + size) * inverseHeight) * 32767));
            vertices.addVertexWith2DPose(pose, x + size, y).setUv(u + c - s, v - s - c).setColor(params).setNormal(1, 0, 0).setUv1(Math.round(((x + size) * inverseWidth) * 32767), Math.round((1 - y * inverseHeight) * 32767));
        }
    }
}
