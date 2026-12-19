package dev.ghostbuilds;

import dev.ghostbuilds.ghost.GhostManager;
import dev.ghostbuilds.ghost.GhostRenderer;
import dev.ghostbuilds.gui.GhostScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

public class GhostBuildsClient implements ClientModInitializer {
    private static KeyBinding openKey, toggleKey;

    @Override
    public void onInitializeClient() {
        openKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ghostbuilds.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_G, KeyBinding.Category.MISC));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.ghostbuilds.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_H, KeyBinding.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openKey.wasPressed()) mc.setScreen(new GhostScreen());
            while (toggleKey.wasPressed()) GhostManager.setVisible(!GhostManager.visible);
            GhostManager.tick(mc);
        });

        WorldRenderEvents.END_MAIN.register(ctx -> GhostRenderer.render());

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> GhostManager.clear());
    }
}
