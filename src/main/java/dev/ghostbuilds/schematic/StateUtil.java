package dev.ghostbuilds.schematic;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;

import java.util.Map;

final class StateUtil {
    private StateUtil() {}

    static BlockState build(String name, Map<String, String> props) {
        Identifier id = Identifier.tryParse(name);
        Block block = id == null ? net.minecraft.block.Blocks.AIR : Registries.BLOCK.get(id);
        BlockState st = block.getDefaultState();
        for (var e : props.entrySet()) {
            Property<?> p = block.getStateManager().getProperty(e.getKey());
            if (p != null) st = apply(st, p, e.getValue());
        }
        return st;
    }

    /** "minecraft:oak_stairs[facing=north,half=top]" */
    static BlockState parse(String s) {
        int i = s.indexOf('[');
        if (i < 0) return build(s, Map.of());
        java.util.HashMap<String, String> props = new java.util.HashMap<>();
        String body = s.substring(i + 1, s.length() - 1);
        if (!body.isEmpty()) for (String kv : body.split(",")) {
            String[] p = kv.split("=", 2);
            if (p.length == 2) props.put(p[0], p[1]);
        }
        return build(s.substring(0, i), props);
    }

    private static <T extends Comparable<T>> BlockState apply(BlockState st, Property<T> p, String v) {
        return p.parse(v).map(val -> st.with(p, val)).orElse(st);
    }
}
