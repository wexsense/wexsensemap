package ru.wexsense.client.map;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import net.minecraft.core.BlockPos;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** Reads explored terrain independently of the client chunk ring. */
public final class WorldArchive implements AutoCloseable {
    public static final int PAGE_PIXELS = 128;
    private static final int DISK_RECENT_LIMIT = TerrainMap.SIDE * TerrainMap.SIDE;
    private static final int SURFACE = 0, HEIGHT_OFFSET = 4101, LAYER_BITS = 14;
    private static final Pattern DIRECTORY = Pattern.compile("[a-z0-9_-]+-[0-9a-f]{24}");
    private static final Pattern TILE = Pattern.compile("(-?\\d+)_(-?\\d+)(?:\\.slice-([0-3])|\\.y(-?\\d+))?\\.bin");
    private static final List<String> VANILLA_DIMENSIONS = List.of("minecraft:overworld", "minecraft:the_nether", "minecraft:the_end");

    public record Source(Path path, String world, String dimension, String label) { }
    public record Page(int x, int z, int stride, Integer caveY) {
        public int span() { return PAGE_PIXELS * stride; }
        int firstX() { return Math.floorDiv(x * span(), 16); }
        int firstZ() { return Math.floorDiv(z * span(), 16); }
        public long region() {
            return regionKey(x, z, stride, layer(caveY));
        }
    }
    public record Info(Integer y, String biome) { }
    public record Request(CompletableFuture<int[]> result, AtomicBoolean canceled) {
        public void cancel() { canceled.set(true); }
    }
    private record Cell(Path path, long pos, int slot) { }
    private record CachedTile(TileCache.SavedTile tile, boolean persisted) { }
    private record Index(LongSet tiles, LongSet regions, BlockPos center) { }

