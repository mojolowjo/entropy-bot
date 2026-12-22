package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.craft.RecipeData;
import io.github.mojolowjo.entropybot.io.BotFiles;
import io.github.mojolowjo.entropybot.io.CacheFiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Keeps the current {@link RecipeMap} and builds the next one off the game thread (brain plan 5b). {@link #offer} takes a
 * plain snapshot of the recipes and raw costs (copied on the client thread) and runs one job on the executor:
 * <ol>
 *   <li>the same fingerprint as the map in hand, or a saved file of this fingerprint (which is self-checked): use it at
 *   once;</li>
 *   <li>else, with another map in hand, or the most recently used sound one on disk: patch it
 *   ({@link MapBuilder#patch}); while the patch and any rebuild run, only the orders that touch the changed items wait ("recipe map rebuilding"), every other order keeps the
 *   old map;</li>
 *   <li>a patch that fails (throws, too long, self-check) or no older map: a full build ("recipe map loading" when there
 *   was no map at all).</li>
 * </ol>
 * Each step is one log line; a newer offer drops an older job's result. The map is saved after each build, one file per
 * fingerprint (todo 4, {@link MapStore#fileName}): going back to a server seen before loads its file, another
 * fingerprint's file is never written over, and past {@code data.cacheFiles} the least recently used go ({@link CacheFiles}).
 * A file that does not read, fails its self-check or holds another fingerprint than its name says is not used (said). The
 * old single {@code recipe-map.txt} is read when it fits, saved under the new name and left alone.
 *
 * <p>Pure (JUnit: RecipeMapRuntimeTest). Loader notes: none; the executor is the jar-read pool in game
 * ({@code JarPacks.POOL}, one thread), the files are under the mod's own folder.
 */
public final class RecipeMapRuntime {
    public static final String LOADING = "recipe map loading", REBUILDING = "recipe map rebuilding";
    /** A patch longer than this is given up for a full build. */
    static final long PATCH_NANOS = 2_000_000_000L; // structural: a patch takes milliseconds; 2 s means something is off

    private final Executor exec;
    private final Path dir;
    private final Consumer<String> log;
    private volatile RecipeMap map;
    /** Items whose price is being worked out again (null: none); orders that touch them wait. */
    private volatile Set<String> affected;
    private volatile boolean building;
    private int gen;   // guarded by this

    /** dir: the folder the maps are saved in (null: not saved). log: one line per step. */
    public RecipeMapRuntime(Executor exec, Path dir, Consumer<String> log) {
        this.exec = exec;
        this.dir = dir;
        this.log = log;
    }

    public RecipeMap map() { return map; }

    /**
     * Null when an order for {@code item} may use the map now; else what the order says while it waits: "recipe map
     * loading" (no map yet) or "recipe map rebuilding" (this item's branch is being worked out again).
     */
    public String waiting(String item) {
        if (map == null) return LOADING;
        Set<String> a = affected;
        return a != null && a.contains(item) ? REBUILDING : null;
    }

    /** A build or patch is running. */
    public boolean building() { return building; }

    /** The recipes changed (a join, /reload, new raw costs): build the next map in the background. */
    public void offer(List<RecipeData> recipes, Map<String, Double> raw) {
        int my;
        synchronized (this) { my = ++gen; }
        building = true;
        List<RecipeData> rs = List.copyOf(recipes);
        Map<String, Double> rw = Map.copyOf(raw);
        exec.execute(() -> run(my, rs, rw));
    }

    private boolean current(int my) {
        synchronized (this) { return my == gen; }
    }

    private void run(int my, List<RecipeData> recipes, Map<String, Double> raw) {
        long t0 = System.nanoTime();
        try {
            String fp = MapStore.fingerprint(recipes, raw);
            RecipeMap base = map;
            if (base != null && base.fingerprint.equals(fp)) {
                if (current(my)) affected = null;
                log.accept("recipe map: unchanged (" + recipes.size() + " recipes)");
                return;
            }
            Path own = dir == null ? null : dir.resolve(MapStore.fileName(fp)), old = dir == null ? null : dir.resolve(MapStore.OLD_FILE);
            boolean ownThere = own != null && Files.isRegularFile(own);
            Path from = ownThere ? own : old;               // the old single file only while this fingerprint has none
            RecipeMap saved = from == null ? null : load(from);
            if (saved != null && saved.fingerprint.equals(fp)) {
                if (!publish(my, saved, "recipe map: loaded from disk, " + summary(saved) + " in " + ms(t0) + " ms")) return;
                if (ownThere) used(own);
                else save(saved);
                return;
            }
            if (base == null && !ownThere) base = newest(old, saved);   // a bad file of its own: built in full
            RecipeMap next = null;
            if (base != null) {
                Set<String> reach = MapBuilder.reach(base, recipes, raw);
                synchronized (this) { if (my == gen && map != null) affected = reach; }
                try {
                    var p = MapBuilder.patch(base, recipes, raw, PATCH_NANOS);
                    next = p.map();
                    if (!publish(my, next, "recipe map: patched " + p.region().size() + " items, " + summary(next) + " in " + ms(t0) + " ms")) return;
                } catch (RuntimeException e) {
                    log.accept("recipe map: patch failed (" + e.getMessage() + ") - full rebuild in the background; orders touching "
                            + reach.size() + " changed items say \"" + REBUILDING + "\"");
                }
            }
            if (next == null) {
                next = MapBuilder.build(recipes, raw, fp);
                if (!publish(my, next, "recipe map: built " + summary(next) + " in " + ms(t0) + " ms")) return;   // a newer job saves its own
            }
            save(next);
        } catch (RuntimeException | Error e) {
            log.accept("recipe map: build failed (" + e + ") - orders keep the " + (map == null ? "planner's search (no map)" : "old map"));
            synchronized (this) { if (my == gen) affected = null; }
        } finally {
            if (current(my)) building = false;
        }
    }

    /** Hands the map over unless a newer offer came in; false: dropped (said). */
    private boolean publish(int my, RecipeMap m, String line) {
        synchronized (this) {
            if (my != gen) {
                log.accept("recipe map: an older build's result dropped (a newer one runs)");
                return false;
            }
            map = m;
            affected = null;
        }
        log.accept(line);
        if (!m.multiplying.isEmpty())
            log.accept("recipe map: " + m.multiplying.size() + " items ride a loop that makes more than it takes, frozen: "
                    + String.join(", ", new java.util.TreeSet<>(m.multiplying).stream().limit(5).toList()));
        return true;
    }

    static String summary(RecipeMap m) {
        return m.recipes.size() + " recipes, " + m.prices.size() + " items priced, " + m.deadEnds.size() + " dead ends";
    }

    private static long ms(long t0) { return (System.nanoTime() - t0) / 1_000_000; } // structural: ns per ms

    /** A saved map that can be trusted: it reads, holds the fingerprint its name says and passes its self-check; else null (said, but for no file). */
    private RecipeMap load(Path file) {
        if (!Files.isRegularFile(file)) return null;
        String name = file.getFileName().toString(), bad;
        try {
            RecipeMap m = MapStore.read(Files.readString(file, StandardCharsets.UTF_8));
            if (!name.equals(MapStore.OLD_FILE) && !name.equals(MapStore.fileName(m.fingerprint))) bad = "holds another fingerprint than its name says";
            else if (!MapStore.fingerprint(m.recipes, m.raw).equals(m.fingerprint)) bad = "fails its self-check (its fingerprint does not match its recipes)";
            else {
                String check = MapBuilder.checkSaved(m);
                if (check == null) return m;
                bad = "fails its self-check (" + check + ")";
            }
        } catch (IOException | RuntimeException e) {
            bad = "does not read (" + e.getMessage() + ")";
        }
        log.accept("recipe map: the saved file " + name + " " + bad + " - not used");
        return null;
    }

    /** The most recently used saved map that can be trusted, to patch from; null: none. {@code oldMap}: the old single file as already read (null: absent or bad). */
    private RecipeMap newest(Path old, RecipeMap oldMap) {
        if (dir == null) return null;
        try {
            List<Path> files = new ArrayList<>(CacheFiles.list(dir, MapStore.PREFIX, MapStore.SUFFIX));
            if (oldMap != null) {
                var at = Files.getLastModifiedTime(old);
                int i = 0;
                while (i < files.size() && Files.getLastModifiedTime(files.get(i)).compareTo(at) >= 0) i++;
                files.add(i, old);
            }
            for (Path p : files) {
                RecipeMap m = p == old ? oldMap : load(p);
                if (m != null) return m;
            }
        } catch (IOException | java.io.UncheckedIOException e) {
            log.accept("recipe map: the saved files do not list (" + e + ") - building in full");
        }
        return null;
    }

    private void used(Path file) {
        CacheFiles.used(file, MapStore.PREFIX, MapStore.SUFFIX, Tuning.i("data.cacheFiles"), log);
    }

    private void save(RecipeMap m) {
        if (dir == null) return;
        Path file = dir.resolve(MapStore.fileName(m.fingerprint));
        try {
            BotFiles.writeAtomicAnywhere(file, MapStore.write(m));
        } catch (IOException e) {
            log.accept("recipe map: not saved (" + e.getMessage() + ") - it is built again next time");
            return;
        }
        used(file);
    }
}
