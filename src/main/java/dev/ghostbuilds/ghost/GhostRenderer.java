package dev.ghostbuilds.ghost;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.ghostbuilds.schematic.Schematic;
import net.minecraft.block.BlockState;
import net.minecraft.block.BlockRenderType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.Framebuffer;
import net.minecraft.client.gl.GpuSampler;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.*;
import net.minecraft.client.render.block.BlockRenderManager;
import net.minecraft.client.render.model.BlockModelPart;
import net.minecraft.client.render.model.BlockStateModel;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.client.util.BufferAllocator;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.fluid.FluidState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.random.Random;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.*;

/**
 * Meshing + GPU drawing of ghost builds.
 *
 * Performance design:
 *  - the build is split into world-aligned 16^3 sections, meshed on worker threads using vanilla's own
 *    BlockRenderManager (so every model mod, connected glass, biome tints etc. work);
 *  - meshes are uploaded ONCE into static GPU vertex buffers (time-budgeted per frame, no hitches);
 *  - per frame cost is only frustum/distance culling + one draw per visible section;
 *  - moving/rotating builds a new "generation" in the background; the old one keeps rendering (shifted)
 *    until the new one is complete, then they swap atomically.
 */
public final class GhostRenderer {
    public static final ExecutorService POOL = Executors.newFixedThreadPool(
            Math.max(2, Runtime.getRuntime().availableProcessors() / 2), r -> {
                Thread t = new Thread(r, "GhostBuilds-worker");
                t.setDaemon(true);
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    private static final long ANIM_NS = 900_000_000L;       // per-section reveal duration
    private static final ConcurrentLinkedQueue<Done> DONE = new ConcurrentLinkedQueue<>();
    private static Generation active, building;

    // ------------------------------------------------------------------ data
    private record Done(Generation gen, long key, ByteBuffer[] verts, int[] idx) {}

    private static final class Section {
        final long key;
        final GpuBuffer[] vbo = new GpuBuffer[3];
        final int[] idx = new int[3];
        long animStart;
        Section(long key) { this.key = key; }
        void close() { for (GpuBuffer b : vbo) if (b != null) b.close(); }
    }

    private static final class Generation {
        final BlockPos origin; final boolean animate; boolean progressive;
        volatile PlacedGhost ghost; volatile boolean cancelled; volatile int total = -1;
        int uploaded; double cx, cy, cz;
        long start = System.nanoTime();
        final Map<Long, Section> sections = new HashMap<>();
        Generation(BlockPos o, boolean a) { origin = o; animate = a; }
        void close() { cancelled = true; for (Section s : sections.values()) s.close(); sections.clear(); }
    }

    // ------------------------------------------------------------------ control
    public static void start(Schematic s, BlockPos origin, int rot, boolean mirror, boolean animate) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientWorld world = mc.world;
        if (world == null) return;
        BlockRenderManager brm = mc.getBlockRenderManager();
        if (building != null) { building.close(); building = null; }
        Generation gen = new Generation(origin, animate);
        gen.progressive = active == null;
        building = gen;
        POOL.execute(() -> {
            PlacedGhost g;
            try { g = new PlacedGhost(s, origin, rot, mirror); }
            catch (Throwable t) { t.printStackTrace(); gen.total = 0; return; }
            if (gen.cancelled) return;
            gen.cx = g.minX + g.tx / 2.0; gen.cy = g.minY + g.ty / 2.0; gen.cz = g.minZ + g.tz / 2.0;
            gen.ghost = g;
            mc.execute(() -> { if (!gen.cancelled && active == null) GhostManager.setHide(g); });
            List<Long> keys = g.sectionKeys();
            gen.total = keys.size();
            for (long k : keys) POOL.execute(() -> mesh(gen, g, world, brm, k));
        });
    }

    public static void clear() {
        if (building != null) { building.close(); building = null; }
        if (active != null) { active.close(); active = null; }
        DONE.clear();
    }

    // ------------------------------------------------------------------ meshing (worker threads)
    private static int layerIndex(BlockRenderLayer l) {
        if (l.isTranslucent()) return 2;
        return l.getName().toLowerCase(Locale.ROOT).contains("cutout") ? 1 : 0;
    }

    private static int layerOf(BlockState s) { return layerIndex(BlockRenderLayers.getBlockLayer(s)); }

    private static void mesh(Generation gen, PlacedGhost g, ClientWorld world, BlockRenderManager brm, long key) {
        ByteBuffer[] out = new ByteBuffer[3];
        int[] idx = new int[3];
        if (gen.cancelled) { DONE.add(new Done(gen, key, out, idx)); return; }
        GhostBlockView view = new GhostBlockView(g, world);
        BufferAllocator[] al = new BufferAllocator[3];
        BufferBuilder[] bb = new BufferBuilder[3];
        MatrixStack ms = new MatrixStack();
        Random rnd = Random.create();
        BlockPos.Mutable pos = new BlockPos.Mutable();
        int sx = ChunkSectionPos.unpackX(key), sy = ChunkSectionPos.unpackY(key), sz = ChunkSectionPos.unpackZ(key);
        int x0 = Math.max(sx << 4, g.minX), x1 = Math.min((sx << 4) + 15, g.minX + g.tx - 1);
        int y0 = Math.max(sy << 4, g.minY), y1 = Math.min((sy << 4) + 15, g.minY + g.ty - 1);
        int z0 = Math.max(sz << 4, g.minZ), z1 = Math.min((sz << 4) + 15, g.minZ + g.tz - 1);
        try {
            for (int y = y0; y <= y1; y++)
                for (int z = z0; z <= z1; z++)
                    for (int x = x0; x <= x1; x++) {
                        BlockState st = g.stateAt(x, y, z);
                        if (st.isAir()) continue;
                        pos.set(x, y, z);
                        try {
                            FluidState fs = st.getFluidState();
                            if (!fs.isEmpty()) {
                                int l = layerIndex(BlockRenderLayers.getFluidLayer(fs));
                                brm.renderFluid(pos, view, builder(l, al, bb), st, fs);
                            }
                            if (st.getRenderType() != BlockRenderType.MODEL) continue;
                            BlockStateModel model = brm.getModel(st);
                            rnd.setSeed(st.getRenderingSeed(pos));
                            List<BlockModelPart> parts = model.getParts(rnd);
                            ms.push();
                            ms.translate(x & 15, y & 15, z & 15);
                            brm.renderBlock(st, pos, view, ms, builder(layerOf(st), al, bb), true, parts);
                            ms.pop();
                        } catch (Throwable t) { /* a broken model from another mod must not kill the build */ }
                    }
            for (int l = 0; l < 3; l++) {
                if (bb[l] == null) continue;
                try (BuiltBuffer b = bb[l].endNullable()) {
                    if (b == null) continue;
                    ByteBuffer src = b.getBuffer();
                    ByteBuffer c = ByteBuffer.allocateDirect(src.remaining()).order(ByteOrder.nativeOrder());
                    c.put(src); c.flip();
                    out[l] = c;
                    idx[l] = b.getDrawParameters().vertexCount() / 4 * 6;
                }
            }
        } finally {
            for (BufferAllocator a : al) if (a != null) a.close();
        }
        DONE.add(new Done(gen, key, out, idx));
    }

    private static BufferBuilder builder(int l, BufferAllocator[] al, BufferBuilder[] bb) {
        if (bb[l] == null) {
            al[l] = new BufferAllocator(262144);
            bb[l] = new BufferBuilder(al[l], VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_COLOR_TEXTURE_LIGHT_NORMAL);
        }
        return bb[l];
    }

    // ------------------------------------------------------------------ main-thread upload
    private static long delayNs(Generation g, long key) {
        double cx = (ChunkSectionPos.unpackX(key) << 4) + 8, cy = (ChunkSectionPos.unpackY(key) << 4) + 8,
               cz = (ChunkSectionPos.unpackZ(key) << 4) + 8;
        double d = Math.sqrt((cx - g.cx) * (cx - g.cx) + (cz - g.cz) * (cz - g.cz)); // ripple outward from centre
        double ms = d * 16.0 + (cy - (g.cy * 2 - g.cy)) * 6.0;                          // plus a slight bottom-up sweep
        return (long) (Math.min(Math.max(ms, 0), 3000) * 1_000_000L);
    }

    private static void pump() {
        long t0 = System.nanoTime();
        Done d;
        while ((d = DONE.poll()) != null) {
            Generation gen = d.gen;
            if (gen.cancelled) continue;
            Section sec = new Section(d.key);
            boolean any = false;
            for (int l = 0; l < 3; l++) {
                if (d.verts[l] == null) continue;
                sec.vbo[l] = RenderSystem.getDevice().createBuffer(() -> "ghostbuilds", GpuBuffer.USAGE_VERTEX, d.verts[l]);
                sec.idx[l] = d.idx[l];
                any = true;
            }
            if (any) {
                if (gen.progressive && gen.animate) sec.animStart = Math.max(System.nanoTime(), gen.start + delayNs(gen, d.key));
                gen.sections.put(d.key, sec);
            }
            gen.uploaded++;
            if (System.nanoTime() - t0 > 2_500_000L) break; // <2.5ms of uploads per frame => no hitches
        }
        Generation b = building;
        if (b != null && b.total >= 0 && b.uploaded >= b.total) {
            Generation old = active;
            active = b; building = null;
            if (b.animate && !b.progressive) {
                long now = System.nanoTime();
                for (Section s : b.sections.values()) s.animStart = now + delayNs(b, s.key);
            }
            if (old != null) old.close();
            GhostManager.onSwap(old == null ? null : old.ghost, b.ghost);
        }
    }

    // ------------------------------------------------------------------ drawing
    private record Draw(Section sec, int layer, float alpha, float yOff) {}

    private static RenderPipeline pipeline(int bucket) {
        return switch (bucket) {
            case 0 -> RenderPipelines.SOLID_BLOCK;
            case 1 -> RenderPipelines.CUTOUT_BLOCK;
            default -> RenderPipelines.RENDERTYPE_TRANSLUCENT_MOVING_BLOCK;
        };
    }

    // captured every frame by WorldRendererMixin
    private static final Matrix4f VIEW = new Matrix4f();
    private static volatile Vec3d camPos = Vec3d.ZERO;
    private static Frustum frustumCap;
    private static GpuSampler lightSampler;

    public static void captureCamera(Matrix4f view, Matrix4f cullProj, Vec3d pos) {
        VIEW.set(view);
        camPos = pos;
        Frustum f = new Frustum(new Matrix4f(view), new Matrix4f(cullProj));
        f.setPosition(pos.x, pos.y, pos.z);
        frustumCap = f;
    }

    public static void render() {
        Matrix4f mv = VIEW;
        Vec3d cam = camPos;
        Frustum frustum = frustumCap;
        pump();
        Generation gen = active != null ? active : building;
        if (gen == null || !GhostManager.visible || gen.sections.isEmpty()) return;

        MinecraftClient mc = MinecraftClient.getInstance();
        // while a moved copy is still being built, show the old one shifted to where it is going
        double ox = 0, oy = 0, oz = 0;
        if (active != null && building != null) {
            ox = building.origin.getX() - active.origin.getX();
            oy = building.origin.getY() - active.origin.getY();
            oz = building.origin.getZ() - active.origin.getZ();
        }
        float opacity = GhostManager.opacity;
        double maxDist = (mc.options.getClampedViewDistance() + 2) * 16.0;
        long now = System.nanoTime();

        List<Draw>[] buckets = new List[]{new ArrayList<Draw>(), new ArrayList<Draw>(), new ArrayList<Draw>()};
        for (Section s : gen.sections.values()) {
            float t = s.animStart == 0 ? 1f : Math.min(1f, (now - s.animStart) / (float) ANIM_NS);
            if (now < s.animStart) continue;
            float e = 1f - (1f - t) * (1f - t) * (1f - t);           // ease-out cubic
            float yOff = -(1f - e) * 6f;                              // rises up out of the ground
            float alpha = opacity * e;
            boolean blend = alpha < 0.999f;
            double bx = (ChunkSectionPos.unpackX(s.key) << 4) + ox, by = (ChunkSectionPos.unpackY(s.key) << 4) + oy,
                   bz = (ChunkSectionPos.unpackZ(s.key) << 4) + oz;
            double dx = bx + 8 - cam.x, dz = bz + 8 - cam.z;
            if (dx * dx + dz * dz > maxDist * maxDist) continue;
            if (frustum != null && !frustum.isVisible(new Box(bx, by + yOff, bz, bx + 16, by + 16 + yOff, bz + 16))) continue;
            for (int l = 0; l < 3; l++) {
                if (s.vbo[l] == null) continue;
                buckets[(blend || l == 2) ? 2 : l].add(new Draw(s, l, blend || l == 2 ? alpha : 1f, yOff));
            }
        }
        for (int b = 0; b < 3; b++) drawBucket(mc, b, buckets[b], mv, cam, ox, oy, oz);
    }

    private static void drawBucket(MinecraftClient mc, int bucket, List<Draw> list, Matrix4f mv, Vec3d cam,
                                   double ox, double oy, double oz) {
        if (list.isEmpty()) return;
        Framebuffer fb = mc.getFramebuffer();
        var atlas = mc.getTextureManager().getTexture(SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE);
        var lightmap = mc.gameRenderer.getLightmapTextureManager();
        RenderSystem.ShapeIndexBuffer shape = RenderSystem.getSequentialBuffer(VertexFormat.DrawMode.QUADS);

        // !! This block is written against the 1.21.5+ blaze3d API; if 1.21.11 renamed a call, fix it here only.
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "ghostbuilds", fb.getColorAttachmentView(), OptionalInt.empty(),
                fb.getDepthAttachmentView(), OptionalDouble.empty())) {
            pass.setPipeline(pipeline(bucket));
            RenderSystem.bindDefaultUniforms(pass);
            if (lightSampler == null)
                lightSampler = RenderSystem.getDevice().createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE,
                        FilterMode.LINEAR, FilterMode.LINEAR, 1, OptionalDouble.empty());
            pass.bindTexture("Sampler0", atlas.getGlTextureView(), atlas.getSampler());
            pass.bindTexture("Sampler2", lightmap.getGlTextureView(), lightSampler);
            for (Draw d : list) {
                Vector3f off = new Vector3f(
                        (float) ((ChunkSectionPos.unpackX(d.sec.key) << 4) + ox - cam.x),
                        (float) ((ChunkSectionPos.unpackY(d.sec.key) << 4) + oy + d.yOff - cam.y),
                        (float) ((ChunkSectionPos.unpackZ(d.sec.key) << 4) + oz - cam.z));
                // translation is baked into the model-view matrix (works whatever the shader does with ModelOffset)
                Matrix4f m = new Matrix4f(mv).translate(off);
                GpuBufferSlice u = RenderSystem.getDynamicUniforms()
                        .write(m, new Vector4f(1, 1, 1, d.alpha), new Vector3f(), new Matrix4f());
                pass.setUniform("DynamicTransforms", u);
                pass.setVertexBuffer(0, d.sec.vbo[d.layer]);
                pass.setIndexBuffer(shape.getIndexBuffer(d.sec.idx[d.layer]), shape.getIndexType());
                pass.drawIndexed(0, 0, d.sec.idx[d.layer], 1);
            }
        }
    }
}
