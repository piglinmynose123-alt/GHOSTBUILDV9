package dev.ghostbuilds.schematic;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtSizeTracker;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Supports .litematic (Litematica, multi-region) and .schem (Sponge v2 / v3, WorldEdit). */
public final class SchematicLoader {
    private SchematicLoader() {}

    public static Schematic load(Path file) throws IOException {
        String fn = file.getFileName().toString();
        String lower = fn.toLowerCase(Locale.ROOT);
        NbtCompound root = NbtIo.readCompressed(file, NbtSizeTracker.ofUnlimitedBytes());
        String name = fn.contains(".") ? fn.substring(0, fn.lastIndexOf('.')) : fn;
        if (lower.endsWith(".litematic")) return litematic(name, root);
        if (lower.endsWith(".schem")) return sponge(name, root);
        throw new IOException("Unsupported format: " + fn);
    }

    // ------------------------------------------------------------------ litematic
    private static Schematic litematic(String name, NbtCompound root) throws IOException {
        NbtCompound regions = root.getCompoundOrEmpty("Regions");
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (String key : regions.getKeys()) {
            NbtCompound r = regions.getCompoundOrEmpty(key);
            NbtCompound p = r.getCompoundOrEmpty("Position"), s = r.getCompoundOrEmpty("Size");
            int rx = s.getInt("x", 0), ry = s.getInt("y", 0), rz = s.getInt("z", 0);
            int x0 = p.getInt("x", 0) + (rx < 0 ? rx + 1 : 0);
            int y0 = p.getInt("y", 0) + (ry < 0 ? ry + 1 : 0);
            int z0 = p.getInt("z", 0) + (rz < 0 ? rz + 1 : 0);
            minX = Math.min(minX, x0); minY = Math.min(minY, y0); minZ = Math.min(minZ, z0);
            maxX = Math.max(maxX, x0 + Math.abs(rx) - 1);
            maxY = Math.max(maxY, y0 + Math.abs(ry) - 1);
            maxZ = Math.max(maxZ, z0 + Math.abs(rz) - 1);
        }
        if (minX == Integer.MAX_VALUE) throw new IOException("Empty litematic");
        int sx = maxX - minX + 1, sy = maxY - minY + 1, sz = maxZ - minZ + 1;
        short[] out = new short[Math.multiplyExact(Math.multiplyExact(sx, sy), sz)];

        List<BlockState> palette = new ArrayList<>();
        Map<BlockState, Integer> index = new HashMap<>();
        palette.add(Blocks.AIR.getDefaultState());
        index.put(Blocks.AIR.getDefaultState(), 0);

        for (String key : regions.getKeys()) {
            NbtCompound r = regions.getCompoundOrEmpty(key);
            NbtCompound p = r.getCompoundOrEmpty("Position"), s = r.getCompoundOrEmpty("Size");
            int rx = s.getInt("x", 0), ry = s.getInt("y", 0), rz = s.getInt("z", 0);
            int ax = Math.abs(rx), ay = Math.abs(ry), az = Math.abs(rz);
            int ox = p.getInt("x", 0) + (rx < 0 ? rx + 1 : 0) - minX;
            int oy = p.getInt("y", 0) + (ry < 0 ? ry + 1 : 0) - minY;
            int oz = p.getInt("z", 0) + (rz < 0 ? rz + 1 : 0) - minZ;

            NbtList pal = r.getListOrEmpty("BlockStatePalette");
            int[] map = new int[pal.size()];
            for (int i = 0; i < pal.size(); i++) {
                NbtCompound e = pal.getCompoundOrEmpty(i);
                Map<String, String> props = new HashMap<>();
                NbtCompound pr = e.getCompoundOrEmpty("Properties");
                for (String k : pr.getKeys()) props.put(k, pr.getString(k, ""));
                BlockState st = StateUtil.build(e.getString("Name", "minecraft:air"), props);
                Integer gi = index.get(st);
                if (gi == null) { gi = palette.size(); palette.add(st); index.put(st, gi); }
                map[i] = gi;
            }
            if (palette.size() > Short.MAX_VALUE) throw new IOException("Too many distinct block states");

            long[] arr = r.getLongArray("BlockStates").orElse(new long[0]);
            int bits = Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, pal.size() - 1)));
            long mask = (1L << bits) - 1;
            long total = (long) ax * ay * az;
            for (long i = 0; i < total; i++) {
                long start = i * bits;
                int a = (int) (start >>> 6), off = (int) (start & 63);
                int b = (int) (((i + 1) * bits - 1) >>> 6);
                if (b >= arr.length) break;
                int v = (a == b) ? (int) ((arr[a] >>> off) & mask)
                                 : (int) (((arr[a] >>> off) | (arr[b] << (64 - off))) & mask);
                if (v >= map.length || map[v] == 0) continue;
                int x = (int) (i % ax), z = (int) ((i / ax) % az), y = (int) (i / ((long) ax * az));
                out[((y + oy) * sz + (z + oz)) * sx + (x + ox)] = (short) map[v];
            }
        }
        return new Schematic(name, sx, sy, sz, out, palette.toArray(new BlockState[0]));
    }

    // ------------------------------------------------------------------ sponge .schem
    private static Schematic sponge(String name, NbtCompound root) throws IOException {
        if (root.contains("Schematic")) root = root.getCompoundOrEmpty("Schematic");
        int w = root.getShort("Width", (short) 0) & 0xFFFF;
        int h = root.getShort("Height", (short) 0) & 0xFFFF;
        int l = root.getShort("Length", (short) 0) & 0xFFFF;
        NbtCompound pal; byte[] bytes;
        if (root.contains("Blocks")) { // v3
            NbtCompound b = root.getCompoundOrEmpty("Blocks");
            pal = b.getCompoundOrEmpty("Palette");
            bytes = b.getByteArray("Data").orElse(new byte[0]);
        } else {                        // v2
            pal = root.getCompoundOrEmpty("Palette");
            bytes = root.getByteArray("BlockData").orElse(new byte[0]);
        }
        int max = 0;
        for (String k : pal.getKeys()) max = Math.max(max, pal.getInt(k, 0));
        BlockState[] palette = new BlockState[max + 1];
        Arrays.fill(palette, Blocks.AIR.getDefaultState());
        for (String k : pal.getKeys()) palette[pal.getInt(k, 0)] = StateUtil.parse(k);

        short[] out = new short[w * h * l];
        int pos = 0;
        for (int i = 0; i < out.length && pos < bytes.length; i++) {
            int val = 0, shift = 0;
            while (pos < bytes.length) {
                int b = bytes[pos++];
                val |= (b & 0x7F) << shift;
                if ((b & 0x80) == 0) break;
                shift += 7;
            }
            out[i] = (short) val;
        }
        return new Schematic(name, w, h, l, out, palette);
    }
}
