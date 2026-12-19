package dev.ghostbuilds.ghost;

import dev.ghostbuilds.schematic.Schematic;
import dev.ghostbuilds.schematic.SchematicLoader;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Stream;

/** State + API used by the GUI. Everything here is client-only and never touches the server. */
public final class GhostManager {
    public enum HideMode { BOX, SOLID, OFF }

    public static volatile boolean visible = true;
    public static volatile float opacity = 0.85f;
    public static volatile HideMode hideMode = HideMode.BOX;
    public static int step = 1;

    private static Schematic schematic;
    private static BlockPos origin = BlockPos.ORIGIN;
    private static int rot;
    private static boolean mirror;
    private static volatile PlacedGhost hideGhost;
    private static boolean dirty, dirtyAnimate;
    private static long lastChange;

    private GhostManager() {}

    // ------------------------------------------------------------------ files
    public static List<Path> listFiles() {
        List<Path> out = new ArrayList<>();
        Path game = FabricLoader.getInstance().getGameDir();
        Path cfg = game.resolve("config").resolve("ghostbuilds");
        try { Files.createDirectories(cfg); } catch (IOException ignored) {}
        for (Path dir : new Path[]{cfg, game.resolve("schematics")}) {
            if (!Files.isDirectory(dir)) continue;
            try (Stream<Path> s = Files.walk(dir, 3)) {
                s.filter(p -> {
                    String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
                    return n.endsWith(".litematic") || n.endsWith(".schem");
                }).forEach(out::add);
            } catch (IOException ignored) {}
        }
        out.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        return out;
    }

    public static void loadFile(Path p) {
        MinecraftClient mc = MinecraftClient.getInstance();
        msg("Loading " + p.getFileName() + " ...");
        CompletableFuture.supplyAsync(() -> {
            try { return SchematicLoader.load(p); } catch (Exception e) { throw new CompletionException(e); }
        }, GhostRenderer.POOL).whenComplete((s, err) -> mc.execute(() -> {
            if (err != null) { msg("Failed to load: " + (err.getCause() != null ? err.getCause() : err).getMessage()); return; }
            schematic = s; rot = 0; mirror = false;
            centerOn(mc.player != null ? mc.player.getBlockPos() : BlockPos.ORIGIN);
            refresh(true);
            msg("Loaded " + s.name + " (" + s.sx + "x" + s.sy + "x" + s.sz + ")");
        }));
    }

    // ------------------------------------------------------------------ transform
    private static int w() { return (rot & 1) == 1 ? schematic.sz : schematic.sx; }
    private static int d() { return (rot & 1) == 1 ? schematic.sx : schematic.sz; }

    private static void centerOn(BlockPos p) { origin = p.add(-w() / 2, 0, -d() / 2); }

    public static void toPlayer() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (schematic == null || mc.player == null) return;
        centerOn(mc.player.getBlockPos()); changed(false);
    }

    public static void toCrosshair() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (schematic == null) return;
        HitResult h = mc.crosshairTarget;
        if (h instanceof BlockHitResult b && h.getType() == HitResult.Type.BLOCK) {
            centerOn(b.getBlockPos().offset(b.getSide())); changed(false);
        } else msg("Not looking at a block");
    }

    public static void move(int dx, int dy, int dz) {
        if (schematic == null) return;
        origin = origin.add(dx, dy, dz); changed(false);
    }

    public static void rotate() {
        if (schematic == null) return;
        int ow = w(), od = d();
        rot = (rot + 1) & 3;
        origin = origin.add((ow - w()) / 2, 0, (od - d()) / 2);
        changed(true);
    }

    public static void mirror() { if (schematic != null) { mirror = !mirror; changed(true); } }

    private static void changed(boolean animate) {
        dirty = true; dirtyAnimate |= animate; lastChange = System.nanoTime();
    }

    private static void refresh(boolean animate) {
        if (schematic != null) GhostRenderer.start(schematic, origin, rot, mirror, animate);
    }

    public static void tick(MinecraftClient mc) {
        if (dirty && System.nanoTime() - lastChange > 150_000_000L) { // debounce while clicking nudge buttons
            dirty = false;
            boolean a = dirtyAnimate; dirtyAnimate = false;
            refresh(a);
        }
    }

    public static void clear() {
        schematic = null;
        PlacedGhost old = hideGhost; hideGhost = null;
        GhostRenderer.clear();
        rerenderReal(old);
    }

    public static void setVisible(boolean v) {
        visible = v; rerenderReal(hideGhost);
    }

    public static void setHideMode(HideMode m) { hideMode = m; rerenderReal(hideGhost); }

    public static String status() {
        if (schematic == null) return "No schematic loaded";
        return schematic.name + "  " + w() + "x" + schematic.sy + "x" + d()
                + "  at " + origin.getX() + " " + origin.getY() + " " + origin.getZ();
    }

    // ------------------------------------------------------------------ hiding of real blocks
    public static boolean shouldHide(BlockPos p) {
        PlacedGhost g = hideGhost;
        if (g == null || !visible || hideMode == HideMode.OFF) return false;
        int x = p.getX(), y = p.getY(), z = p.getZ();
        if (!g.contains(x, y, z)) return false;
        return hideMode == HideMode.BOX || !g.stateAt(x, y, z).isAir();
    }

    static void setHide(PlacedGhost g) { PlacedGhost old = hideGhost; hideGhost = g; rerenderReal(old); rerenderReal(g); }
    static void onSwap(PlacedGhost old, PlacedGhost now) { hideGhost = now; rerenderReal(old); rerenderReal(now); }

    /** Make vanilla re-mesh the real chunk sections under the ghost so the hide-mixin takes effect. */
    private static void rerenderReal(PlacedGhost g) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (g == null || mc.world == null) return;
        int minSy = Math.max(g.minY >> 4, mc.world.getBottomY() >> 4);
        int maxSy = Math.min((g.minY + g.ty - 1) >> 4, (mc.world.getTopYInclusive()) >> 4);
        for (int sx = g.minX >> 4; sx <= (g.minX + g.tx - 1) >> 4; sx++)
            for (int sz = g.minZ >> 4; sz <= (g.minZ + g.tz - 1) >> 4; sz++)
                for (int sy = minSy; sy <= maxSy; sy++)
                    mc.worldRenderer.scheduleChunkRender(sx, sy, sz);
    }

    private static void msg(String s) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal("[GhostBuilds] " + s), true);
    }
}
