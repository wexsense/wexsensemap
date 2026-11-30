package ru.wexsense.client.map;

import com.mojang.logging.LogUtils;
import ru.wexsense.client.config.ConfigStore;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Properties;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

final class TileCache {
    private static final Logger LOGGER = LogUtils.getLogger();
    // Version the encodings independently so changing cave colors leaves surface tiles valid.
    private static final int SURFACE_MAGIC = 0x57584d10, DEPTH_MAGIC = 0x57584d11;
    private static final int SURFACE_ATLAS_MAGIC = 0x57584d12, DEPTH_ATLAS_MAGIC = 0x57584d13;
    private static final int OLD_SURFACE_MAGIC = 0x57584d0a, OLD_DEPTH_MAGIC = 0x57584d0e;
    private static final int OLD_SURFACE_ATLAS_MAGIC = 0x57584d0c, OLD_DEPTH_ATLAS_MAGIC = 0x57584d0f;
    private static final int LEGACY_DEPTH_MAGIC = 0x57584d0b, LEGACY_DEPTH_ATLAS_MAGIC = 0x57584d0d;
    private static final int OLD_VOID_COLOR = 0xff141b27;
    private static final int HEADER_BYTES = Integer.BYTES + Long.BYTES;
    private static final int TILE_BYTES = TerrainMap.TILE_PIXELS * Integer.BYTES;
    private static final int MAX_BIOME_BYTES = 256;
    private static final int MAX_FILE_BYTES = HEADER_BYTES + Integer.BYTES + Short.BYTES + MAX_BIOME_BYTES + TILE_BYTES;
    static final int UNKNOWN_Y = Integer.MIN_VALUE;
    private static final String IDENTITY_FILE = "map.properties";
    private final Path root;
    private final HashSet<Path> identified = new HashSet<>();
    private boolean warned;

    TileCache(Path root) {
        this.root = root;
    }

    Path directory(String world, String dimension) {
        return root.resolve(dimension.replaceAll("[^a-z0-9_-]", "_") + "-" + digest(world + "\n" + dimension));
    }

    int[] loadOrEncode(Path directory, int x, int z, int[] raw, int[] colors, boolean depth, int y) {
        return loadOrEncode(directory, x, z, raw, colors, depth, y, UNKNOWN_Y, null);
    }

    int[] loadOrEncode(Path directory, int x, int z, int[] raw, int[] colors, boolean depth, int y,
                       int sampleY, String biome) {
        return encodeTile(directory, x, z, raw, colors, depth, y, sampleY, biome).pixels();
    }

    record EncodedTile(int[] pixels, boolean onDisk) { }

