package ru.wexsense.client.map;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import ru.wexsense.client.compat.MinecraftClientAccess;
import ru.wexsense.client.config.ConfigStore.Settings;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static ru.wexsense.client.map.TerrainRelief.CANOPY;
import static ru.wexsense.client.map.TerrainRelief.CAVE_ABOVE;
import static ru.wexsense.client.map.TerrainRelief.CAVE_BELOW;
import static ru.wexsense.client.map.TerrainRelief.CAVE_ROCK;
import static ru.wexsense.client.map.TerrainRelief.CAVE_SHAFT;
import static ru.wexsense.client.map.TerrainRelief.CaveColumn.FLOOR;
import static ru.wexsense.client.map.TerrainRelief.CaveColumn.OPEN;
import static ru.wexsense.client.map.TerrainRelief.CaveColumn.WET_LAVA;
import static ru.wexsense.client.map.TerrainRelief.CaveColumn.WET_WATER;
import static ru.wexsense.client.map.TerrainRelief.HEIGHT_UNIT;
import static ru.wexsense.client.map.TerrainRelief.LAND;
import static ru.wexsense.client.map.TerrainRelief.LAVA;
import static ru.wexsense.client.map.TerrainRelief.NO_SAMPLE;
import static ru.wexsense.client.map.TerrainRelief.SAMPLE_SIDE;
import static ru.wexsense.client.map.TerrainRelief.SUN_REACH;
import static ru.wexsense.client.map.TerrainRelief.TILE_SIDE;
import static ru.wexsense.client.map.TerrainRelief.WATER;

public final class TerrainMap implements AutoCloseable {
    public static final int TILE_PIXELS = TILE_SIDE * TILE_SIDE;
    public static final int FLOOR_STEP = 4;
    public static final int VOID_COLOR = 0xff110c18, VOID_DISPLAY_COLOR = 0xff0a0a0a;
    public static final int CAVE_SHAFT_COLOR = 0xff0d0d0d;
    // Cover the widest map even when its diagonal crosses chunk boundaries.
    public static final int RADIUS = 8;
    public static final int SIDE = 2 * RADIUS + 1;
    private static final int SAMPLE_COUNT = SAMPLE_SIDE * SAMPLE_SIDE;
    private static final int MAX_QUEUE = 8;
    private static final int COLUMN_BUDGET = 768;
    private static final int CHECK_BUDGET = 9000;
    private static final long SCAN_BUDGET_NS = 1_500_000;
    private static final int RECENT_SLICES = 8;
    private static final int CAVE_SKY_LIGHT = 3;
    private static final int CAVE_EXIT_SKY_LIGHT = 5;
    private static final int CAVE_Y_TOLERANCE = 1;
    private static final int CAVE_PROBE_RADIUS = 4;
    private static final int FLOOR_PREVIEW_RADIUS = 2;
    private static final int MAX_WATER_DEPTH = 8;

