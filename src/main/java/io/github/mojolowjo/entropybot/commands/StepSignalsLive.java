package io.github.mojolowjo.entropybot.commands;

import baritone.api.IBaritone;
import baritone.api.pathing.goals.Goal;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.aa.moves.StepMonitor;
import io.github.mojolowjo.entropybot.aa.moves.StepSignals;
import io.github.mojolowjo.entropybot.gui.Gui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import java.util.Map;

/**
 * 0.39.z71 (design D2 3.2 / 4, Job B): the running step's {@link StepSignals} from the game, for the step monitor. Read
 * only, client thread, one read per monitor look (monitor.everyTicks):
 * <ul>
 * <li>Baritone's API only: {@code IPathingBehavior.getGoal()} with {@code Goal.heuristic(x, y, z)} / {@code isInGoal},
 *     {@code getCurrent()} (executing), {@code getInProgress()} (a search), and the CALC_FAILED count the existing
 *     {@code BaritoneHook} path listener keeps;</li>
 * <li>vanilla: the feet, the bag ({@code Gui.inventory}), {@code MultiPlayerGameMode#isDestroying / getDestroyStage} (as
 *     AaRuntime's progress already reads them);</li>
 * <li>the placed count from the existing {@code GuardMixinBlockItem} RETURN hook ({@link #placed}; no new mixin);</li>
 * <li>the explore's new chunks from Mining.</li>
 * </ul>
 * Rule 15: no player, no Baritone, its event hook not wired yet (the CALC_FAILED count would be a quiet zero) or a reflex
 * holding the bot: not loaded with why. Loader notes: Baritone API (IPathingBehavior, Goal); vanilla Minecraft.player,
 * MultiPlayerGameMode; Fabric: the same calls under Yarn names, the mixin hook unchanged.
 */
public final class StepSignalsLive {
    /** One per StepHands (the running step's made baseline). */
    StepSignalsLive() {}

    /** Blocks this client placed (BlockItem.place consumed the action), a running count. */
    private static volatile long placed;

    /** GuardMixinBlockItem at RETURN of BlockItem.place (client side): one more block placed. */
    public static void placed(net.minecraft.world.InteractionResult r) {
        if (r != null && r.consumesAction()) placed++;
    }

    public static long placedCount() { return placed; }

    /** The output word and its bag count when the step started (made = the gain since), null word: none named. */
    private String outWord;
    private int outBase;
    /** The step explores (Mining's chunk count is its signal; any other step: -1). */
    private boolean explores;

    /** StepHands: a step started; its output's bag count now (the made baseline). */
    void begin(Step s, LocalPlayer p) {
        explores = StepMonitor.kind(s) == StepMonitor.Kind.EXPLORE;
        outWord = StepMonitor.output(s);
        outBase = outWord == null || p == null ? 0 : count(Gui.inventory(p), outWord);
        if (p == null) outWord = null;
    }

    /** The bag's count of {@code word}: an item id, or a tag / "a|b" word as its members summed. */
    static int count(Map<String, Integer> bag, String word) {
        String w = io.github.mojolowjo.entropybot.aa.NeedChain.word(word);
        if (io.github.mojolowjo.entropybot.aa.NeedChain.plain(w)) return bag.getOrDefault(w, 0);
        int n = 0;
        for (String m : io.github.mojolowjo.entropybot.aa.NeedChain.membersOf(w)) n += bag.getOrDefault(m.indexOf(':') < 0 ? "minecraft:" + m : m, 0);
        return n;
    }

