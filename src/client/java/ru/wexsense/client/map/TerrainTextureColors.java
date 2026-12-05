package ru.wexsense.client.map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.MapColor;
import ru.wexsense.client.mixin.SpriteContentsAccessor;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** Client-thread cache of representative sprite colors; world tints are applied per column. */
final class TerrainTextureColors {
    private static final int NO_TINT = -1;
    private static final int SAMPLE_LIMIT = 64;
    private static final Direction[] DIRECTIONS = Direction.values();
    private final Map<BlockState, FaceColor> blocks = new IdentityHashMap<>();
    private final Map<SpriteContents, Integer> sprites = new IdentityHashMap<>();
    private final List<BlockStateModelPart> parts = new ArrayList<>();
    private final RandomSource random = RandomSource.create(42);
    private final FaceColor fallback = new FaceColor(0, NO_TINT);

    void clear() {
        blocks.clear();
        sprites.clear();
    }

    int block(BlockState state, ClientLevel world, BlockPos pos) {
        return block(state, world, pos, false);
    }

    int block(BlockState state, ClientLevel world, BlockPos pos, boolean preserveOpacity) {
        FaceColor face = blocks.get(state);
        if (face == null) {
            face = resolve(state);
            blocks.put(state, face);
        }
        if (face.rgb == 0) {
            MapColor color = state.getMapColor(world, pos);
            if (preserveOpacity) return ARGB.color(48, color == MapColor.NONE ? 0xddeef4 : color.col);
            return color == MapColor.NONE ? 0 : ARGB.opaque(color.col);
        }
        int rgb = preserveOpacity ? face.rgb : ARGB.opaque(face.rgb);
        if (face.tint == NO_TINT) return rgb;
        var source = Minecraft.getInstance().getBlockColors().getTintSource(state, face.tint);
        return source == null ? rgb : tint(rgb, source.colorInWorld(state, world, pos));
    }

    int fluid(FluidState state, ClientLevel world, BlockPos pos) {
        var model = Minecraft.getInstance().getModelManager().getFluidStateModelSet().get(state);
        boolean still = state.getFlow(world, pos).horizontalDistanceSqr() == 0;
        var material = still ? model.stillMaterial() : model.flowingMaterial();
        int rgb = sprite(material.sprite());
        int tint = model.tintSource() == null ? NO_TINT : model.tintSource().colorInWorld(state.createLegacyBlock(), world, pos);
        if (rgb == 0) rgb = state.is(FluidTags.WATER) ? 0xffaabfff : 0xfff2792c;
        return tint(ARGB.opaque(rgb), tint);
    }

    private FaceColor resolve(BlockState state) {
        var model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(state);
        // Pick a stable representative for randomly rotated or weighted variants of the same state.
        random.setSeed(42);
        model.collectParts(random, parts);
        BakedQuad best = null;
        double bestScore = 0, bestHeight = Double.NEGATIVE_INFINITY;
        for (var part : parts) {
            for (int face = -1; face < DIRECTIONS.length; face++) {
                for (var quad : part.getQuads(face < 0 ? null : DIRECTIONS[face])) {
                    // Unculled quads include the tops of partial blocks. Use the largest upward-facing
                    // projection; if there isn't one (e.g. crossed flowers), use the largest other face.
                    var a = quad.position0();
                    var b = quad.position1();
                    var d = quad.position3();
                    double ux = b.x() - a.x(), uy = b.y() - a.y(), uz = b.z() - a.z();
                    double vx = d.x() - a.x(), vy = d.y() - a.y(), vz = d.z() - a.z();
                    double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
                    double score = quad.direction() == Direction.UP && Math.abs(ny) > 1e-6
                            ? 1 + Math.abs(ny) : .5 * Math.min(1, Math.sqrt(nx * nx + ny * ny + nz * nz));
                    double height = a.y() + b.y() + quad.position2().y() + d.y();
                    if ((score > bestScore || score == bestScore && height > bestHeight)
                            && sprite(quad.materialInfo().sprite()) != 0) {
                        best = quad;
                        bestScore = score;
                        bestHeight = height;
                    }
                }
            }
        }
        parts.clear();
        if (best != null) return new FaceColor(sprite(best.materialInfo().sprite()), best.materialInfo().tintIndex());
        int rgb = sprite(model.particleMaterial().sprite());
        return rgb == 0 ? fallback : new FaceColor(rgb, NO_TINT);
    }

    private int sprite(TextureAtlasSprite sprite) {
        if (sprite == null || sprite.contents().name().equals(MissingTextureAtlasSprite.getLocation())) return 0;
        return sprites.computeIfAbsent(sprite.contents(), TerrainTextureColors::sample);
    }

    private static int sample(SpriteContents sprite) {
        var image = ((SpriteContentsAccessor) sprite).wexsense$originalImage();
        int width = sprite.width(), height = sprite.height();
        // Use the first displayed frame, not the full vertical sheet of an animated sprite.
        int frame = sprite.isAnimated() ? sprite.getUniqueFrames().getInt(0) : 0;
        int columns = image.getWidth() / width;
        int x0 = frame % columns * width, y0 = frame / columns * height;
        return averageWithOpacity(width, height, (x, y) -> image.getPixel(x0 + x, y0 + y));
    }

    static int average(int width, int height, Texel texel) {
        int color = averageWithOpacity(width, height, texel);
        return color == 0 ? 0 : ARGB.opaque(color);
    }

    static int averageWithOpacity(int width, int height, Texel texel) {
        long red = 0, green = 0, blue = 0, weight = 0;
        int cols = Math.min(width, SAMPLE_LIMIT), rows = Math.min(height, SAMPLE_LIMIT);
        for (int row = 0; row < rows; row++) {
            int y = (2 * row + 1) * height / (2 * rows);
            for (int col = 0; col < cols; col++) {
                int x = (2 * col + 1) * width / (2 * cols);
                int pixel = texel.get(x, y), alpha = ARGB.alpha(pixel);
                // Fully transparent background texels must not darken crops, leaves, or flowers.
                red += ARGB.red(pixel) * alpha;
                green += ARGB.green(pixel) * alpha;
                blue += ARGB.blue(pixel) * alpha;
                weight += alpha;
            }
        }
        int count = cols * rows;
        return weight == 0 ? 0 : ARGB.color(Math.max(1, (int) ((weight + count / 2) / count)), (int) ((red + weight / 2) / weight),
                (int) ((green + weight / 2) / weight), (int) ((blue + weight / 2) / weight));
    }

    static int tint(int rgb, int tint) { return ARGB.multiply(rgb, ARGB.opaque(tint)); }

    @FunctionalInterface
    interface Texel { int get(int x, int y); }

    private record FaceColor(int rgb, int tint) { }
}