    EncodedTile encodeTile(Path directory, int x, int z, int[] raw, int[] colors, boolean depth, int y,
                           int sampleY, String biome) {
        if (directory == null) return new EncodedTile(TerrainMap.encode(raw, colors, depth), false);
        boolean atlas = sampleY != UNKNOWN_Y;
        Path file = file(directory, x, z, depth, y, atlas);
        int magic = atlas ? (depth ? DEPTH_ATLAS_MAGIC : SURFACE_ATLAS_MAGIC) : (depth ? DEPTH_MAGIC : SURFACE_MAGIC);
        long hash = 0xcbf29ce484222325L;
        for (int value : raw) hash = (hash ^ value) * 0x100000001b3L;
        for (int color : colors) hash = (hash ^ color) * 0x100000001b3L;
        if (atlas) {
            hash = (hash ^ sampleY) * 0x100000001b3L;
            if (biome != null) for (int i = 0; i < biome.length(); i++) hash = (hash ^ biome.charAt(i)) * 0x100000001b3L;
        }
        int[] encoded = null;
        boolean onDisk = false;
        try {
            SavedTile saved = read(file, depth, magic, hash, false);
            encoded = saved == null ? null : saved.pixels();
            if (encoded == null) {
                encoded = TerrainMap.encode(raw, colors, depth);
                Files.createDirectories(directory);
                ByteBuffer payload = ByteBuffer.allocate(TILE_BYTES);
                payload.asIntBuffer().put(encoded);
                ByteBuffer bytes = ByteBuffer.allocate(MAX_FILE_BYTES).putInt(magic).putLong(hash);
                if (atlas) {
                    byte[] name = biome == null ? new byte[0] : biome.getBytes(StandardCharsets.UTF_8);
                    if (name.length > MAX_BIOME_BYTES) name = new byte[0];
                    bytes.putInt(sampleY).putShort((short) name.length).put(name);
                }
                int header = bytes.position();
                Deflater deflater = new Deflater();
                try {
                    deflater.setInput(payload.array());
                    deflater.finish();
                    int size = deflater.deflate(bytes.array(), header, TILE_BYTES);
                    // Full-length payloads are raw; short payloads are zlib streams.
                    if (!deflater.finished() || size == TILE_BYTES) bytes.put(payload);
                    else bytes.position(header + size);
                } finally {
                    deflater.end();
                }
                Path temp = Files.createTempFile(directory, "tile-", ".tmp");
                try {
                    try (var output = Files.newOutputStream(temp)) {
                        output.write(bytes.array(), 0, bytes.position());
                    }
                    ConfigStore.replace(temp, file);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            onDisk = true;
        } catch (IOException | SecurityException e) {
            if (!warned) {
                LOGGER.warn("WexSense terrain cache I/O failed; continuing with in-memory tiles", e);
                warned = true;
            }
        }
        return new EncodedTile(encoded != null ? encoded : TerrainMap.encode(raw, colors, depth), onDisk);
    }

    void clear() throws IOException {
        identified.clear();
        BasicFileAttributes rootAttributes;
        try {
            rootAttributes = attributes(root);
        } catch (NoSuchFileException ignored) {
            return;
        }
        if (!ordinaryDirectory(rootAttributes)) throw new IOException("Map cache root is not an ordinary directory");
        // The cache schema is only two levels deep. Skip both symbolic links and Windows
        // junctions (isOther), rather than traversing into files outside the cache.
        try (var directories = Files.newDirectoryStream(root)) {
            for (Path directory : directories) {
                var directoryAttributes = attributes(directory);
                if (ordinaryDirectory(directoryAttributes)) {
                    try (var files = Files.newDirectoryStream(directory)) {
                        for (Path file : files) {
                            var fileAttributes = attributes(file);
                            if (!fileAttributes.isRegularFile()) throw new IOException("Unexpected map cache entry: " + file);
                            Files.deleteIfExists(file);
                        }
                    }
                } else if (!directoryAttributes.isRegularFile()) {
                    throw new IOException("Unexpected map cache entry: " + directory);
                }
                Files.deleteIfExists(directory);
            }
        } catch (java.nio.file.DirectoryIteratorException error) {
            throw error.getCause();
        }
        Files.deleteIfExists(root);
    }

    long sizeOnDisk() throws IOException {
        BasicFileAttributes info;
        try {
            info = attributes(root);
        } catch (NoSuchFileException ignored) {
            return 0;
        }
        if (!ordinaryDirectory(info)) throw new IOException("Invalid terrain cache root");
        long total = 0;
        try (var directories = Files.newDirectoryStream(root)) {
            for (Path directory : directories) {
                try {
                    var world = attributes(directory);
                    if (world.isRegularFile() && !directory.getFileName().toString().endsWith(".tmp")) total += world.size();
                    if (!ordinaryDirectory(world)) continue;
                    try (var files = Files.newDirectoryStream(directory)) {
                        for (Path file : files) {
                            if (file.getFileName().toString().endsWith(".tmp")) continue;
                            try {
                                var entry = attributes(file);
                                if (entry.isRegularFile()) total += entry.size();
                            } catch (NoSuchFileException ignored) { }
                        }
                    }
                } catch (NoSuchFileException ignored) { }
            }
        } catch (java.nio.file.DirectoryIteratorException error) {
            throw error.getCause();
        }
        return total;
    }

    static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    static boolean ordinaryDirectory(BasicFileAttributes attributes) {
        return attributes.isDirectory() && !attributes.isOther() && !attributes.isSymbolicLink();
    }

    record SavedTile(int[] pixels, int y, String biome) { }

    SavedTile readSaved(Path directory, int x, int z, boolean depth, int y) {
        try {
            SavedTile exact = read(file(directory, x, z, depth, y, true), depth, 0, 0, true);
            if (!depth || exact != null && exact.y == y) return exact;
            SavedTile legacy = read(file(directory, x, z, true, y, false), true, 0, 0, true);
            return legacy != null && legacy.y == y ? legacy : null;
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    private static Path file(Path directory, int x, int z, boolean depth, int y, boolean exact) {
        String layer = !depth ? "" : exact ? ".y" + y : ".slice-" + TerrainMap.depthSlot(y);
        return directory.resolve(x + "_" + z + layer + ".bin");
    }

    private static SavedTile read(Path file, boolean depth, int expectedMagic, long hash, boolean browsing) throws IOException {
        byte[] data;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            data = input.readNBytes(MAX_FILE_BYTES + 1);
        } catch (NoSuchFileException ignored) {
            return null;
        }
        if (data.length <= HEADER_BYTES || data.length > MAX_FILE_BYTES) return null;
        ByteBuffer bytes = ByteBuffer.wrap(data);
        int magic = bytes.getInt();
        long savedHash = bytes.getLong();
        int atlasMagic = depth ? DEPTH_ATLAS_MAGIC : SURFACE_ATLAS_MAGIC;
        int basicMagic = depth ? DEPTH_MAGIC : SURFACE_MAGIC;
        boolean oldAtlas = magic == (depth ? OLD_DEPTH_ATLAS_MAGIC : OLD_SURFACE_ATLAS_MAGIC);
        boolean oldBasic = magic == (depth ? OLD_DEPTH_MAGIC : OLD_SURFACE_MAGIC);
        boolean atlas = magic == atlasMagic || oldAtlas || depth && magic == LEGACY_DEPTH_ATLAS_MAGIC;
        boolean basic = magic == basicMagic || oldBasic || depth && magic == LEGACY_DEPTH_MAGIC;
        if (browsing ? !atlas && !basic : savedHash != hash
                || !(magic == expectedMagic || oldAtlas && expectedMagic == atlasMagic || oldBasic && expectedMagic == basicMagic)) return null;
        boolean oldPalette = magic != atlasMagic && magic != basicMagic;
        int y = UNKNOWN_Y;
        String biome = null;
        if (atlas) {
            if (bytes.remaining() < Integer.BYTES + Short.BYTES) return null;
            y = bytes.getInt();
            int length = Short.toUnsignedInt(bytes.getShort());
            if (length > MAX_BIOME_BYTES || length >= bytes.remaining()) return null;
            if (length != 0) biome = new String(data, bytes.position(), length, StandardCharsets.UTF_8);
            bytes.position(bytes.position() + length);
        }
        if (bytes.remaining() > TILE_BYTES) return null;
        int[] pixels = new int[TerrainMap.TILE_PIXELS];
        if (bytes.remaining() == TILE_BYTES) {
            bytes.asIntBuffer().get(pixels);
            return savedTile(pixels, y, biome, oldPalette);
        }
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(data, bytes.position(), bytes.remaining());
            byte[] payload = new byte[TILE_BYTES];
            int size = inflater.inflate(payload);
            if (size != TILE_BYTES || !inflater.finished() || inflater.getRemaining() != 0) return null;
            ByteBuffer.wrap(payload).asIntBuffer().get(pixels);
            return savedTile(pixels, y, biome, oldPalette);
        } catch (DataFormatException ignored) {
            return null;
        } finally {
            inflater.end();
        }
    }

    private static SavedTile savedTile(int[] pixels, int y, String biome, boolean oldPalette) {
        // Already explored empty columns use either the old tint or a transparent pixel in legacy tiles.
        for (int i = 0; i < pixels.length; i++) {
            if (pixels[i] == 0 || oldPalette && pixels[i] == OLD_VOID_COLOR) pixels[i] = TerrainMap.VOID_COLOR;
        }
        return new SavedTile(pixels, y, biome);
    }

    void identify(Path directory, String world, String dimension, String label) {
        if (directory == null || !identified.add(directory)) return;
        var info = new Properties();
        info.setProperty("world", world);
        info.setProperty("dimension", dimension);
        info.setProperty("label", label);
        try {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "identity-", ".tmp");
            try {
                try (var writer = Files.newBufferedWriter(temp)) { info.store(writer, null); }
                ConfigStore.replace(temp, directory.resolve(IDENTITY_FILE));
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | SecurityException e) {
            identified.remove(directory);
        }
    }

    Properties identity(Path directory) {
        var info = new Properties();
        try (var input = Files.newInputStream(directory.resolve(IDENTITY_FILE), LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(8193);
            if (bytes.length > 8192) return new Properties();
            try (var reader = new InputStreamReader(new java.io.ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
                info.load(reader);
            }
        } catch (IOException | IllegalArgumentException | SecurityException ignored) {
            return new Properties();
        }
        return info;
    }

    private static String digest(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }
}
