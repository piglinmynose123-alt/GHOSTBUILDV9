package dev.ghostbuilds.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.ghostbuilds.ghost.GhostRenderer;
import net.minecraft.client.render.Camera;
import net.minecraft.client.render.WorldRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Grabs the exact view matrix (incl. view bobbing), culling projection and camera position of each frame.
 * Arguments are captured with @Local so we never have to name types whose package changes between Yarn builds.
 * render(allocator, tickCounter, outline, camera, VIEW, PROJECTION, CULL_PROJECTION, fog, fogColor, sky)
 */
@Mixin(WorldRenderer.class)
public abstract class WorldRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void ghostbuilds$captureCamera(CallbackInfo ci,
                                           @Local(argsOnly = true) Camera camera,
                                           @Local(argsOnly = true, ordinal = 0) Matrix4f viewMatrix,
                                           @Local(argsOnly = true, ordinal = 2) Matrix4f cullProjectionMatrix) {
        GhostRenderer.captureCamera(viewMatrix, cullProjectionMatrix, ((CameraAccessor) camera).ghostbuilds$getPos());
    }
}
