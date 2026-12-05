package ru.wexsense.client.map;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TransparentBlock;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** One continuous volume centered on the chunk selected on the map. */
public record ChunkPreview(int minY, int height, int loadedChunks, int surfaceChunks, int grid, int[] colors) {
    public static final int GRID = 3, CHUNK_SIDE = 16, SIDE = GRID * CHUNK_SIDE, LAYER = SIDE * SIDE;
    static final int CHUNK_LAYER = CHUNK_SIDE * CHUNK_SIDE;
    static final int MAX_HEIGHT = 4096;

    public ChunkPreview(int minY, int height, int loadedChunks, int surfaceChunks, int[] colors) {
        this(minY, height, loadedChunks, surfaceChunks, GRID, colors);
    }

    public int side() { return grid * CHUNK_SIDE; }
    public int layer() { return side() * side(); }

    record Volume(int minY, int[] colors, boolean surfaceOnly) {
        int height() { return colors.length / CHUNK_LAYER; }

        static Volume surface(TileCache.SavedTile tile) {
            int[] colors = tile.pixels().clone();
            boolean empty = true;
            for (int i = 0; i < colors.length; i++) {
                if (colors[i] == TerrainMap.VOID_COLOR) colors[i] = 0;
                empty &= colors[i] == 0;
            }
            int y = tile.y();
            return new Volume(y == TileCache.UNKNOWN_Y ? y : Math.clamp(y - 1L, -MAX_HEIGHT, MAX_HEIGHT - 1),
                    empty ? new int[0] : colors, true);
        }
    }

    static ChunkPreview join(Volume[] volumes) { return join(volumes, GRID); }

    static ChunkPreview join(Volume[] volumes, int grid) {
        int available = 0, surfaceOnly = 0, bottom = Integer.MAX_VALUE, top = Integer.MIN_VALUE;
        for (Volume volume : volumes) {
            if (volume == null) continue;
            available++;
            if (volume.surfaceOnly) surfaceOnly++;
            if (volume.height() == 0 || volume.minY == TileCache.UNKNOWN_Y) continue;
            bottom = Math.min(bottom, volume.minY);
            top = Math.max(top, volume.minY + volume.height());
        }
        // Very old maps lack even a representative height. Place their surfaces at the nearby level.
        int unknownY = top == Integer.MIN_VALUE ? 64 : top - 1;
        for (Volume volume : volumes) {
            if (volume != null && volume.minY == TileCache.UNKNOWN_Y && volume.height() > 0) {
                bottom = Math.min(bottom, unknownY);
                top = Math.max(top, unknownY + 1);
            }
        }
        if (top <= bottom) return new ChunkPreview(0, 0, available, surfaceOnly, grid, new int[0]);
        int side = grid * CHUNK_SIDE, layer = side * side;
        int[] colors = new int[(top - bottom) * layer];
        for (int i = 0; i < volumes.length; i++) {
            Volume volume = volumes[i];
            if (volume == null) continue;
            int offsetY = (volume.minY == TileCache.UNKNOWN_Y ? unknownY : volume.minY) - bottom;
            int offsetX = i % grid * CHUNK_SIDE, offsetZ = i / grid * CHUNK_SIDE;
            for (int y = 0; y < volume.height(); y++) for (int z = 0; z < CHUNK_SIDE; z++) {
                System.arraycopy(volume.colors, y * CHUNK_LAYER + z * CHUNK_SIDE,
                        colors, (y + offsetY) * layer + (z + offsetZ) * side + offsetX, CHUNK_SIDE);
            }
        }
        return new ChunkPreview(bottom, top - bottom, available, surfaceOnly, grid, colors);
    }

    public static final class Capture {
        private static final long TICK_BUDGET_NS = 3_000_000;
        private final ClientLevel level;
        private final TerrainTextureColors palette;
        private final LevelChunk[] chunks;
        private final CompletableFuture<Volume[]> archived;
        private final Volume[] live;
        private final int grid;
        private int tile;
        private Sampler sampler;

        Capture(ClientLevel level, TerrainTextureColors palette, LevelChunk[] chunks, int grid,
                CompletableFuture<Volume[]> archived) {
            this.level = level;
            this.palette = palette;
            this.chunks = chunks;
            this.grid = grid;
            this.live = new Volume[grid * grid];
            this.archived = archived;
        }

        /** Read live chunks on the client thread while the archive reads missing neighbors. */
        public ChunkPreview advance() {
            long deadline = System.nanoTime() + TICK_BUDGET_NS;
            while (tile < chunks.length) {
                LevelChunk chunk = chunks[tile];
                if (chunk != null) {
                    if (sampler == null) sampler = new Sampler(level, palette, chunk);
                    Volume volume = sampler.advance(deadline);
                    if (volume == null) return null;
                    live[tile] = volume;
                    sampler = null;
                }
                tile++;
                if (System.nanoTime() >= deadline) return null;
            }
            if (!archived.isDone()) return null;
            if (!archived.isCompletedExceptionally()) {
                Volume[] saved = archived.getNow(null);
                for (int i = 0; i < live.length; i++) if (live[i] == null) live[i] = saved[i];
            }
            return join(live, grid);
        }

        public void cancel() { archived.cancel(false); }
    }

    static final class Sampler {
        private final ClientLevel level;
        private final TerrainTextureColors palette;
        private final LevelChunk chunk;
        private final int originY, originX, originZ;
        private final int[] colors;
        private final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        private int sectionIndex, bottom, top = -1;

        Sampler(ClientLevel level, TerrainTextureColors palette, LevelChunk chunk) {
            this.level = level;
            this.palette = palette;
            this.chunk = chunk;
            originY = chunk.getMinSectionY() * CHUNK_SIDE;
            originX = chunk.getPos().getMinBlockX();
            originZ = chunk.getPos().getMinBlockZ();
            bottom = chunk.getSectionsCount() * CHUNK_SIDE;
            colors = new int[bottom * CHUNK_LAYER];
        }

        Volume advance(long deadline) {
            while (sectionIndex < chunk.getSectionsCount()) {
                var section = chunk.getSection(sectionIndex);
                if (!section.hasOnlyAir()) sampleSection(section);
                sectionIndex++;
                if (System.nanoTime() >= deadline) return null;
            }
            if (top < bottom) return new Volume(originY, new int[0], false);
            return new Volume(originY + bottom, Arrays.copyOfRange(colors, bottom * CHUNK_LAYER, (top + 1) * CHUNK_LAYER), false);
        }

        private void sampleSection(LevelChunkSection section) {
            for (int localY = 0; localY < CHUNK_SIDE; localY++) {
                int y = sectionIndex * CHUNK_SIDE + localY;
                for (int z = 0; z < CHUNK_SIDE; z++) for (int x = 0; x < CHUNK_SIDE; x++) {
                    var state = section.getBlockState(x, localY, z);
                    if (state.isAir()) continue;
                    position.set(originX + x, originY + y, originZ + z);
                    var fluid = state.getFluidState();
                    boolean glass = state.getBlock() instanceof TransparentBlock || state.is(Blocks.GLASS_PANE)
                            || state.getBlock() instanceof StainedGlassPaneBlock;
                    int color = state.getRenderShape() == RenderShape.MODEL || fluid.isEmpty()
                            ? palette.block(state, level, position, glass) : palette.fluid(fluid, level, position);
                    if (color == 0) continue;
                    colors[y * CHUNK_LAYER + z * CHUNK_SIDE + x] = color;
                    bottom = Math.min(bottom, y);
                    top = Math.max(top, y);
                }
            }
        }
    }
}
