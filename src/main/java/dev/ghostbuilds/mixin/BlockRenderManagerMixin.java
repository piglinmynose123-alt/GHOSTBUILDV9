package dev.ghostbuilds.mixin;

import dev.ghostbuilds.ghost.GhostBlockView;
import dev.ghostbuilds.ghost.GhostManager;
import net.minecraft.block.BlockState;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.model.BlockModelPart;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockRenderView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/** Real terrain/blocks inside the ghost are skipped while chunks are meshed, so only the ghost is visible. */
@Mixin(BlockRenderManager.class)
public abstract class BlockRenderManagerMixin {

    @Inject(method = "renderBlock", at = @At("HEAD"), cancellable = true)
    private void ghostbuilds$hideBlock(BlockState state, BlockPos pos, BlockRenderView world, MatrixStack matrices,
                                       VertexConsumer consumer, boolean cull, List<BlockModelPart> parts,
                                       CallbackInfo ci) {
        if (!(world instanceof GhostBlockView) && GhostManager.shouldHide(pos)) ci.cancel();
    }

    @Inject(method = "renderFluid", at = @At("HEAD"), cancellable = true)
    private void ghostbuilds$hideFluid(BlockPos pos, BlockRenderView world, VertexConsumer consumer,
                                       BlockState state, FluidState fluid, CallbackInfo ci) {
        if (!(world instanceof GhostBlockView) && GhostManager.shouldHide(pos)) ci.cancel();
    }
}