    private final Path root;
    private final TileCache cache;
    private final ExecutorService reader = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "WexSense world map");
        worker.setDaemon(true);
        return worker;
    });
    private final LinkedHashMap<Cell, CachedTile> live = new LinkedHashMap<>();
    private final LinkedHashMap<Cell, CachedTile> diskRecent = new LinkedHashMap<>();
    private final HashMap<Cell, CachedTile> resident = new HashMap<>();
    private final LongSet loaded = new LongOpenHashSet();
    private Path activePath;
    private View view;

    WorldArchive(Path root, TileCache cache) {
        this.root = root;
        this.cache = cache;
    }

    public Source source(String world, String dimension, String label) {
        return new Source(cache.directory(world, dimension), world, dimension, label);
    }

    public CompletableFuture<Long> cacheSize() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return cache.sizeOnDisk();
            } catch (IOException | SecurityException ignored) {
                return -1L;
            }
        }, reader);
    }

    CompletableFuture<ChunkPreview.Volume[]> preview(Source source, int centerX, int centerZ, long liveMask) {
        return preview(source, centerX, centerZ, ChunkPreview.GRID, liveMask);
    }

    CompletableFuture<ChunkPreview.Volume[]> preview(Source source, int centerX, int centerZ, int grid, long liveMask) {
        var surfaces = new TileCache.SavedTile[grid * grid];
        if (liveMask == (1L << surfaces.length) - 1) {
            return CompletableFuture.completedFuture(new ChunkPreview.Volume[surfaces.length]);
        }
        for (int i = 0; i < surfaces.length; i++) {
            if ((liveMask & 1L << i) != 0) continue;
            int x = centerX + i % grid - grid / 2, z = centerZ + i / grid - grid / 2;
            surfaces[i] = sampled(new Cell(source.path, pack(x, z), SURFACE));
        }
        return CompletableFuture.supplyAsync(() -> {
            var volumes = new ChunkPreview.Volume[surfaces.length];
            boolean saved = false;
            try {
                saved = TileCache.ordinaryDirectory(TileCache.attributes(root))
                        && TileCache.ordinaryDirectory(TileCache.attributes(source.path));
            } catch (IOException | SecurityException ignored) { }
            for (int i = 0; i < volumes.length; i++) {
                if ((liveMask & 1L << i) != 0) continue;
                int x = centerX + i % grid - grid / 2, z = centerZ + i / grid - grid / 2;
                if (saved) volumes[i] = ChunkPreviewCache.read(source.path, x, z);
                if (volumes[i] == null) {
                    var surface = surfaces[i];
                    if (surface == null && saved) surface = cache.readSaved(source.path, x, z, false, 0);
                    if (surface != null) volumes[i] = ChunkPreview.Volume.surface(surface);
                }
            }
            return volumes;
        }, reader);
    }

    public CompletableFuture<List<Source>> catalog(Source active, List<Source> known, Path saves) {
        return CompletableFuture.supplyAsync(() -> discover(active, known, saves), reader);
    }

    private List<Source> discover(Source active, List<Source> known, Path saves) {
        var candidates = new HashMap<Path, Source>();
        for (Source source : known) {
            candidates.put(source.path, source);
            addVanillaDimensions(candidates, source.world, source.label);
        }
        if (active != null) addVanillaDimensions(candidates, active.world, active.label);
        if (saves != null) {
            try (var worlds = Files.newDirectoryStream(saves)) {
                for (Path folder : worlds) {
                    if (!Files.isRegularFile(folder.resolve("level.dat"))) continue;
                    String world = "local:" + folder.toAbsolutePath().normalize();
                    addVanillaDimensions(candidates, world, folder.getFileName().toString());
                }
            } catch (IOException | DirectoryIteratorException | SecurityException ignored) { }
        }
        var found = new ArrayList<Source>();
        if (active != null) found.add(active);
        try {
            if (!TileCache.ordinaryDirectory(TileCache.attributes(root))) return found;
            try (var dirs = Files.newDirectoryStream(root)) {
                for (Path dir : dirs) {
                    String folder = dir.getFileName().toString();
                    if (active != null && active.path.equals(dir) || !DIRECTORY.matcher(folder).matches()) continue;
                    if (!TileCache.ordinaryDirectory(TileCache.attributes(dir)) || !containsTiles(dir)) continue;
                    var identity = cache.identity(dir);
                    String world = identity.getProperty("world"), dimension = identity.getProperty("dimension");
                    Source source = candidates.get(dir);
                    if (world != null && dimension != null && cache.directory(world, dimension).equals(dir)) {
                        source = new Source(dir, world, dimension, identity.getProperty("label", label(world)));
                    }
                    if (source == null) {
                        String prefix = folder.substring(0, folder.length() - 25);
                        String hash = folder.substring(folder.length() - 24);
                        String legacyDimension = VANILLA_DIMENSIONS.stream().filter(id -> id.replace(':', '_').equals(prefix))
                                .findFirst().orElse(prefix);
                        source = new Source(dir, null, legacyDimension, hash.substring(0, 8));
                    }
                    found.add(source);
                }
            }
        } catch (IOException | DirectoryIteratorException | SecurityException ignored) { }
        int from = active == null ? 0 : 1;
        found.subList(from, found.size()).sort(Comparator.comparing(Source::label, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Source::dimension));
        return List.copyOf(found);
    }

    private void addVanillaDimensions(Map<Path, Source> known, String world, String label) {
        for (String dimension : VANILLA_DIMENSIONS) {
            Source result = source(world, dimension, label);
            known.putIfAbsent(result.path, result);
        }
    }

    public static String label(String world) {
        if (world.startsWith("local:")) {
            String path = world.substring(6).replace('\\', '/').replaceAll("/+$", "");
            return path.substring(path.lastIndexOf('/') + 1);
        }
        return world.startsWith("remote:") ? world.substring(7) : world;
    }

    private static boolean containsTiles(Path dir) throws IOException {
        try (var files = Files.newDirectoryStream(dir, "*.bin")) {
            for (Path file : files) if (TILE.matcher(file.getFileName().toString()).matches()) return true;
        }
        return false;
    }

    void publish(Path path, int x, int z, boolean depth, TileCache.SavedTile tile, boolean persisted) {
        var cell = new Cell(path, pack(x, z), depth ? layer(tile.y()) : SURFACE);
        var cached = new CachedTile(tile, persisted);
        live.remove(cell);
        diskRecent.remove(cell);
        // Only the surface of each loaded chunk stays resident.
        if (!depth && path.equals(activePath) && loaded.contains(cell.pos)) {
            resident.put(cell, cached);
        } else remember(cell, cached);
        if (view != null) view.changed(cell, persisted);
    }

    private void remember(Cell cell, CachedTile tile) {
        (tile.persisted ? diskRecent : live).put(cell, tile);
        // Volatile tiles are the only copy of explored terrain; retain them until the cache is cleared.
        // Disk-backed history only needs a small allowance for recent tiles used by the HUD.
        if (diskRecent.size() > DISK_RECENT_LIMIT) diskRecent.pollFirstEntry();
    }

    void activate(Path path) {
        resident.forEach(this::remember);
        resident.clear();
        loaded.clear();
        activePath = path;
    }

    void track(int x, int z) { loaded.add(pack(x, z)); }

    void release(int x, int z) {
        long pos = pack(x, z);
        if (!loaded.remove(pos)) return;
        Cell cell = new Cell(activePath, pos, SURFACE);
        CachedTile tile = resident.remove(cell);
        if (tile != null) remember(cell, tile);
    }

    void clearLive() {
        live.clear();
        diskRecent.clear();
        resident.clear();
        if (view != null) view.close();
    }

    int[] livePixels(Path path, int x, int z, Integer caveY) {
        var tile = sampled(new Cell(path, pack(x, z), layer(caveY)));
        return compatible(tile, caveY) ? tile.pixels() : null;
    }

    private TileCache.SavedTile sampled(Cell key) {
        CachedTile found = resident.get(key);
        if (found == null) found = live.get(key);
        if (found == null) found = diskRecent.get(key);
        return found == null ? null : found.tile;
    }

    public View open(Source source) {
        if (view != null) view.close();
        return view = new View(source);
    }

    @Override public void close() {
        if (view != null) view.close();
        reader.shutdownNow();
    }

    public final class View implements AutoCloseable {
        private final Source source;
        private final CompletableFuture<Index> files;
        private final LongSet liveRegions = new LongOpenHashSet();
        private final LongSet additionalTiles = new LongOpenHashSet();
        private LongSet changes = new LongOpenHashSet();
        private volatile boolean closed;

        private View(Source source) {
            this.source = source;
            addCoverage(live);
            addCoverage(diskRecent);
            addCoverage(resident);
            files = CompletableFuture.supplyAsync(this::index, reader);
        }

        private void addCoverage(Map<Cell, CachedTile> tiles) {
            for (Cell cell : tiles.keySet()) if (source.path.equals(cell.path)) cover(liveRegions, x(cell.pos), z(cell.pos), cell.slot);
        }

        public boolean ready() { return files.isDone() && !files.isCompletedExceptionally() && !closed; }
        public boolean isClosed() { return closed; }
        public BlockPos center() { return ready() ? files.getNow(null).center : null; }

        private Index index() {
            var tiles = new LongOpenHashSet();
            var regions = new LongOpenHashSet();
            long sumX = 0, sumZ = 0;
            try {
                if (!TileCache.ordinaryDirectory(TileCache.attributes(root))
                        || !TileCache.ordinaryDirectory(TileCache.attributes(source.path))) return new Index(tiles, regions, null);
                try (var entries = Files.newDirectoryStream(source.path, "*.bin")) {
                    for (Path file : entries) {
                        if (closed) break;
                        var match = TILE.matcher(file.getFileName().toString());
                        if (!match.matches()) continue;
                        try {
                            int x = Integer.parseInt(match.group(1)), z = Integer.parseInt(match.group(2));
                            if (Math.abs((long) x) > 1_875_000 || Math.abs((long) z) > 1_875_000) continue;
                            int slot = SURFACE;
                            if (match.group(4) != null) {
                                int y = Integer.parseInt(match.group(4));
                                if (y < -4096 || y > 4095) continue;
                                slot = layer(y);
                            } else if (match.group(3) != null) slot = Integer.parseInt(match.group(3)) + 1;
                            if (tiles.add(indexKey(pack(x, z), slot))) {
                                sumX += x;
                                sumZ += z;
                                cover(regions, x, z, slot);
                            }
                        } catch (NumberFormatException ignored) { }
                    }
                }
            } catch (IOException | DirectoryIteratorException | SecurityException ignored) { }
            BlockPos center = null;
            if (!tiles.isEmpty()) {
                double meanX = sumX / (double) tiles.size(), meanZ = sumZ / (double) tiles.size();
                double nearest = Double.POSITIVE_INFINITY;
                for (var it = tiles.iterator(); it.hasNext() && !closed;) {
                    long key = it.nextLong();
                    int x = (int) (key >> (22 + LAYER_BITS)) << 10 >> 10;
                    int z = (int) (key >> LAYER_BITS) << 10 >> 10;
                    double dx = x - meanX, dz = z - meanZ, distance = dx * dx + dz * dz;
                    if (distance < nearest) {
                        nearest = distance;
                        center = new BlockPos(x * 16 + 8, 0, z * 16 + 8);
                    }
                }
            }
            return new Index(tiles, regions, center);
        }

        private void changed(Cell cell, boolean persisted) {
            if (!source.path.equals(cell.path)) return;
            cover(changes, x(cell.pos), z(cell.pos), cell.slot);
            cover(liveRegions, x(cell.pos), z(cell.pos), cell.slot);
            if (persisted) additionalTiles.add(indexKey(cell.pos, cell.slot));
        }

        public LongSet takeChanges() {
            if (changes.isEmpty()) return LongSets.EMPTY_SET;
            LongSet changed = changes;
            changes = new LongOpenHashSet();
            return changed;
        }

        public boolean mightHave(Page page) {
            long key = page.region();
            var regions = files.getNow(null).regions;
            return liveRegions.contains(key) || regions.contains(key) || page.caveY != null
                    && regions.contains(regionKey(page.x, page.z, page.stride, legacy(page.caveY)));
        }

        public Request load(Page page) {
            if (!ready()) throw new IllegalStateException("World map index is still loading");
            var nearby = new HashMap<Long, TileCache.SavedTile>();
            int slot = layer(page.caveY);
            int firstX = page.firstX(), firstZ = page.firstZ(), chunks = page.span() / 16;
            if (chunks * chunks <= resident.size() + live.size() + diskRecent.size()) {
                for (int z = firstZ; z < firstZ + chunks; z++) {
                    for (int x = firstX; x < firstX + chunks; x++) {
                        long pos = pack(x, z);
                        TileCache.SavedTile tile = sampled(new Cell(source.path, pos, slot));
                        if (tile != null) nearby.put(pos, tile);
                    }
                }
            } else {
                copyNearby(live, nearby, page, slot);
                copyNearby(diskRecent, nearby, page, slot);
                copyNearby(resident, nearby, page, slot);
            }
            var extra = new LongOpenHashSet(additionalTiles);
            var canceled = new AtomicBoolean();
            return new Request(CompletableFuture.supplyAsync(() -> assemble(page, nearby, slot, extra, canceled), reader), canceled);
        }

        private void copyNearby(Map<Cell, CachedTile> from, Map<Long, TileCache.SavedTile> to, Page page, int slot) {
            int firstX = page.firstX(), firstZ = page.firstZ(), chunks = page.span() / 16;
            for (var entry : from.entrySet()) {
                Cell cell = entry.getKey();
                if (cell.slot != slot || !cell.path.equals(source.path)) continue;
                int x = x(cell.pos), z = z(cell.pos);
                if (x >= firstX && x < firstX + chunks && z >= firstZ && z < firstZ + chunks) to.put(cell.pos, entry.getValue().tile);
            }
        }

        private int[] assemble(Page page, Map<Long, TileCache.SavedTile> nearby, int slot, LongSet extra, AtomicBoolean canceled) {
            LongSet index = files.getNow(null).tiles;
            int chunks = page.span() / 16, firstX = page.firstX(), firstZ = page.firstZ();
            int[] image = null;
            for (int dz = 0; dz < chunks && !closed && !canceled.get(); dz++) {
                for (int dx = 0; dx < chunks; dx++) {
                    int x = firstX + dx, z = firstZ + dz;
                    long key = pack(x, z);
                    TileCache.SavedTile tile = nearby.get(key);
                    long indexKey = indexKey(key, slot);
                    if (!compatible(tile, page.caveY) && (extra.contains(indexKey) || index.contains(indexKey)
                            || page.caveY != null && index.contains(indexKey(key, legacy(page.caveY))))) tile = read(x, z, page.caveY);
                    if (!compatible(tile, page.caveY)) continue;
                    if (image == null) image = new int[PAGE_PIXELS * PAGE_PIXELS];
                    copyTile(image, tile.pixels(), dx, dz, page.stride);
                }
            }
            return closed || canceled.get() ? null : image;
        }

        public CompletableFuture<Info> probe(int x, int z, Integer caveY) {
            int slot = layer(caveY);
            long key = pack(x, z);
            TileCache.SavedTile tile = sampled(new Cell(source.path, key, slot));
            if (compatible(tile, caveY)) return CompletableFuture.completedFuture(info(tile));
            long indexed = indexKey(key, slot);
            if (!ready()) return CompletableFuture.completedFuture(null);
            LongSet indexedTiles = files.getNow(null).tiles;
            if (!indexedTiles.contains(indexed) && !additionalTiles.contains(indexed)
                    && (caveY == null || !indexedTiles.contains(indexKey(key, legacy(caveY))))) {
                return CompletableFuture.completedFuture(null);
            }
            return CompletableFuture.supplyAsync(() -> {
                TileCache.SavedTile stored = closed ? null : read(x, z, caveY);
                return compatible(stored, caveY) ? info(stored) : null;
            }, reader);
        }

        private TileCache.SavedTile read(int x, int z, Integer caveY) {
            return cache.readSaved(source.path, x, z, caveY != null, caveY == null ? 0 : caveY);
        }

        @Override public void close() {
            closed = true;
            if (WorldArchive.this.view == this) WorldArchive.this.view = null;
        }
    }

    private static boolean compatible(TileCache.SavedTile tile, Integer y) {
        return tile != null && (y == null || tile.y() == y);
    }

    private static Info info(TileCache.SavedTile tile) {
        return new Info(tile.y() == TileCache.UNKNOWN_Y ? null : tile.y(), tile.biome());
    }

    static void copyTile(int[] page, int[] tile, int chunkX, int chunkZ, int stride) {
        if (stride == 1) {
            int offset = chunkZ * 16 * PAGE_PIXELS + chunkX * 16;
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                page[offset + z * PAGE_PIXELS + x] = pageColor(tile[z * 16 + x]);
            }
            return;
        }
        int size = 16 / stride;
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int i = (z * stride) * 16 + x * stride;
                int a = 0, r = 0, g = 0, b = 0;
                for (int dz = 0; dz < stride; dz++) {
                    for (int dx = 0; dx < stride; dx++) {
                        int c = pageColor(tile[i + dz * 16 + dx]), alpha = c >>> 24;
                        a += alpha;
                        r += (c >>> 16 & 255) * alpha;
                        g += (c >>> 8 & 255) * alpha;
                        b += (c & 255) * alpha;
                    }
                }
                int pixel = a == 0 ? 0 : (a / (stride * stride)) << 24 | (r / a) << 16 | (g / a) << 8 | b / a;
                page[(chunkZ * size + z) * PAGE_PIXELS + chunkX * size + x] = pixel;
            }
        }
    }

    private static int pageColor(int color) {
        return color == TerrainMap.VOID_COLOR ? TerrainMap.VOID_DISPLAY_COLOR : color;
    }

    private static long indexKey(long pos, int slot) {
        return ((long) (x(pos) & 0x3fffff) << (22 + LAYER_BITS)) | ((long) (z(pos) & 0x3fffff) << LAYER_BITS) | slot;
    }

    private static void cover(LongSet regions, int x, int z, int slot) {
        for (int stride = 1; stride <= 16; stride *= 2) {
            int chunks = PAGE_PIXELS * stride / 16;
            regions.add(regionKey(Math.floorDiv(x, chunks), Math.floorDiv(z, chunks), stride, slot));
        }
    }

    private static long regionKey(int x, int z, int stride, int slot) {
        return ((long) (x & 0x1fffff) << (24 + LAYER_BITS)) | ((long) (z & 0x1fffff) << (3 + LAYER_BITS))
                | Integer.numberOfTrailingZeros(stride) << LAYER_BITS | slot;
    }

    private static int layer(Integer y) { return y == null ? SURFACE : y + HEIGHT_OFFSET; }
    private static int legacy(int y) { return TerrainMap.depthSlot(y) + 1; }

    private static long pack(int x, int z) { return (long) x << 32 | Integer.toUnsignedLong(z); }
    private static int x(long pos) { return (int) (pos >> 32); }
    private static int z(long pos) { return (int) pos; }
}
