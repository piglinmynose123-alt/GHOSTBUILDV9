package dev.ghostbuilds.ghost;

import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockRenderView;
import net.minecraft.world.LightType;
import net.minecraft.world.biome.ColorResolver;
import net.minecraft.world.chunk.light.LightingProvider;

/**
 * A fake world that answers with the ghost's blocks at REAL world coordinates.
 * Because connected-texture / clear-glass mods only ever ask the BlockRenderView about neighbours,
 * they connect glass etc. inside the ghost exactly as if it were really built.
 */
public final class GhostBlockView implements BlockRenderView {
    private final PlacedGhost g;
    private final ClientWorld world;

    public GhostBlockView(PlacedGhost g, ClientWorld world) { this.g = g; this.world = world; }

    @Override public BlockState getBlockState(BlockPos p) { return g.stateAt(p.getX(), p.getY(), p.getZ()); }
    @Override public FluidState getFluidState(BlockPos p) { return getBlockState(p).getFluidState(); }
    @Override public BlockEntity getBlockEntity(BlockPos p) { return null; }
    @Override public int getHeight() { return world.getHeight(); }
    @Override public int getBottomY() { return world.getBottomY(); }
    @Override public float getBrightness(Direction d, boolean shaded) { return world.getBrightness(d, shaded); }
    @Override public LightingProvider getLightingProvider() { return world.getLightingProvider(); }
    @Override public int getColor(BlockPos p, ColorResolver r) { return world.getColor(p, r); } // biome tints

    @Override
    public int getLightLevel(LightType type, BlockPos p) {
        int x = p.getX(), y = p.getY(), z = p.getZ();
        if (g.contains(x, y, z)) return type == LightType.SKY ? g.skyAt(x, y, z) : g.blockLightAt(x, y, z);
        if (type == LightType.SKY && y >= g.minY + g.ty
                && x >= g.minX && x < g.minX + g.tx && z >= g.minZ && z < g.minZ + g.tz) return 15;
        return world.getLightLevel(type, p);
    }
}