    /**
     * 0.39.z76 send-back 4 (run AV 02:43:29, 02:52:43, 02:56:09: three working strips - 19, 26 and 40 blocks mined, the
     * second inside an iron cluster - ended "no progress 30 s ... no block broken"; no monitor line in runs AC-AW ever showed
     * a stage): the game's break stage (0-9) of the block being broken, -1: none. The one read, for the step monitor and
     * AaRuntime's progress tick. Baritone's {@code BlockBreakHelper.tick} sets {@code MultiPlayerGameMode#isDestroying} back
     * to false at the end of every break tick (so vanilla's {@code continueAttack} does not abort a break it has no key for)
     * and restores it on its next tick; read after that, {@code isDestroying} is always false, so the old read
     * "isDestroying ? stage : -1" was -1 for every Baritone dig. The progress behind {@code getDestroyStage} stays while the
     * block is broken and is 0 again once it breaks; Baritone's {@code stopBreakingBlock} can leave it stale (its reset runs
     * with isDestroying already false), so a stage counts only while the arm swings (Baritone swings on every damaging tick)
     * and the crosshair is on a block (review: a mob hit swings too). A stale stage can still show on such a swing; the
     * callers count a change only between two stages ({@link io.github.mojolowjo.entropybot.aa.core.BreakProgress}, the
     * monitor's per-cell best). Loader notes: vanilla {@code MultiPlayerGameMode#getDestroyStage},
     * {@code LivingEntity#swinging}, {@code Minecraft#hitResult}; Fabric: the same under Yarn names.
     */
    static int destroyStage(LocalPlayer p) {
        Minecraft mc = Minecraft.getInstance();
        var gm = mc.gameMode;
        if (gm == null || p == null || !p.swinging || !(mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult)) return -1;
        return gm.getDestroyStage();
    }

    /** J6c run ET: the fork's last calc of the walk's failed search exhausted the graph (null: no calc kept, an older fork). */
    static Boolean exhausted(IBaritone b) {
        try {
            var c = b.getCustomGoalProcess().lastCalc();
            return c == null ? null : c.exhausted();
        } catch (LinkageError e) {
            return null;
        }
    }

    /**
     * Run HB site1 (2026-11-01; round 15 GZ / HB: 8 held walks of 30 s each in 10 min, every one "calc FAILURE, stop TIME,
     * best = the feet"): the walk's failed search found no way - the graph exhausted (run ET), OR it ran its failure budget
     * out with its best node still the start feet: by Baritone's own weighting (AStarPathFinder bestSoFar, the first
     * coefficient) not one of its ~38,000 nodes was nearer the goal than where it stood - a drop over 3, a cliff, a floor it
     * never stands on (pointed dripstone) between. A budget stop whose best MOVED is still not known (run ET: a CHUNKS stop,
     * a far goal) - unless it REPEATS the failed calc before it (run HE, round 16: the same start feet, the same goal, the
     * same best node; 15 such in 30 s, each a new WalkCalc off a re-set goal): a search run again from the same spot over the
     * same world finds the same best, so the repeat is this reader's no-way fact too. Null: no calc kept, or an older fork.
     * The holds' one reader (rule 23); it keeps the last failed calc it read to see the repeat.
     */
    static Boolean noWay(IBaritone b) {
        try {
            var c = b.getCustomGoalProcess().lastCalc();
            if (c == null) return null;
            if (c != lastRead) {                                             // a new failed calc (the fork makes a new record per failure)
                var p = lastRead;
                lastRepeat = p != null && c.budget() && p.budget() && java.util.Objects.equals(c.startFeet(), p.startFeet())
                        && java.util.Objects.equals(c.best(), p.best()) && java.util.Objects.equals(String.valueOf(c.goal()), String.valueOf(p.goal()));
                lastRead = c;
            }
            return io.github.mojolowjo.entropybot.cave.ExploreRules.TargetHold.noWay(c.exhausted(), c.budget(), c.best() != null && c.best().equals(c.startFeet()), lastRepeat);
        } catch (LinkageError e) {
            return null;
        }
    }

    /** Run HE: the last failed calc this reader saw and whether it repeated the one before (see {@link #noWay}). */
    private static baritone.api.process.ICustomGoalProcess.WalkCalc lastRead;
    private static boolean lastRepeat;