    private final Long2ObjectOpenHashMap<Tile> tiles = new Long2ObjectOpenHashMap<>();
    private final LinkedHashSet<Tile> survey = new LinkedHashSet<>();
    private final LinkedHashSet<Tile> volumeQueue = new LinkedHashSet<>();
    private final AtlasChanges atlasChanges = new AtlasChanges();
    private final CavePrefetch cavePrefetch = new CavePrefetch();
    // Speculative tiles never evict the normal slice cache and cannot be drawn as fallback layers.
    private static final int PREFETCH_SIDE = 2 * CavePrefetch.RADIUS + 1;
    private final Result[] prefetched = new Result[PREFETCH_SIDE * PREFETCH_SIDE];
    private final TileCache cache;
    private final WorldArchive archive;
    private final TerrainTextureColors textureColors = new TerrainTextureColors();
    private final CaveSectionCache caveSections = new CaveSectionCache();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "WexSense terrain cache");
        thread.setDaemon(true);
        return thread;
    });
    private final ConcurrentLinkedQueue<Result> results = new ConcurrentLinkedQueue<>();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final TerrainRelief.CaveColumn caveProbe = new TerrainRelief.CaveColumn();
    private ClientLevel level;
    private Path cacheDirectory;
    private WorldArchive.Source mapSource;
    private Snapshot snapshot, prefetchSnapshot, surveySnapshot;
    private Tile prefetchPending;
    private int centerX, centerZ, focusY, queued, scanRadius;
    private int minY, maxY, prefetchY = CavePrefetch.NONE, mixedShade = 255;
    private boolean cave, surfaceInSolidRock, needsScan, needsPrefetch;
    private boolean floorMode, playerBelowRoof, browsing, positioned, warmFloors;
    private Integer browsingY;
    private Integer selectedFloor;
    private CompletableFuture<Boolean> clearing;
    private ChunkPreview.Sampler volumeSampler;
    private Tile volumeTile;
    private CompletableFuture<Void> volumeWrite;
    private boolean recordVolumes;
    private boolean volumeWarning;

    public TerrainMap(Path root) {
        cache = new TileCache(root);
        archive = new WorldArchive(root, cache);
    }

    public int centerX() { return centerX; }
    public int centerZ() { return centerZ; }
    public long revision() { return atlasChanges.revision(); }
    /** OR changed ring slots into the supplied row masks; false means a full refresh is needed. */
    public boolean collectAtlasChanges(long since, int[] rows) { return atlasChanges.collect(since, rows); }
    public boolean isDepthView() { return cave; }
    public WorldArchive archive() { return archive; }
    public WorldArchive.Source mapSource() { return mapSource; }
    public Integer playerLayer(int x, int y, int z) { return isCave(x, y, z) ? Math.clamp(y, minY, maxY) : null; }

    public ChunkPreview.Capture previewChunks(WorldArchive.Source source, int centerX, int centerZ, int side) {
        if (source == null) return null;
        var chunks = new LevelChunk[side * side];
        long liveMask = 0;
        if (level != null && source.path().equals(cacheDirectory)) {
            for (int i = 0; i < chunks.length; i++) {
                chunks[i] = loadedChunk(centerX + i % side - side / 2, centerZ + i / side - side / 2);
                if (chunks[i] != null) liveMask |= 1L << i;
            }
        }
        return new ChunkPreview.Capture(level, textureColors, chunks, side,
                archive.preview(source, centerX, centerZ, side, liveMask));
    }
    public boolean showsFloors() { return floorMode; }
    public int floorY() { return focusY; }
    public boolean isFloorSelected() { return selectedFloor != null; }

    public boolean preparingMapFloor(Integer y) {
        return browsing && y != null && y.equals(browsingY)
                && (needsScan || queued > 0 || !survey.isEmpty() || surveySnapshot != null && surveySnapshot.focusY == y);
    }

    public void stepFloor(int direction, int playerY) {
        int current = selectedFloor == null ? playerY : selectedFloor;
        selectedFloor = Math.clamp(current + direction * FLOOR_STEP, minY, maxY);
    }

    /** Surface pixels inside the cave view have their own shade; leave the cave pixels untouched. */
    public void setMixedSurfaceShade(int shade) {
        if (mixedShade == shade) return;
        mixedShade = shade;
        if (cave && surfaceInSolidRock) atlasChanges.full();
    }

    public boolean isClearingCache() { return clearing != null && !clearing.isDone(); }

    /** Called by the client thread after confirmation. Disk writes and removal share one worker. */
    public CompletableFuture<Boolean> clearCache() {
        if (isClearingCache()) return clearing;
        forgetTiles();
        archive.clearLive();
        clearing = CompletableFuture.supplyAsync(() -> {
            try {
                cache.clear();
                return true;
            } catch (IOException | SecurityException e) {
                LogUtils.getLogger().warn("WexSense could not clear the terrain cache", e);
                return false;
            }
        }, worker);
        return clearing;
    }

    public void reset(ClientLevel world, String scope, String dimension) {
        reset(world, scope, dimension, world == null ? null : WorldArchive.label(scope));
    }

    public void reset(ClientLevel world, String scope, String dimension, String label) {
        level = world;
        mapSource = world == null ? null : archive.source(scope, dimension, label);
        cacheDirectory = mapSource == null ? null : mapSource.path();
        archive.activate(cacheDirectory);
        minY = world == null ? 0 : world.getMinY();
        maxY = world == null ? 0 : world.getMaxY();
        cave = needsScan = false;
        floorMode = playerBelowRoof = browsing = warmFloors = false;
        browsingY = null;
        selectedFloor = null;
        surfaceInSolidRock = world != null && world.dimensionType().hasSkyLight() && !world.dimensionType().hasCeiling();
        forgetTiles();
        tiles.clear();
        survey.clear();
        positioned = false;
    }

    public void reloadTextures() {
        textureColors.clear();
        forgetTiles();
    }

    private void forgetTiles() {
        snapshot = surveySnapshot = null;
        volumeSampler = null;
        volumeTile = null;
        volumeQueue.clear();
        caveSections.clear();
        cavePrefetch.reset();
        clearPrefetch();
        for (Tile tile : tiles.values()) {
            tile.generation++;
            tile.pending = false;
            tile.volumeDirty = true;
            tile.dropLayers();
            survey.add(tile);
        }
        needsScan = true;
        atlasChanges.full();
    }

    public void dirty(ClientLevel source, int x, int z, boolean unload) {
        if (source != level) return;
        caveSections.clearChunk(x, z, minY, maxY);
        if (unload) {
            // Retain the neighbors' relief until their halo is available again.
            invalidate(x, z, true, Integer.MIN_VALUE);
        } else {
            invalidateVolume(remember(x, z));
            dirtyNeighbors(x, z, -1, 1, -1, 1, Integer.MIN_VALUE);
        }
    }

    public void dirtyBlock(ClientLevel source, BlockPos pos) {
        if (source != level) return;
        int x = pos.getX(), z = pos.getZ();
        Tile tile = tile(x >> 4, z >> 4);
        if (tile != null) invalidateVolume(tile);
        caveSections.invalidate(x, pos.getY(), z);
        // Only a block in a tile's halo can affect that tile. Chunk loads/unloads still affect the whole halo.
        dirtyNeighbors(x >> 4, z >> 4, (x & 15) == 0 ? -1 : 0, (x & 15) >= 16 - SUN_REACH ? 1 : 0,
                (z & 15) == 0 ? -1 : 0, (z & 15) >= 16 - SUN_REACH ? 1 : 0, pos.getY());
    }

    private void dirtyNeighbors(int x, int z, int minX, int maxX, int minZ, int maxZ, int blockY) {
        for (int dz = minZ; dz <= maxZ; dz++) {
            for (int dx = minX; dx <= maxX; dx++) {
                invalidate(x + dx, z + dz, false, blockY);
            }
        }
    }

    private void invalidate(int x, int z, boolean unload, int blockY) {
        Tile tile = tile(x, z);
        if (tile == null) return;
        if (inAtlas(x, z)) needsScan = true;
        if (browsing && cave && nearPrefetch(x, z)) warmFloors = true;
        tile.surface.dirty = true;
        int first = blockY == Integer.MIN_VALUE ? minY : Math.max(minY, blockY - CAVE_ABOVE);
        int last = blockY == Integer.MIN_VALUE ? maxY : Math.min(maxY, blockY + CAVE_BELOW);
        if (tile.savedFloors != null && first <= last) tile.savedFloors.clear(first - minY, last - minY + 1);
        survey.add(tile);
        if (tile.slices != null) {
            for (Layer layer : tile.slices.values()) {
                if (layer.y >= first && layer.y <= last) layer.dirty = true;
            }
        }
        boolean scanning = snapshot != null && snapshot.tile == tile;
        boolean surveying = surveySnapshot != null && surveySnapshot.tile == tile;
        boolean prefetching = prefetchSnapshot != null && prefetchSnapshot.tile == tile;
        if (prefetchY != CavePrefetch.NONE && nearPrefetch(x, z)) {
            int slot = prefetchSlot(x, z);
            Result ahead = prefetched[slot];
            if (ahead != null && ahead.tile == tile) prefetched[slot] = null;
            needsPrefetch = true;
        }
        if (tile.pending || scanning || surveying || prefetching || prefetchPending == tile) {
            tile.generation++;
            tile.pending = false;
            if (scanning) snapshot = null;
            if (surveying) surveySnapshot = null;
            if (prefetching) prefetchSnapshot = null;
        }
        if (unload) {
            survey.remove(tile);
            volumeQueue.remove(tile);
            if (volumeTile == tile) {
                volumeTile = null;
                volumeSampler = null;
            }
            tiles.remove(chunkKey(x, z));
            archive.release(x, z);
            if (inAtlas(x, z)) atlasChanges.tile(x, z);
        }
    }

    public void tick(int blockX, int blockY, int blockZ, Settings settings, double zoomedReach) {
        tick(blockX, blockY, blockZ, settings, zoomedReach, false, null);
    }

    public void tick(int blockX, int blockY, int blockZ, Settings settings, double zoomedReach,
                     boolean showWorldMap, Integer worldMapY) {
        atlasChanges.enable(settings.incrementalAtlas);
        boolean viewChanged = browsing != showWorldMap || !Objects.equals(browsingY, worldMapY);
        browsing = showWorldMap;
        browsingY = worldMapY;
        boolean active = level != null && (browsing || settings.enabled && settings.terrain) && !isClearingCache();
        boolean saveVolumes = active && settings.diskCache && settings.diskCache3d;
        if (saveVolumes != recordVolumes) {
            recordVolumes = saveVolumes;
            if (saveVolumes) {
                for (Tile tile : tiles.values()) if (tile.surfacePersisted && tile.volumeDirty) volumeQueue.add(tile);
            } else {
                volumeQueue.clear();
                volumeTile = null;
                volumeSampler = null;
            }
        }
        if (!active || !settings.caveFloors) selectedFloor = null;
        if (active) {
            int x = blockX >> 4, z = blockZ >> 4;
            // Half the rotated diagonal (or the panned view), plus room for filtering and smoothing.
            double reach = Math.max(settings.mapSpan * Math.sqrt(.5), zoomedReach);
            int radius = browsing ? RADIUS : Math.min(RADIUS, (int) Math.ceil((reach + 2) / TILE_SIDE));
            if (radius != scanRadius) {
                scanRadius = radius;
                needsScan = true;
            }
            if (x != centerX || z != centerZ || !positioned) {
                int previousX = centerX, previousZ = centerZ;
                centerX = x;
                centerZ = z;
                for (int dz = -RADIUS; dz <= RADIUS; dz++) {
                    for (int dx = -RADIUS; dx <= RADIUS; dx++) {
                        int tileX = x + dx, tileZ = z + dz;
                        if (settings.incrementalAtlas && (!positioned || Math.abs(tileX - previousX) > RADIUS
                                || Math.abs(tileZ - previousZ) > RADIUS)) atlasChanges.tile(tileX, tileZ);
                    }
                }
                if (!settings.incrementalAtlas) atlasChanges.full();
                positioned = true;
                if (showWorldMap && worldMapY != null) warmFloors = true;
                needsScan = true;
                if (prefetchY != CavePrefetch.NONE) trimPrefetch();
            }
            // A partially sampled tile may have left the scan area or been reassigned on a chunk crossing.
            if (snapshot != null && (snapshot.generation != snapshot.tile.generation
                    || Math.abs(snapshot.tile.x - centerX) > scanRadius
                    || Math.abs(snapshot.tile.z - centerZ) > scanRadius)) snapshot = null;
            if (!browsing) playerBelowRoof = isCave(blockX, blockY, blockZ);
            boolean belowRoof = browsing ? browsingY != null : playerBelowRoof;
            if (!belowRoof && !browsing) selectedFloor = null;
            boolean showFloors = belowRoof && settings.caveFloors && !browsing;
            int y = browsingY != null ? Math.clamp(browsingY, minY, maxY)
                    : selectedFloor == null || browsing ? Math.clamp(blockY, minY, maxY) : selectedFloor;
            int tolerance = selectedFloor == null && !browsing ? CAVE_Y_TOLERANCE : 0;
            if (viewChanged || belowRoof != cave || showFloors != floorMode || (cave && Math.abs(y - focusY) > tolerance)) {
                int keepDistance = settings.cavePrefetch || showFloors || browsing ? tolerance : CAVE_ABOVE;
                if (belowRoof != cave || showFloors != floorMode
                        || (snapshot != null && cave && Math.abs(snapshot.focusY - y) > keepDistance)) snapshot = null;
                if (surveySnapshot != null && surveySnapshot.depth) {
                    survey.add(surveySnapshot.tile);
                    surveySnapshot = null;
                }
                cave = belowRoof;
                floorMode = showFloors;
                focusY = y;
                if (cave && !browsing && !floorMode && settings.cavePrefetch) promotePrefetched();
                needsScan = true;
                if (browsing && cave) survey.addAll(tiles.values());
                warmFloors = browsing && cave;
                atlasChanges.full();
            }
            if (cave && !browsing && !floorMode && settings.cavePrefetch) {
                int target = cavePrefetch.target(y, focusY, CAVE_Y_TOLERANCE, minY, maxY);
                if (target != prefetchY) {
                    clearPrefetch();
                    prefetchY = target;
                    needsPrefetch = target != CavePrefetch.NONE;
                }
            }
        }
        if (!active && floorMode) {
            floorMode = false;
            snapshot = null;
            needsScan = true;
            atlasChanges.full();
        }
        boolean canPrefetch = active && cave && !browsing && !floorMode && settings.cavePrefetch;
        if (!canPrefetch) {
            cavePrefetch.reset();
            if (prefetchY != CavePrefetch.NONE) clearPrefetch();
        }
        for (Result result; (result = results.poll()) != null; ) {
            queued--;
            Tile tile = result.tile;
            if (result.speculative) {
                prefetchPending = null;
                if (tile.generation == result.generation) survey.add(tile);
                if (!canPrefetch || !validPrefetch(result)) continue;
                if (result.y == focusY) applyPrefetch(result);
                else if (result.y == prefetchY) prefetched[prefetchSlot(tile.x, tile.z)] = result;
                continue;
            }
            if (tile.generation != result.generation) continue;
            tile.pending = false;
            needsScan |= inAtlas(tile.x, tile.z);
            survey.add(tile);
            if (result.pixels != null) apply(result);
        }
        if (recordVolumes && queued < MAX_QUEUE) recordVolume();
        if (!active || (!needsScan && !needsPrefetch && !warmFloors && survey.isEmpty() && surveySnapshot == null)
                || queued >= MAX_QUEUE) return;
        int columns = COLUMN_BUDGET, checks = CHECK_BUDGET, iterations = 0;
        long deadline = System.nanoTime() + SCAN_BUDGET_NS;
        boolean skipEmptySections = !level.isDebug();
        while (queued < MAX_QUEUE && columns > 0 && checks > 0) {
            if ((iterations++ & 63) == 63 && System.nanoTime() >= deadline) break;
            if (snapshot == null && needsScan) {
                snapshot = nextSnapshot();
                if (snapshot == null) needsScan = false;
            }
            if (snapshot == null && needsPrefetch && (prefetchPending != null || queued != 0)) break;
            if (snapshot == null && needsPrefetch && prefetchPending == null && queued == 0 && prefetchSnapshot == null) {
                prefetchSnapshot = nextPrefetch();
                if (prefetchSnapshot == null) needsPrefetch = false;
            }
            boolean speculative = snapshot == null && prefetchSnapshot != null && queued == 0;
            Snapshot scan = speculative ? prefetchSnapshot : snapshot;
            if (scan == null) {
                if (surveySnapshot == null) surveySnapshot = nextSurvey(deadline);
                if (surveySnapshot == null && warmFloors && queued == 0 && System.nanoTime() < deadline) {
                    surveySnapshot = nextWarmFloor();
                    if (surveySnapshot == null) warmFloors = false;
                }
                scan = surveySnapshot;
                if (scan == null) break;
            }
            if (scan.y == Integer.MIN_VALUE) {
                scan.positionColumn();
                if (scan.columnChunk == null) {
                    scan.y = minY - 1;
                } else if (scan.depth) {
                    scan.caveColumn.reset();
                    scan.y = scan.lowY;
                } else {
                    // Start at the actual top block, including foliage and thin snow.
                    scan.y = scan.topY = scan.columnChunk.getHeight(Heightmap.Types.WORLD_SURFACE, scan.blockX & 15, scan.blockZ & 15);
                }
            }
            if (scan.y < minY) {
                if (scan.plantColor == 0) storeColumn(scan, NO_SAMPLE);
                else storeColumn(scan, scan.plantY * HEIGHT_UNIT, scan.plantColor, LAND, 0);
                columns--;
            } else if (scan.depth) {
                if (sampleCaveBlock(scan, skipEmptySections)) columns--;
                checks--;
            } else {
                // One emptiness check skips up to 16 air blocks; water depth needs individual fluid checks.
                if (scan.waterDepth == 0 && scan.plantColor == 0 && skipEmptySections
                        && scan.y < scan.topY && (scan.y & 15) == 15
                        && scan.columnChunk.getSection(scan.columnChunk.getSectionIndex(scan.y)).hasOnlyAir()) {
                    scan.y = (scan.y & ~15) - 1;
                } else if (sampleSurfaceBlock(scan)) {
                    columns--;
                }
                checks--;
            }
            if (scan.column == SAMPLE_COUNT) {
                submit(scan, settings.diskCache, speculative);
                if (speculative) {
                    prefetchSnapshot = null;
                    break;
                }
                if (scan == surveySnapshot) surveySnapshot = null;
                else snapshot = null;
            }
        }
    }

    private void apply(Result result) {
        Tile tile = result.tile;
        boolean visible = inAtlas(tile.x, tile.z);
        int[] before = visible ? visiblePixels(tile) : null;
        Layer layer = result.depth ? tile.slice(result.y) : tile.surface;
        boolean changed = !Arrays.equals(layer.pixels, result.pixels)
                || !Objects.equals(layer.solidRock, result.solidRock) || !Objects.equals(layer.openFloor, result.openFloor);
        if (changed) {
            layer.pixels = result.pixels;
            layer.solidRock = result.solidRock;
            layer.openFloor = result.openFloor;
            if (!result.depth || tile.mixedSlice == layer) tile.mixed = null;
            tile.floorPixels = null;
            if (result.speculative) layer.archived = false;
        }
        layer.y = result.y;
        layer.dirty = false;
        if (!result.depth && result.persisted) {
            tile.surfacePersisted = true;
            if (recordVolumes && tile.volumeDirty && volumeTile != tile) volumeQueue.add(tile);
        }
        if (result.depth && result.persisted) {
            if (tile.savedFloors == null) tile.savedFloors = new BitSet();
            tile.savedFloors.set(result.y - minY);
        }
        if (cacheDirectory != null && (changed || !layer.archived
                || layer.sampleY != result.sampleY || !Objects.equals(layer.biome, result.biome))) {
            archive.publish(cacheDirectory, tile.x, tile.z, result.depth,
                    new TileCache.SavedTile(layer.pixels, result.sampleY, result.biome), result.persisted);
            layer.archived = true;
            layer.sampleY = result.sampleY;
            layer.biome = result.biome;
        }
        if (visible && visiblePixels(tile) != before) atlasChanges.tile(tile.x, tile.z);
    }

    private void invalidateVolume(Tile tile) {
        tile.volumeDirty = true;
        if (volumeTile == tile) {
            volumeTile = null;
            volumeSampler = null;
        }
        if (recordVolumes && tile.surfacePersisted) volumeQueue.add(tile);
    }

    private void recordVolume() {
        if (volumeWrite != null && !volumeWrite.isDone()) return;
        if (volumeSampler == null) {
            if (volumeQueue.isEmpty()) return;
            Tile tile = volumeQueue.removeFirst();
            LevelChunk chunk = loadedChunk(tile.x, tile.z);
            if (chunk == null) return;
            volumeTile = tile;
            volumeSampler = new ChunkPreview.Sampler(level, textureColors, chunk);
        }
        var volume = volumeSampler.advance(System.nanoTime() + 900_000);
        if (volume == null) return;
        Tile tile = volumeTile;
        Path directory = cacheDirectory;
        volumeSampler = null;
        volumeTile = null;
        tile.volumeDirty = false;
        volumeWrite = CompletableFuture.runAsync(() -> {
            try {
                ChunkPreviewCache.write(directory, tile.x, tile.z, volume);
            } catch (IOException | SecurityException error) {
                if (!volumeWarning) {
                    LogUtils.getLogger().warn("WexSense could not save a 3D chunk preview", error);
                    volumeWarning = true;
                }
            }
        }, worker);
    }

    private boolean nearPrefetch(int x, int z) {
        return Math.abs(x - centerX) <= CavePrefetch.RADIUS && Math.abs(z - centerZ) <= CavePrefetch.RADIUS;
    }

    private static int prefetchSlot(int x, int z) {
        return Math.floorMod(z, PREFETCH_SIDE) * PREFETCH_SIDE + Math.floorMod(x, PREFETCH_SIDE);
    }

    private boolean validPrefetch(Result result) {
        Tile tile = result.tile;
        return result.pixels != null && tile.generation == result.generation && nearPrefetch(tile.x, tile.z);
    }

    private void applyPrefetch(Result result) {
        Tile tile = result.tile;
        if (!hasCurrentSlice(tile, result.y)) apply(result);
    }

    private void promotePrefetched() {
        if (focusY != prefetchY) return;
        for (Result result : prefetched) {
            if (result != null && validPrefetch(result)) applyPrefetch(result);
        }
        if (prefetchSnapshot != null && snapshot == null) snapshot = prefetchSnapshot;
    }

    private void clearPrefetch() {
        Arrays.fill(prefetched, null);
        prefetchSnapshot = null;
        prefetchY = CavePrefetch.NONE;
        needsPrefetch = false;
    }

    private void trimPrefetch() {
        for (int i = 0; i < prefetched.length; i++) {
            Result result = prefetched[i];
            if (result != null && !validPrefetch(result)) prefetched[i] = null;
        }
        if (prefetchSnapshot != null && (prefetchSnapshot.generation != prefetchSnapshot.tile.generation
                || !nearPrefetch(prefetchSnapshot.tile.x, prefetchSnapshot.tile.z))) prefetchSnapshot = null;
        needsPrefetch = true;
    }

    private static boolean hasCurrentSlice(Tile tile, int y) {
        return isCurrentSlice(closestSlice(tile, y), y);
    }

    private static boolean isCurrentSlice(Layer layer, int y) {
        return layer != null && layer.pixels != null && !layer.dirty && Math.abs(layer.y - y) <= CAVE_Y_TOLERANCE;
    }

    private Snapshot nextPrefetch() {
        Snapshot center = prefetchAt(centerX, centerZ);
        if (center != null) return center;
        for (int dz = -CavePrefetch.RADIUS; dz <= CavePrefetch.RADIUS; dz++) {
            for (int dx = -CavePrefetch.RADIUS; dx <= CavePrefetch.RADIUS; dx++) {
                if (dx == 0 && dz == 0) continue;
                Snapshot scan = prefetchAt(centerX + dx, centerZ + dz);
                if (scan != null) return scan;
            }
        }
        return null;
    }

    private Snapshot prefetchAt(int x, int z) {
        Tile tile = tile(x, z);
        if (prefetched[prefetchSlot(x, z)] != null || tile != null && hasCurrentSlice(tile, prefetchY)) return null;
        LevelChunk chunk = loadedChunk(x, z);
        return chunk == null ? null : newSnapshot(remember(x, z), chunk, true, prefetchY);
    }

    private boolean isCave(int x, int y, int z) {
        // Ceiling dimensions (e.g. the Nether) need the player-height slice to skip the roof.
        if (level == null) return false;
        var dimension = level.dimensionType();
        if (dimension.hasCeiling()) return true;
        if (!dimension.hasSkyLight()) return false;
        int chunkX = x >> 4, chunkZ = z >> 4;
        LevelChunk chunk = loadedChunk(chunkX, chunkZ);
        if (chunk == null || !level.getLightEngine().lightOnInColumn(SectionPos.getZeroNode(chunkX, chunkZ))) return false;
        // Require an actual roof overhead as well as low sky light. A tall nearby cliff alone is not a cave.
        int lightLimit = playerBelowRoof ? CAVE_EXIT_SKY_LIGHT : CAVE_SKY_LIGHT;
        return y + 1 < chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15)
                && level.getBrightness(LightLayer.SKY, cursor.set(x, y + 1, z)) <= lightLimit
                && hasNearbyPassage(x, y, z, chunk);
    }

    private boolean hasNearbyPassage(int x, int y, int z, LevelChunk centerChunk) {
        int low = Math.max(minY, y - CAVE_BELOW), high = Math.min(maxY, y + CAVE_ABOVE);
        int previousRow = 0;
        // Stay independent of zoom and the async tile cache. One-column-wide tunnels count,
        // but a lone pocket does not. A shaft can be meaningful without neighboring openings.
        for (int dz = -CAVE_PROBE_RADIUS; dz <= CAVE_PROBE_RADIUS; dz++) {
            int probeZ = z + dz, chunkZ = probeZ >> 4;
            int row = 0, lastChunkX = Integer.MIN_VALUE;
            LevelChunk chunk = null;
            for (int dx = -CAVE_PROBE_RADIUS; dx <= CAVE_PROBE_RADIUS; dx++) {
                int probeX = x + dx, chunkX = probeX >> 4;
                if (chunkX != lastChunkX) {
                    lastChunkX = chunkX;
                    chunk = chunkX == x >> 4 && chunkZ == z >> 4 ? centerChunk : loadedChunk(chunkX, chunkZ);
                }
                // Don't mistake open sky on the other side of the roof, or an unloaded chunk, for a cave.
                if (chunk == null || y + 1 >= chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                        probeX & 15, probeZ & 15)) continue;
                caveProbe.reset();
                for (int probeY = low; probeY <= high; probeY++) {
                    BlockState state = chunk.getBlockState(cursor.set(probeX, probeY, probeZ));
                    caveProbe.accept(probeY, y, caveBlockKind(state));
                }
                int result = caveProbe.result();
                if (result == CAVE_ROCK) continue;
                if (result == CAVE_SHAFT) return true;
                int bit = 1 << (dx + CAVE_PROBE_RADIUS);
                if (((previousRow | row << 1) & bit) != 0) return true;
                row |= bit;
            }
            previousRow = row;
        }
        return false;
    }

    private Snapshot nextSnapshot() {
        Snapshot snapshot = nextSnapshot(true);
        if (snapshot == null) snapshot = nextSnapshot(false);
        return snapshot == null && floorMode ? nextFloorPreview() : snapshot;
    }

    private Snapshot nextFloorPreview() {
        for (int ring = 0; ring <= Math.min(scanRadius, FLOOR_PREVIEW_RADIUS); ring++) {
            for (int dz = -ring; dz <= ring; dz++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int x = centerX + dx, z = centerZ + dz;
                    Tile tile = tile(x, z);
                    if (tile == null || unavailable(tile)) continue;
                    Layer current = storedFloor(tile, focusY);
                    if (current == null || current.solidRock == null) continue;
                    int above = focusY + FLOOR_STEP, below = focusY - FLOOR_STEP;
                    int y;
                    if (above <= maxY && !hasFloor(tile, above)) y = above;
                    else if (below >= minY && !hasFloor(tile, below)) y = below;
                    else continue;
                    LevelChunk chunk = loadedChunk(x, z);
                    if (chunk != null) return newSnapshot(tile, chunk, true, y);
                }
            }
        }
        return null;
    }

    private Snapshot nextSnapshot(boolean missingOnly) {
        for (int ring = 0; ring <= scanRadius; ring++) {
            for (int dz = -ring; dz <= ring; dz++) {
                for (int dx = -ring; dx <= ring; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int x = centerX + dx, z = centerZ + dz;
                    Tile tile = tile(x, z);
                    if (tile != null && unavailable(tile)) continue;
                    Layer layer = tile == null ? null : visibleLayer(tile);
                    boolean current = layer != null && !layer.dirty
                            && (!cave || Math.abs(layer.y - focusY) <= (floorMode || browsing ? 0 : CAVE_Y_TOLERANCE));
                    boolean depth = cave;
                    if (cave && !browsing && !floorMode && surfaceInSolidRock && current && layer.solidRock != null) {
                        layer = tile.surface.pixels == null ? null : tile.surface;
                        current = layer != null && !layer.dirty;
                        depth = false;
                    }
                    if (current || browsing && depth && tile != null && knownFloor(tile, focusY)
                            || missingOnly && layer != null) continue;
                    LevelChunk chunk = loadedChunk(x, z);
                    if (chunk != null) return newSnapshot(tile == null ? remember(x, z) : tile, chunk, depth, focusY);
                }
            }
        }
        return null;
    }

    private boolean unavailable(Tile tile) {
        return tile.pending || surveySnapshot != null && surveySnapshot.tile == tile;
    }

    /** Record all loaded chunks, giving the visible map and its prefetch work first use of the tick budget. */
    private Snapshot nextSurvey(long deadline) {
        int checked = 0;
        while (!survey.isEmpty()) {
            if ((checked++ & 31) == 0 && System.nanoTime() >= deadline) return null;
            Tile tile = survey.removeFirst();
            if (tile.pending || prefetchPending == tile) continue;
            boolean surfaceReady = tile.surface.pixels != null && !tile.surface.dirty;
            if (surfaceReady && (!cave || !browsing || knownFloor(tile, focusY))) continue;
            LevelChunk chunk = loadedChunk(tile.x, tile.z);
            if (chunk != null) return newSnapshot(tile, chunk, surfaceReady, focusY);
            tiles.remove(chunkKey(tile.x, tile.z));
            archive.release(tile.x, tile.z);
        }
        return null;
    }

    private Snapshot nextWarmFloor() {
        if (!browsing || !cave) return null;
        for (int offset = -FLOOR_STEP; offset <= FLOOR_STEP; offset += 2 * FLOOR_STEP) {
            int y = focusY + offset;
            if (y < minY || y > maxY) continue;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) {
                int x = centerX + dx, z = centerZ + dz;
                Tile tile = tile(x, z);
                if (tile == null || tile.pending || knownFloor(tile, y)) continue;
                LevelChunk chunk = loadedChunk(x, z);
                if (chunk != null) return newSnapshot(tile, chunk, true, y);
            }
        }
        return null;
    }

    private boolean knownFloor(Tile tile, int y) {
        return hasFloor(tile, y) || tile.savedFloors != null && tile.savedFloors.get(y - minY);
    }

    private Snapshot newSnapshot(Tile tile, LevelChunk chunk, boolean depth, int y) {
        int x = tile.x, z = tile.z;
        return new Snapshot(tile, depth, y, minY, maxY, new LevelChunk[] {
                loadedChunk(x - 1, z - 1), loadedChunk(x, z - 1), loadedChunk(x + 1, z - 1),
                loadedChunk(x - 1, z), chunk, loadedChunk(x + 1, z),
                loadedChunk(x - 1, z + 1), loadedChunk(x, z + 1), loadedChunk(x + 1, z + 1)
        });
    }

    private LevelChunk loadedChunk(int x, int z) {
        return level.getChunkSource().getChunk(x, z, ChunkStatus.FULL, false);
    }

    private static int caveBlockKind(BlockState state) {
        if (state.isAir()) return OPEN;
        if (MinecraftClientAccess.blocksMotion(state) || state.is(Blocks.SNOW) || state.getBlock() instanceof SlabBlock) return FLOOR;
        var fluid = state.getFluidState();
        if (fluid.is(FluidTags.WATER)) return WET_WATER;
        if (fluid.is(FluidTags.LAVA)) return WET_LAVA;
        return OPEN;
    }

    private boolean sampleCaveBlock(Snapshot scan, boolean skipEmptySections) {
        int y = scan.y;
        if (skipEmptySections && scan.caveSectionY != (y >> 4)) {
            scan.caveSectionY = y >> 4;
            scan.caveSection = scan.columnChunk.getSection(scan.columnChunk.getSectionIndex(y));
            scan.caveSamples = scan.caveSection.hasOnlyAir() ? null
                    : caveSections.section(scan.blockX >> 4, scan.caveSectionY, scan.blockZ >> 4);
        }
        if (skipEmptySections && scan.caveSamples == null) {
            int last = Math.min(scan.highY, y | 15);
            scan.caveColumn.acceptAir(y, last, scan.focusY);
            scan.y = last + 1;
        } else {
            int kind;
            if (skipEmptySections) {
                int index = CaveSectionCache.index(scan.blockX, y, scan.blockZ);
                kind = scan.caveSamples[index] - 1;
                if (kind < 0) {
                    kind = caveBlockKind(scan.caveSection.getBlockState(scan.blockX & 15, y & 15, scan.blockZ & 15));
                    scan.caveSamples[index] = (byte) (kind + 1);
                }
            } else {
                kind = caveBlockKind(scan.columnChunk.getBlockState(cursor.set(scan.blockX, y, scan.blockZ)));
            }
            if (kind == FLOOR && scan.inTile
                    && (scan.rockY == Integer.MIN_VALUE || Math.abs(y - scan.focusY) < Math.abs(scan.rockY - scan.focusY))) {
                scan.rockY = y;
            }
            scan.caveColumn.accept(y, scan.focusY, kind);
            scan.y++;
        }
        if (scan.y <= scan.highY) return false;

        int kind = scan.caveColumn.result();
        if (kind == CAVE_ROCK) {
            if (scan.rockY != Integer.MIN_VALUE) {
                cursor.set(scan.blockX, scan.rockY, scan.blockZ);
                scan.colors[scan.column] = textureColors.block(scan.columnChunk.getBlockState(cursor), level, cursor);
            }
            return storeColumn(scan, kind);
        }
        if (kind == CAVE_SHAFT) return storeColumn(scan, kind);
        int floorY = scan.caveColumn.y();
        BlockState floor = scan.columnChunk.getBlockState(cursor.set(scan.blockX, floorY, scan.blockZ));
        int baseY = floorY * HEIGHT_UNIT;
        if (kind == FLOOR) {
            int height = baseY + landHeight(floor);
            int color = scan.inTile ? textureColors.block(floor, level, cursor) : 0;
            if (scan.inTile && floorY < scan.highY) {
                cursor.setY(floorY + 1);
                var plant = scan.columnChunk.getBlockState(cursor);
                if (plant.getRenderShape() == RenderShape.MODEL && plant.getFluidState().isEmpty()) {
                    int plantColor = textureColors.block(plant, level, cursor);
                    if (plantColor != 0) color = plantColor;
                }
            }
            return storeColumn(scan, height, color == 0 ? 0xff8c8a88 : color, LAND, 0);
        }
        // Use the block's own fluid height, rather than consulting a different vertical layer
        // when the band cuts through a taller water or lava column.
        var fluid = floor.getFluidState();
        int fluidHeight = Math.clamp(Math.round(fluid.getOwnHeight() * HEIGHT_UNIT), 1, HEIGHT_UNIT);
        return storeColumn(scan, baseY + fluidHeight, scan.inTile ? textureColors.fluid(fluid, level, cursor) : 0,
                kind == WET_WATER ? WATER : LAVA, kind == WET_WATER ? scan.caveColumn.depth() : 0);
    }

    private boolean sampleSurfaceBlock(Snapshot scan) {
        cursor.set(scan.blockX, scan.y, scan.blockZ);
        if (scan.waterDepth > 0) {
            if (scan.columnChunk.getFluidState(cursor).is(FluidTags.WATER)) {
                scan.waterDepth++;
                if (scan.waterDepth < MAX_WATER_DEPTH && scan.y > minY) {
                    scan.y--;
                    return false;
                }
            }
            return storeColumn(scan, scan.waterY, scan.waterColor, WATER, scan.waterDepth - 1);
        }

        var state = scan.columnChunk.getBlockState(cursor);
        if (scan.plantColor != 0 && (scan.y < scan.plantY - 2 || state.isAir())) {
            return storeColumn(scan, scan.plantY * HEIGHT_UNIT, scan.plantColor, LAND, 0);
        }
        if (!state.isAir()) {
            int baseY = scan.y * HEIGHT_UNIT;
            int color = state.getRenderShape() == RenderShape.MODEL ? textureColors.block(state, level, cursor) : 0;
            var fluid = state.getFluidState();
            // Keep a canopy or a waterlogged solid's own texture, not the fluid inside it.
            if (color != 0 && state.is(BlockTags.LEAVES)) {
                return storeColumn(scan, baseY + HEIGHT_UNIT, scan.plantColor != 0 ? scan.plantColor : color, CANOPY, 0);
            }
            if (color != 0 && (state.is(Blocks.SNOW) || state.getBlock() instanceof SlabBlock || MinecraftClientAccess.blocksMotion(state))) {
                return storeColumn(scan, baseY + landHeight(state), scan.plantColor != 0 ? scan.plantColor : color, LAND, 0);
            }
            if (scan.plantColor == 0 && color != 0 && fluid.isEmpty()) {
                // A crop or other thin model supplies the color, but keep the supporting soil height for relief.
                scan.plantColor = color;
                scan.plantY = scan.y;
            }
            if (scan.plantColor != 0 && !fluid.isEmpty()) {
                return storeColumn(scan, scan.plantY * HEIGHT_UNIT, scan.plantColor, LAND, 0);
            }
            if (!fluid.isEmpty()) {
                // For an exposed fluid use its own rendered height. A slice can cut through a taller fluid column.
                float top = scan.y == scan.topY ? fluid.getOwnHeight() : fluid.getHeight(scan.columnChunk, cursor);
                int height = baseY + Math.clamp(Math.round(top * HEIGHT_UNIT), 1, HEIGHT_UNIT);
                int fluidColor = scan.inTile ? textureColors.fluid(fluid, level, cursor) : 0;
                if (fluid.is(FluidTags.WATER)) {
                    // Only the rendered columns need depth; the halo contributes heights.
                    if (!scan.inTile || scan.y == minY) return storeColumn(scan, height, fluidColor, WATER, 0);
                    scan.waterY = height;
                    scan.waterColor = fluidColor;
                    scan.waterDepth = 1;
                    scan.y--;
                    return false;
                }
                if (fluid.is(FluidTags.LAVA)) return storeColumn(scan, height, fluidColor, LAVA, 0);
            }
        }
        scan.y--;
        return false;
    }

    private int landHeight(BlockState state) {
        // Most terrain is full-height; cached collision shapes cover slabs, paths, farmland and similar partial blocks.
        if (state.isSolidRender()) return HEIGHT_UNIT;
        if (state.is(Blocks.SNOW)) return state.getValue(SnowLayerBlock.LAYERS) * (HEIGHT_UNIT / 8);
        // Don't query dynamic geometry that could depend on blocks beyond the sampled halo.
        if (state.getBlock().hasDynamicShape()) return HEIGHT_UNIT;
        var shape = state.getCollisionShape(level, cursor);
        return shape.isEmpty() ? HEIGHT_UNIT : Math.clamp((int) Math.round(shape.max(Direction.Axis.Y) * HEIGHT_UNIT), 1, HEIGHT_UNIT);
    }

    private static boolean storeColumn(Snapshot scan, int height, int color, int surface, int depth) {
        scan.colors[scan.column] = color;
        return storeColumn(scan, TerrainRelief.pack(height, surface, depth));
    }

    private static boolean storeColumn(Snapshot scan, int sample) {
        scan.raw[scan.column++] = sample;
        scan.y = Integer.MIN_VALUE;
        scan.waterDepth = 0;
        scan.plantColor = 0;
        scan.rockY = Integer.MIN_VALUE;
        return true;
    }

    private void submit(Snapshot scan, boolean useDisk, boolean speculative) {
        Tile tile = scan.tile;
        if (speculative) prefetchPending = tile;
        else tile.pending = true;
        queued++;
        int x = tile.x, z = tile.z;
        WorldArchive.Source source = useDisk && !speculative ? mapSource : null;
        Path directory = source == null ? null : source.path();
        int y = scan.focusY;
        boolean depth = scan.depth;
        long generation = scan.generation;
        int[] raw = scan.raw, colors = scan.colors;
        int sampleY = depth ? y : scan.chunks[4].getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 8, 8) + 1;
        String biome = speculative ? null : level.getBiome(cursor.set(x * 16 + 8, sampleY, z * 16 + 8))
                .unwrapKey().map(ResourceKey::identifier).map(Object::toString).orElse(null);
        worker.execute(() -> {
            int[] pixels = null;
            BitSet solidRock = null;
            BitSet openFloor = null;
            boolean persisted = false;
            try {
                if (source != null) cache.identify(directory, source.world(), source.dimension(), source.label());
                var encoded = cache.encodeTile(directory, x, z, raw, colors, depth, y, sampleY, biome);
                pixels = encoded.pixels();
                persisted = encoded.onDisk();
                if (depth) {
                    solidRock = solidRock(raw);
                    openFloor = openFloor(raw);
                }
            } catch (RuntimeException error) {
                LogUtils.getLogger().warn("WexSense could not build terrain tile at {}, {}", x, z, error);
            } finally {
                results.add(new Result(tile, generation, y, depth, pixels, solidRock, openFloor, speculative, sampleY, biome, persisted));
            }
        });
    }

    static BitSet solidRock(int[] raw) {
        BitSet mask = null;
        for (int z = 0; z < TILE_SIDE; z++) {
            int i = TerrainRelief.index(0, z);
            for (int x = 0; x < TILE_SIDE; x++, i++) {
                // Keep the immediate wall outlines next to openings, even across chunk boundaries.
                if (TerrainRelief.caveIndex(raw, i) != TerrainRelief.ROCK_INDEX) continue;
                if (mask == null) mask = new BitSet(TILE_PIXELS);
                mask.set(z * TILE_SIDE + x);
            }
        }
        return mask;
    }

    static int[] mixSolidRock(int[] cave, int[] surface, BitSet mask, int shade) {
        int[] mixed = cave.clone();
        for (int i = mask.nextSetBit(0); i >= 0; i = mask.nextSetBit(i + 1)) {
            if (surface[i] != 0) mixed[i] = shade == 255 ? surface[i] : ARGB.scaleRGB(surface[i], shade / 255f);
        }
        return mixed;
    }

    private static BitSet openFloor(int[] raw) {
        BitSet mask = new BitSet(TILE_PIXELS);
        for (int z = 0; z < TILE_SIDE; z++) {
            int start = TerrainRelief.index(0, z);
            for (int x = 0; x < TILE_SIDE; x++) {
                int sample = raw[start + x];
                if (sample != NO_SAMPLE && sample != CAVE_ROCK && sample != CAVE_SHAFT) mask.set(z * TILE_SIDE + x);
            }
        }
        return mask;
    }

    static int[] encode(int[] raw, int[] colors, boolean depth) {
        int[] out = new int[TILE_PIXELS];
        for (int z = 0; z < TILE_SIDE; z++) {
            int i = TerrainRelief.index(0, z);
            for (int x = 0; x < TILE_SIDE; x++, i++) {
                int sample = raw[i];
                if (sample == NO_SAMPLE) {
                    out[z * TILE_SIDE + x] = VOID_COLOR;
                    continue;
                }
                int color;
                if (depth && (sample == CAVE_ROCK || sample == CAVE_SHAFT)) {
                    color = TerrainPalette.cave(TerrainRelief.caveIndex(raw, i), colors[i]);
                } else if (TerrainRelief.surface(sample) == WATER) {
                    color = TerrainPalette.water(colors[i], TerrainRelief.depth(sample));
                } else {
                    color = ARGB.scaleRGB(colors[i], TerrainRelief.shade(raw, i, depth));
                }
                out[z * TILE_SIDE + x] = color;
            }
        }
        return out;
    }

    public static int atlasSlot(int chunk) { return Math.floorMod(chunk, SIDE); }
    private static long chunkKey(int x, int z) { return (long) x << 32 | Integer.toUnsignedLong(z); }
    private Tile tile(int x, int z) { return tiles.get(chunkKey(x, z)); }

    private boolean inAtlas(int x, int z) {
        return positioned && Math.abs(x - centerX) <= RADIUS && Math.abs(z - centerZ) <= RADIUS;
    }

    private Tile remember(int x, int z) {
        long key = chunkKey(x, z);
        Tile tile = tiles.get(key);
        if (tile == null) {
            tile = new Tile(x, z);
            tiles.put(key, tile);
            archive.track(x, z);
            survey.add(tile);
        }
        return tile;
    }

    public int[] pixels(int x, int z) {
        if (!inAtlas(x, z)) return null;
        Tile tile = tile(x, z);
        int[] pixels = tile == null ? null : visiblePixels(tile);
        if (pixels == null && cacheDirectory != null) pixels = archive.livePixels(cacheDirectory, x, z, cave ? focusY : null);
        if (tile == null || browsing) return pixels;
        // Keep the last complete tile while the new height is being sampled.
        if (pixels == null) return tile.lastVisible;
        return tile.lastVisible = pixels;
    }

    private int[] visiblePixels(Tile tile) {
        Layer layer = visibleLayer(tile);
        if (layer == null) return null;
        if (cave) tile.slices.getAndMoveToLast(layer.y);
        if (floorMode) return floorPixels(tile, layer);
        if (!cave || !surfaceInSolidRock || layer.solidRock == null || tile.surface.pixels == null) return layer.pixels;
        if (tile.mixed == null || tile.mixedSlice != layer || tile.mixedShade != mixedShade) {
            tile.mixed = mixSolidRock(layer.pixels, tile.surface.pixels, layer.solidRock, mixedShade);
            tile.mixedSlice = layer;
            tile.mixedShade = mixedShade;
        }
        return tile.mixed;
    }

    // Legacy disk files used four shared slots. In memory each height has its own key.
    static int depthSlot(int y) { return Math.floorMod(Math.floorDiv(y, 3), 4); }

    private Layer visibleLayer(Tile tile) {
        if (!cave) return tile.surface.pixels == null ? null : tile.surface;
        Layer exact = floorMode || browsing ? storedFloor(tile, focusY) : null;
        if (exact != null) return exact;
        Layer closest = closestSlice(tile, focusY);
        return floorMode && selectedFloor == null && closest != null && Math.abs(closest.y - focusY) > CAVE_Y_TOLERANCE
                ? null : closest;
    }

    private int[] floorPixels(Tile tile, Layer current) {
        if (current.solidRock == null || current.y != focusY) return current.pixels;
        if (tile.floorPixels != null && tile.floorY == focusY) return tile.floorPixels;
        Layer above = storedFloor(tile, focusY + FLOOR_STEP), below = storedFloor(tile, focusY - FLOOR_STEP);
        int[] pixels = current.pixels;
        if (above != null || below != null) {
            for (int i = current.solidRock.nextSetBit(0); i >= 0; i = current.solidRock.nextSetBit(i + 1)) {
                boolean upper = above != null && above.openFloor.get(i);
                if (!upper && (below == null || !below.openFloor.get(i))) continue;
                if (pixels == current.pixels) pixels = current.pixels.clone();
                pixels[i] = ARGB.srgbLerp(.35f, pixels[i], upper ? 0xffa2aec8 : 0xff6d8f99);
            }
        }
        tile.floorY = focusY;
        return tile.floorPixels = pixels;
    }

    private static Layer storedFloor(Tile tile, int y) {
        return tile.slices == null ? null : tile.slices.get(y);
    }

    private static boolean hasFloor(Tile tile, int y) {
        Layer layer = storedFloor(tile, y);
        return layer != null && !layer.dirty;
    }

    private static Layer closestSlice(Tile tile, int y) {
        if (tile.slices == null) return null;
        Layer exact = tile.slices.get(y);
        if (exact != null) return exact;
        Layer closest = null;
        int distance = CAVE_ABOVE + 1;
        for (Layer layer : tile.slices.values()) {
            int delta = Math.abs(layer.y - y);
            if (delta < distance || (delta == distance && closest != null && layer.y < closest.y)) {
                distance = delta;
                closest = layer;
            }
        }
        return closest;
    }

    @Override public void close() {
        archive.close();
        worker.shutdownNow();
    }

    private static final class Layer {
        int y, sampleY;
        boolean dirty, archived;
        String biome;
        int[] pixels;
        BitSet solidRock, openFloor;
    }

    private static final class Tile {
        final Layer surface = new Layer();
        Int2ObjectLinkedOpenHashMap<Layer> slices;
        Layer mixedSlice;
        BitSet savedFloors;
        int[] mixed, floorPixels, lastVisible;
        final int x, z;
        int mixedShade, floorY;
        long generation;
        boolean pending;
        boolean surfacePersisted, volumeDirty = true;

        Tile(int x, int z) { this.x = x; this.z = z; }

        Layer slice(int y) {
            if (slices == null) slices = new Int2ObjectLinkedOpenHashMap<>(RECENT_SLICES);
            Layer layer = slices.getAndMoveToLast(y);
            if (layer != null) return layer;
            if (slices.size() == RECENT_SLICES) slices.removeFirst();
            layer = new Layer();
            slices.put(y, layer);
            return layer;
        }

        void dropLayers() {
            surface.pixels = mixed = floorPixels = lastVisible = null;
            surface.archived = false;
            surfacePersisted = false;
            savedFloors = null;
            mixedSlice = null;
            slices = null;
        }

    }

    private static final class Snapshot {
        final Tile tile;
        final LevelChunk[] chunks;
        final long generation;
        final boolean depth;
        final int focusY, lowY, highY;
        final int[] raw = new int[SAMPLE_COUNT], colors = new int[SAMPLE_COUNT];
        final TerrainRelief.CaveColumn caveColumn;
        LevelChunk columnChunk;
        LevelChunkSection caveSection;
        byte[] caveSamples;
        boolean inTile;
        int column, blockX, blockZ, y = Integer.MIN_VALUE;
        int topY, waterY, waterDepth, waterColor, plantColor, plantY;
        int rockY = Integer.MIN_VALUE, caveSectionY;

        Snapshot(Tile tile, boolean depth, int focusY, int minY, int maxY, LevelChunk[] chunks) {
            this.tile = tile;
            this.chunks = chunks;
            this.depth = depth;
            this.focusY = focusY;
            lowY = Math.max(minY, focusY - CAVE_BELOW);
            highY = Math.min(maxY, focusY + CAVE_ABOVE);
            caveColumn = depth ? new TerrainRelief.CaveColumn() : null;
            generation = tile.generation;
        }

        void positionColumn() {
            caveSectionY = Integer.MIN_VALUE;
            int localX = column % SAMPLE_SIDE - SUN_REACH, localZ = column / SAMPLE_SIDE - SUN_REACH;
            int chunkX = localX >> 4, chunkZ = localZ >> 4;
            columnChunk = chunks[(chunkZ + 1) * 3 + chunkX + 1];
            inTile = chunkX == 0 && chunkZ == 0;
            blockX = (tile.x << 4) + localX;
            blockZ = (tile.z << 4) + localZ;
        }
    }

    private record Result(Tile tile, long generation, int y, boolean depth, int[] pixels, BitSet solidRock, BitSet openFloor,
                          boolean speculative, int sampleY, String biome, boolean persisted) { }
}
