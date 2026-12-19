package dev.ghostbuilds.ghost;

import dev.ghostbuilds.schematic.Schematic;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkSectionPos;

import java.util.ArrayList;
import java.util.List;

/**
 * A schematic placed in the world with rotation/mirror applied. Immutable once built.
 * Owns its own light engine (sky + block light flood fill) so the ghost is lit realistically.
 */
public final class PlacedGhost {
    private static final BlockState AIR = Blocks.AIR.getDefaultState();
    public final int minX, minY, minZ, tx, ty, tz;
    private final short[] data;
    private final BlockState[] palette;
    private final byte[] sky, blk;

    public PlacedGhost(Schematic s, BlockPos origin, int rot, boolean mirror) {
        minX = origin.getX(); minY = origin.getY(); minZ = origin.getZ();
        boolean swap = (rot & 1) == 1;
        tx = swap ? s.sz : s.sx; ty = s.sy; tz = swap ? s.sx : s.sz;
        BlockRotation r = BlockRotation.values()[rot & 3];
        BlockMirror m = mirror ? BlockMirror.LEFT_RIGHT : BlockMirror.NONE;
        palette = new BlockState[s.palette.length];
        for (int i = 0; i < palette.length; i++) palette[i] = s.palette[i].mirror(m).rotate(r);

        data = new short[tx * ty * tz];
        for (int y = 0; y < s.sy; y++)
            for (int z = 0; z < s.sz; z++)
                for (int x = 0; x < s.sx; x++) {
                    int mz = mirror ? s.sz - 1 - z : z, mx = x, nx, nz;
                    switch (rot & 3) {
                        case 0 -> { nx = mx; nz = mz; }
                        case 1 -> { nx = s.sz - 1 - mz; nz = mx; }
                        case 2 -> { nx = s.sx - 1 - mx; nz = s.sz - 1 - mz; }
                        default -> { nx = mz; nz = s.sx - 1 - mx; }
                    }
                    data[(y * tz + nz) * tx + nx] = s.data[(y * s.sz + z) * s.sx + x];
                }
        sky = new byte[data.length];
        blk = new byte[data.length];
        computeLight();
    }

    // ------------------------------------------------------------------ lighting
    private void computeLight() {
        int[] opac = new int[palette.length], lum = new int[palette.length];
        for (int i = 0; i < palette.length; i++) {
            opac[i] = palette[i].getOpacity();
            lum[i] = palette[i].getLuminance();
        }
        IntArrayFIFOQueue qs = new IntArrayFIFOQueue(), qb = new IntArrayFIFOQueue();
        // sky: assume open sky above the build, falls straight down, attenuated by opacity
        for (int z = 0; z < tz; z++)
            for (int x = 0; x < tx; x++) {
                int l = 15;
                for (int y = ty - 1; y >= 0; y--) {
                    int i = (y * tz + z) * tx + x;
                    int o = opac[data[i]];
                    l = o >= 15 ? 0 : Math.max(0, l - o);
                    sky[i] = (byte) l;
                    if (l > 1) qs.enqueue(i);
                }
            }
        for (int i = 0; i < data.length; i++) {
            int e = lum[data[i]];
            if (e > 0) { blk[i] = (byte) e; if (e > 1) qb.enqueue(i); }
        }
        flood(sky, qs, opac);
        flood(blk, qb, opac);
    }

    private void flood(byte[] lvl, IntArrayFIFOQueue q, int[] opac) {
        final int[] dx = {1, -1, 0, 0, 0, 0}, dy = {0, 0, 1, -1, 0, 0}, dz = {0, 0, 0, 0, 1, -1};
        while (!q.isEmpty()) {
            int i = q.dequeueInt();
            int x = i % tx, z = (i / tx) % tz, y = i / (tx * tz), l = lvl[i];
            if (l <= 1) continue;
            for (int d = 0; d < 6; d++) {
                int nx = x + dx[d], ny = y + dy[d], nz = z + dz[d];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= tx || ny >= ty || nz >= tz) continue;
                int ni = (ny * tz + nz) * tx + nx;
                int nl = l - Math.max(1, opac[data[ni]]);
                if (nl > lvl[ni]) { lvl[ni] = (byte) nl; q.enqueue(ni); }
            }
        }
    }

    // ------------------------------------------------------------------ queries
    public boolean contains(int x, int y, int z) {
        return x >= minX && y >= minY && z >= minZ && x < minX + tx && y < minY + ty && z < minZ + tz;
    }
    private int idx(int x, int y, int z) { return ((y - minY) * tz + (z - minZ)) * tx + (x - minX); }
    public BlockState stateAt(int x, int y, int z) { return contains(x, y, z) ? palette[data[idx(x, y, z)]] : AIR; }
    public int skyAt(int x, int y, int z) { return sky[idx(x, y, z)]; }
    public int blockLightAt(int x, int y, int z) { return blk[idx(x, y, z)]; }

    /** World-aligned 16^3 sections that overlap the build (fluid rendering requires world alignment). */
    public List<Long> sectionKeys() {
        List<Long> out = new ArrayList<>();
        for (int sy = minY >> 4; sy <= (minY + ty - 1) >> 4; sy++)
            for (int sz = minZ >> 4; sz <= (minZ + tz - 1) >> 4; sz++)
                for (int sx = minX >> 4; sx <= (minX + tx - 1) >> 4; sx++)
                    out.add(ChunkSectionPos.asLong(sx, sy, sz));
        return out;
    }
}