    /**
     * The signals now. {@code notLoaded}: the hands' own rule-15 wait (the station fact not loaded), null: none;
     * {@code ownWait}: the step waits on its own clock (the furnace, the first-answer wait), null: none;
     * {@code caveSeen}: run HF (round 17, 2026-11-02: the caving step in the cave 44 62 40 ended "no progress 30 s" at 3.5 min
     * while it walked branch to branch and saw new cells the whole time - the feet never got farther from the start and the
     * goal changed every few seconds): the caving step's cells seen (its record's count), the monitor's explored signal for
     * it as an explore's chunks are; -1: not a caving step.
     */
    StepSignals read(String notLoaded, String ownWait, int caveSeen) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null) return StepSignals.notLoaded("no player");
        if (notLoaded != null) return StepSignals.notLoaded(notLoaded);
        IBaritone b = Jobs.baritone();
        if (b == null) return StepSignals.notLoaded("Baritone not loaded");
        // off-baritone step 1i: the step's own walk on our nav - its goal, whether it drives or searches; it ends at a failed
        // search by itself, so there is no count of failed searches to give
        GoalWalk own = GoalWalk.running();
        if (own != null) return ofWalk(own, p, ownWait, caveSeen);
        if (!Core.INSTANCE.baritone.hooked()) return StepSignals.notLoaded("Baritone's event hook is not wired yet (no CALC_FAILED count)");
        if (Core.INSTANCE.reflexes.hold()) return StepSignals.notLoaded("a reflex holds the bot (its own watch)");
        int[] f = Jobs.here(p);
        Goal g = b.getPathingBehavior().getGoal();
        double d = g == null ? Double.NaN : g.heuristic(f[0], f[1], f[2]);
        boolean in = g != null && g.isInGoal(f[0], f[1], f[2]);
        Hand h = hand(p);
        return new StepSignals(true, null, f, d, g == null ? null : String.valueOf(g), in, b.getPathingBehavior().getCurrent() != null, b.getPathingBehavior().getInProgress().isPresent(),
                io.github.mojolowjo.entropybot.baritone.BaritoneHook.calcFailed(), h.made(), h.stage(), h.cell(), placed, explores ? Mining.get().exploredChunks() : caveSeen, ownWait, exhausted(b));
    }

    /** The signals while the step's own walk on our nav runs: a wait for Baritone to let go counts as searching. */
    private StepSignals ofWalk(GoalWalk w, LocalPlayer p, String ownWait, int caveSeen) {
        int[] f = Jobs.here(p);
        var g = w.ask().goal();
        var nav = io.github.mojolowjo.entropybot.nav.drive.DriveLive.INSTANCE;
        Hand h = hand(p);
        return new StepSignals(true, null, f, g.heuristic(f[0], f[1], f[2]), String.valueOf(g), g.isInGoal(f[0], f[1], f[2]), nav.driving() && !nav.searching(), nav.searching() || w.waiting(),
                io.github.mojolowjo.entropybot.baritone.BaritoneHook.calcFailed(), h.made(), h.stage(), h.cell(), placed, explores ? Mining.get().exploredChunks() : caveSeen, ownWait, null);
    }

    /** What the hands do: the output gained, the break stage and the block being broken. */
    private record Hand(int made, int stage, String cell) {}

    private Hand hand(LocalPlayer p) {
        int ds = destroyStage(p);
        // 0.39.z71 review 1: the block being broken is the one under the crosshair (Baritone looks at it; vanilla hitResult)
        String cell = ds >= 0 && Minecraft.getInstance().hitResult instanceof net.minecraft.world.phys.BlockHitResult bh ? Jobs.fmt(new int[]{bh.getBlockPos().getX(), bh.getBlockPos().getY(), bh.getBlockPos().getZ()}) : null;
        int made = outWord == null ? -1 : Math.max(0, count(Gui.inventory(p), outWord) - outBase);
        return new Hand(made, ds, cell);
    }
}
