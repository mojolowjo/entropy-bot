package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.brain.LootBook;
import io.github.mojolowjo.entropybot.craft.McRecipes;
import io.github.mojolowjo.entropybot.craft.RecipeData;

import net.minecraft.client.Minecraft;

import java.nio.file.Path;
import java.util.List;

/**
 * The game side of the recipe map (brain plan 6 step 0): on the AA tick, when the server's recipes or the loot book
 * changed (a join, /reload, the book landing), copies the recipes into plain {@link RecipeData} on the client thread (the
 * same read {@link McRecipes} does) and hands them to {@link RecipeMapRuntime} on the jar-read pool. The planner does not
 * use the map yet: this step builds it, saves it and says it in the log.
 *
 * <p>Pure: no (the adapter; the logic is RecipeMapRuntime, MapBuilder, RawItems). Loader notes: vanilla ClientLevel /
 * RecipeManager only, through McRecipes; the same calls on Fabric.
 */
public final class RecipeMapGame {
    private static final org.slf4j.Logger LOG = com.mojang.logging.LogUtils.getLogger();
    public static final RecipeMapGame INSTANCE = new RecipeMapGame();

    private final McRecipes recipes = new McRecipes();
    private RecipeMapRuntime runtime;
    private Path runtimeFile;
    private Object level, manager;
    private int size = -1;
    private LootBook book;

    private RecipeMapGame() {}

    public RecipeMapRuntime runtime() { return runtime; }

    /** Client thread, each AA tick in a world: offers a new snapshot when the recipes or the ready loot book changed. dir: the mod's folder (null: not saved). */
    public void tick(Minecraft mc, LootBook lootBook, Path dir) {
        var lv = mc.level;
        if (lv == null) {          // left the world: let its level and recipe manager go
            level = null;
            manager = null;
            book = null;
            size = -1;
            return;
        }
        if (lootBook == null || !lootBook.ready()) return;    // wait for the book: without it raw_iron is a loop
        var rm = lv.getRecipeManager();
        int n = rm.getRecipes().size();
        if (lv == level && rm == manager && n == size && lootBook == book) return;
        level = lv;
        manager = rm;
        size = n;
        book = lootBook;
        Path file = dir == null ? null : dir.resolve("recipe-map.txt");
        if (runtime == null || !java.util.Objects.equals(file, runtimeFile)) {
            runtime = new RecipeMapRuntime(io.github.mojolowjo.entropybot.JarPacks.POOL, file, line -> LOG.info("[entropybot] {}", line));
            runtimeFile = file;
        }
        recipes.invalidate();
        List<RecipeData> all = recipes.allRecipes();
        runtime.offer(all, RawItems.of(all, lootBook.all()));
    }
}
