package ru.wexsense.client.map;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import ru.wexsense.client.config.ConfigStore;

final class ChunkPreviewCache {
    private static final int RAW = 0x57585601, PALETTE = 0x57585602, SPARSE = 0x57585603;
    private static final int PALETTE_LIMIT = 256;
    private static final int AIR = 0, SOLID_LAYER = 1, MASKED_LAYER = 2;

    private ChunkPreviewCache() { }

    static ChunkPreview.Volume read(Path directory, int x, int z) {
        try {
            if (!TileCache.ordinaryDirectory(TileCache.attributes(directory))) return null;
            try (var file = Files.newInputStream(file(directory, x, z), LinkOption.NOFOLLOW_LINKS);
                 var input = new DataInputStream(new BufferedInputStream(new GZIPInputStream(file)))) {
                int magic = input.readInt();
                if (magic != RAW && magic != PALETTE && magic != SPARSE) return null;
                int y = input.readInt(), height = input.readInt();
                if (height < 0 || height > ChunkPreview.MAX_HEIGHT || y < -ChunkPreview.MAX_HEIGHT
                        || (long) y + height > ChunkPreview.MAX_HEIGHT) return null;
                int[] colors = new int[height * ChunkPreview.CHUNK_LAYER];
                if (magic == RAW) {
                    for (int i = 0; i < colors.length; i++) colors[i] = input.readInt();
                } else {
                    int size = input.readUnsignedShort();
                    if (size < 1 || size > PALETTE_LIMIT) return null;
                    int[] palette = new int[size];
                    for (int i = 0; i < size; i++) palette[i] = input.readInt();
                    if (!(magic == SPARSE ? readSparse(input, palette, colors, height) : readRuns(input, palette, colors, height))) return null;
                }
                if (input.read() != -1) return null;
                return new ChunkPreview.Volume(y, colors, false);
            }
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }

    static void write(Path directory, int x, int z, ChunkPreview.Volume volume) throws IOException {
        if (!TileCache.ordinaryDirectory(TileCache.attributes(directory))) throw new IOException("Invalid world map cache directory");
        byte[] bytes = encode(volume, null, RAW);
        Palette palette = Palette.of(volume.colors());
        if (palette != null) {
            byte[] runs = encode(volume, palette, PALETTE);
            if (runs.length < bytes.length) bytes = runs;
            if (palette.air >= 0) {
                byte[] sparse = encode(volume, palette, SPARSE);
                if (sparse.length < bytes.length) bytes = sparse;
            }
        }
        Path temp = Files.createTempFile(directory, "volume-", ".tmp");
        try {
            Files.write(temp, bytes);
            ConfigStore.replace(temp, file(directory, x, z));
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static byte[] encode(ChunkPreview.Volume volume, Palette palette, int format) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(bytes)))) {
            output.writeInt(format);
            output.writeInt(volume.minY());
            output.writeInt(volume.height());
            if (palette == null) {
                for (int color : volume.colors()) output.writeInt(color);
            } else {
                output.writeShort(palette.size);
                for (int i = 0; i < palette.size; i++) output.writeInt(palette.colors[i]);
                if (format == SPARSE) writeSparse(output, palette, volume.height());
                else writeRuns(output, palette, volume.height());
            }
        }
        return bytes.toByteArray();
    }

    private static void writeRuns(DataOutputStream output, Palette palette, int height) throws IOException {
        int stride = ChunkPreview.CHUNK_LAYER;
        for (int column = 0; column < stride; column++) {
            for (int y = 0; y < height;) {
                int start = y;
                byte color = palette.indices[y++ * stride + column];
                while (y < height && palette.indices[y * stride + column] == color) y++;
                int run = y - start;
                output.writeByte(color);
                output.writeByte(run < 128 ? run : (run & 127) | 128);
                if (run >= 128) output.writeByte(run >>> 7);
            }
        }
    }

    private static boolean readRuns(DataInputStream input, int[] palette, int[] colors, int height) throws IOException {
        int stride = ChunkPreview.CHUNK_LAYER;
        for (int column = 0; column < stride; column++) {
            for (int y = 0; y < height;) {
                int index = input.readUnsignedByte();
                int run = input.readUnsignedByte();
                if (run >= 128) run = (run & 127) | (input.readUnsignedByte() << 7);
                if (index >= palette.length || run == 0 || run > height - y) return false;
                for (int end = y + run; y < end; y++) colors[y * stride + column] = palette[index];
            }
        }
        return true;
    }

    private static void writeSparse(DataOutputStream output, Palette palette, int height) throws IOException {
        int stride = ChunkPreview.CHUNK_LAYER;
        byte[] mask = new byte[stride / 8];
        for (int y = 0; y < height; y++) {
            int offset = y * stride, occupied = 0;
            Arrays.fill(mask, (byte) 0);
            for (int i = 0; i < stride; i++) if (Byte.toUnsignedInt(palette.indices[offset + i]) != palette.air) {
                mask[i >>> 3] |= (byte) (1 << (i & 7));
                occupied++;
            }
            if (occupied == 0) output.writeByte(AIR);
            else if (occupied == stride) {
                output.writeByte(SOLID_LAYER);
                output.write(palette.indices, offset, stride);
            } else {
                output.writeByte(MASKED_LAYER);
                output.write(mask);
                for (int i = 0; i < stride; i++) {
                    if ((mask[i >>> 3] & 1 << (i & 7)) != 0) output.writeByte(palette.indices[offset + i]);
                }
            }
        }
    }

    private static boolean readSparse(DataInputStream input, int[] palette, int[] colors, int height) throws IOException {
        int stride = ChunkPreview.CHUNK_LAYER;
        byte[] mask = new byte[stride / 8];
        for (int y = 0; y < height; y++) {
            int kind = input.readUnsignedByte();
            if (kind == AIR) continue;
            if (kind == MASKED_LAYER) input.readFully(mask);
            else if (kind != SOLID_LAYER) return false;
            for (int i = 0; i < stride; i++) {
                if (kind == MASKED_LAYER && (mask[i >>> 3] & 1 << (i & 7)) == 0) continue;
                int color = input.readUnsignedByte();
                if (color >= palette.length) return false;
                colors[y * stride + i] = palette[color];
            }
        }
        return true;
    }

    private record Palette(int[] colors, byte[] indices, int size, int air) {
        static Palette of(int[] voxels) {
            if (voxels.length == 0) return null;
            var ids = new Int2IntOpenHashMap();
            ids.defaultReturnValue(-1);
            int[] colors = new int[PALETTE_LIMIT];
            byte[] indices = new byte[voxels.length];
            for (int i = 0; i < voxels.length; i++) {
                int color = voxels[i], index = ids.get(color);
                if (index == -1) {
                    index = ids.size();
                    if (index == PALETTE_LIMIT) return null;
                    ids.put(color, index);
                    colors[index] = color;
                }
                indices[i] = (byte) index;
            }
            return new Palette(colors, indices, ids.size(), ids.get(0));
        }
    }

    private static Path file(Path directory, int x, int z) { return directory.resolve(x + "_" + z + ".vox"); }
}
