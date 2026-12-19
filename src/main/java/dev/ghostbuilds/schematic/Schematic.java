package dev.ghostbuilds.schematic;

import net.minecraft.block.BlockState;

/** Raw schematic: palette-indexed block grid, index = (y * sz + z) * sx + x. */
public final class Schematic {
    public final String name;
    public final int sx, sy, sz;
    public final short[] data;
    public final BlockState[] palette;

    public Schematic(String name, int sx, int sy, int sz, short[] data, BlockState[] palette) {
        this.name = name; this.sx = sx; this.sy = sy; this.sz = sz; this.data = data; this.palette = palette;
    }
}
