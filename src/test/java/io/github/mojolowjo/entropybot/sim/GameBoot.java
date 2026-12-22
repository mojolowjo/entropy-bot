package io.github.mojolowjo.entropybot.sim;

import java.util.ArrayList;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.state.BlockState;

/** The game's registries in a JUnit JVM, with no loader and no Baritone (moved out of SimSearch for off-Baritone step 9h). Test code only. */
public final class GameBoot {
    private GameBoot() {}

    private static boolean booted;

    /** The game's registries (blocks and their states), once a JVM. */
    public static synchronized void boot() {
        if (booted) return;
        SharedConstants.tryDetectVersion();
        try {
            noMods();
        } catch (Exception e) {
            throw new IllegalStateException("sim search: the loader's empty mod list could not be set: " + e, e);
        }
        Bootstrap.bootStrap();
        // Loader note (NeoForge 21.1): the patched game fills the block-state id table and each state's cache from a
        // registry callback the loader runs at its freeze; no loader here, so they are filled as vanilla's Blocks does
        // (Baritone's PrecomputedData indexes that table)
        if (net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY.size() == 0) {
            for (var block : BuiltInRegistries.BLOCK) {
                for (BlockState st : block.getStateDefinition().getPossibleStates()) {
                    net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY.add(st);
                    st.initCache();
                }
            }
        }
        booted = true;
    }

    /**
     * Loader note (NeoForge 21.1, FML 4.0): the patched game reads the loader's mod list while its registries start
     * (FeatureFlagLoader.loadModdedFlags). No loader runs in a JUnit JVM: an EMPTY list is set through the loader's own
     * factory (LoadingModList.of), found by reflection so a changed signature fails here with its name.
     */
    private static void noMods() throws Exception {
        Class<?> lml = Class.forName("net.neoforged.fml.loading.LoadingModList");
        if (lml.getMethod("get").invoke(null) != null) return;
        for (var m : lml.getMethods()) {
            if (!m.getName().equals("of") || !java.lang.reflect.Modifier.isStatic(m.getModifiers())) continue;
            Object[] args = new Object[m.getParameterCount()];
            for (int i = 0; i < args.length; i++) {
                Class<?> k = m.getParameterTypes()[i];
                if (k == java.util.List.class) args[i] = new ArrayList<>();
                else if (k == java.util.Map.class) args[i] = new java.util.HashMap<>();
                else throw new IllegalStateException("LoadingModList.of takes a " + k.getName() + " (a new loader version?)");
            }
            m.invoke(null, args);
            return;
        }
        throw new IllegalStateException("LoadingModList has no static of(...)");
    }
}
