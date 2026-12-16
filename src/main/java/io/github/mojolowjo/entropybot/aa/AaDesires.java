package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Desire;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Cooldown;
import io.github.mojolowjo.entropybot.aa.core.JobPort;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;
import io.github.mojolowjo.entropybot.aa.moves.Step;

import java.util.ArrayList;
import java.util.List;

/**
 * The desires of the bot's one brain (the task stack, {@link Brain}): the owner's orders ({@link #ownerGoal},
 * {@link #ownerBuild}) and the stack's helpers: the food need ({@link #needs}: eat or get food), the death line's way out
 * ({@link #safe}) and heal ({@link #heal}). A desire's score only says "wanted" (above 0); the stack picks what runs.
 *
 * <p>m0j 2026-12-16 ("we are rebuilding it, anything old can just get thrown out"): the old brain's own jobs are gone
 * (the upkeep rungs but food, ideas, wants, idle, the night, the danger desire, help, the kit and the stash).
 *
 * <p>Pure (JUnit: JudgeScenariosTest). Loader notes: none.
 */
public final class AaDesires {
    private AaDesires() {}

    /** Blackboard facts the adapter fills: the TechTree and the set of item ids had (bag + known stations). */
    public static final String TECH_FACT = "aa.techTree", HAVE_FACT = "aa.have";

    // ---- round 4A N: the needs (Need + Ways; the ladder's rungs and gates are gone) ----

    private static int t(String name) { return (int) Tuning.get(name); }

    /** The plain foods (the game's FOOD data): the food need's group, any member, the cheapest per point. */
    static List<Step> food(int n) { return List.of(new Step.Obtain("food", n, io.github.mojolowjo.entropybot.aa.brain.ItemWorth.plainFoods())); }

    /**
     * The new brain (m0j 2026-12-16: "we are rebuilding it, anything old can just get thrown out"): the only need left is
     * food, the task stack's eat / get food helper; the old upkeep rungs went with the old brain.
     */
    public static List<Need> needs() {
        io.github.mojolowjo.entropybot.aa.core.Band food = new io.github.mojolowjo.entropybot.aa.core.Band(t("band.foodOn"), t("band.foodOff"));
        Need hunger = new Need("needs.food", TaskKind.FOOD,
                bb -> bb.in.hungerDrains && (food.update(bb.in.food) | foodStockLow(bb)),
                bb -> null, bb -> food(Tuning.i("needs.foodItems")), new Options.Picker<>("FOOD", FoodOptions.FACTS, FoodOptions.FoodFacts.class, new FoodOptions.Food()));
        return List.of(hunger);
    }

    /** Round 4A N: a need as a desire (wanted while unmet, its probe and live cost); the stack runs it as a helper. */
    public static Desire need(Need r) {
        return wire(new Desire(r.id, Desire.Kind.UPKEEP, r, bb -> r.unmet(bb) ? 1 : -1), r);   // the stack runs it as a helper; the score only says "wanted"
    }

    /** A need's picker re-scores its options at most this often (Need). */
    public static long rescoreMs() { return Tuning.l("aaDesires.rescoreMs"); }

    /** AA_ROUND2 1+2: a need desire's probe (may it start?) and, with a picker, its live cost. */
    public static Desire wire(Desire d, Need r) {
        d.probe(r::probe);
        return d.liveCost(r::liveCostS);
    }

    // ---- aa-food: the bar's curve and the stock target ----

    /** Blackboard fact: the brain's BrainStats (measured drain per kind); absent: hand rates. */
    public static final String STATS_FACT = "aa.brainStats";

    static io.github.mojolowjo.entropybot.aa.brain.BrainStats stats(Blackboard bb) {
        return bb.fact(STATS_FACT) instanceof io.github.mojolowjo.entropybot.aa.brain.BrainStats s ? s : null;
    }

    /** The bag's food target now (energy points): the planned work's measured drain for an hour, less the body's reserve. */
    public static double foodTarget(Blackboard bb) {
        TaskKind running = bb.task() == null ? TaskKind.NONE : bb.task().kind;
        return io.github.mojolowjo.entropybot.aa.brain.FoodModel.target(io.github.mojolowjo.entropybot.aa.brain.FoodModel.plannedRate(stats(bb), running),
                bb.in.food, bb.in.saturation);
    }

    public static double foodStock(Blackboard bb) { return io.github.mojolowjo.entropybot.aa.brain.FoodModel.energy(bb.in.bag); }

    /** The bag holds less food than the target (gathered before the bar is low). */
    public static boolean foodStockLow(Blackboard bb) { return foodStock(bb) < foodTarget(bb); }

    // ---- B4: the owner's goals (2.5) ----

    /** An owner goal (aa want): wanted until met, parked when blocked; the stack runs it in the order given. */
    public static Desire ownerGoal(io.github.mojolowjo.entropybot.aa.brain.Goals.Goal g) {
        String id = g.id();
        RunJob job = new RunJob(id + ".job", TaskKind.EXPLORE, bb -> {
            io.github.mojolowjo.entropybot.aa.brain.Goals.runStarts(g);     // 0.39.z70 review 1: no stale honest-loop try
            // stop-wake (Goals.parkedTick): every order was stopped on the surface - this run is the one look-around leg,
            // the explore step (Baritone's explore) until a source of the order's item is known; the order is priced after it
            if (g.lookAround) {
                g.lookAround = false;
                // job-deposit-park-wake review 1 (rule 22: an explore only with a target): the deposit goal's leg is its move
                // away (Goals.moveAway, set by Goals.parkedTick) - Baritone's run-away goal, ended by the distance its held walk
                // lifts at; then the deposit is priced from there. No leg (never set): nothing runs, the goal stays as it is
                if (g.depositGoal) return g.awayLeg == null ? null : JobPort.TaskSpec.steps(TaskKind.EXPLORE, List.<Step>of(g.awayLeg), "owner goal");
                return JobPort.TaskSpec.steps(TaskKind.EXPLORE, List.<Step>of(new Step.Explore(NeedChain.exploreMinutes(), g.r.key())), "owner goal");
            }
            var rt = io.github.mojolowjo.entropybot.aa.brain.Goals.routine(bb, g);
            List<Step> s = rt == null ? null : rt.steps();
            if (s == null) {
                // orders-tier: a chain that does not stand parks the order with its reason (no retry every few seconds);
                // no world facts yet or the order already met is no reason to park
                var ch = io.github.mojolowjo.entropybot.aa.brain.Goals.chain(bb, g);
                // loot-book-bg: a chain that only waits on the loot book is no reason to park (it is priced again when the book lands)
                if (ch != null && !ch.waiting() && io.github.mojolowjo.entropybot.aa.brain.Goals.have(io.github.mojolowjo.entropybot.aa.brain.Goals.free(bb, g), g) < g.n && (!ch.ok() || ch.steps().isEmpty()))
                    io.github.mojolowjo.entropybot.aa.brain.Goals.park(bb, g, io.github.mojolowjo.entropybot.aa.brain.BatchWay.NO_WAY + ch.why());
                return null;
            }
            // 0.39.z30: a step that fails on a changed fact re-plans the order through the same chain call
            return JobPort.TaskSpec.steps(TaskKind.EXPLORE, s, "owner goal").withUses(rt.uses())     // 0.39.z61: the chain's counts
                    .withReplan(new JobPort.TaskSpec.Replan(id, io.github.mojolowjo.entropybot.aa.brain.Goals.replanner(bb, g)));     // 0.39.z70: the order's own answers too
        });
        Node node = job;
        return new Desire(id, Desire.Kind.OWNER, node, bb -> io.github.mojolowjo.entropybot.aa.brain.Goals.score(bb, g))
                .infeasible(bb -> io.github.mojolowjo.entropybot.aa.brain.Goals.blocked(bb, g))
                // orders-tier: a run that fails parks the order with its reason, said once; a busy slot is no reason;
                // 0.39.z77 met: a met order has no stop (its carried run's end is logged under the batch)
                .onFail((bb, why) -> io.github.mojolowjo.entropybot.aa.brain.Goals.runFailed(bb, g, why))
                // 0.39.z42: a leg that ended done (an explore that found its source) is no reason to rest the order: the next
                // leg starts at the next pick (the rest is Tuning goals.legRestMs, said in the log when it is not 0)
                .cost(600).cools(Cooldown.noRunMsV(), Tuning.l("goals.legRestMs")).lastTry();
    }

    // ---- B7: schematic builds (2.12) ----

    /** A build goal (aa build): as an owner goal; the chain gathers what the current layer lacks, else builds. */
    public static Desire ownerBuild(io.github.mojolowjo.entropybot.aa.brain.Blueprint.Build b) {
        String id = b.id();
        RunJob job = new RunJob(id + ".job", TaskKind.BASE_BED, bb -> {
            Step s = io.github.mojolowjo.entropybot.aa.brain.Blueprint.step(bb, b);
            if (s == null) return null;
            if (s instanceof Step.Obtain o) {
                var w = io.github.mojolowjo.entropybot.aa.brain.Goals.world(bb);
                NeedChain.Chain c = w == null ? null : NeedChain.of(o, w);
                if (c != null && c.waiting()) return null;                    // loot-book-bg: priced again when the book lands
                if (c != null && !c.ok()) {                                    // review 1: skip it next pick; Baritone builds the rest
                    bb.port.log("aa build " + b.name + ": no chain for " + o.text() + " - building without it (" + c.why() + ")");
                    b.unresolved.add(o.what());
                }
                return c == null || !c.ok() ? null : JobPort.TaskSpec.steps(TaskKind.EXPLORE, List.of(s), "owner build");
            }
            return JobPort.TaskSpec.steps(TaskKind.BASE_BED, List.of(s), "owner build", Tuning.i("aaDesires.ownerBuildMin") * 60_000L, JobPort.TaskSpec.noProgressMsV());
        });
        Node node = job;
        return new Desire(id, Desire.Kind.OWNER, node, bb -> io.github.mojolowjo.entropybot.aa.brain.Blueprint.score(bb, b))
                .infeasible(bb -> io.github.mojolowjo.entropybot.aa.brain.Blueprint.blocked(bb, b))
                .cost(1200).cools(Cooldown.noRunMsV(), Cooldown.noRunMsV()).lastTry();
    }

    /** Judgment step 4: blackboard fact, the adapter's way out for the death line's move (List&lt;Step&gt;; null: none found). */
    public static final String SAFE_WAY_FACT = "judge.safeWay";

    /**
     * Judgment step 4 (m0j 2026-12-05, question 5): the death line's helper. Runs only when the task stack pushes it (its
     * score is -1 off the stack and while the line is calm); its job is the adapter's smallest safe move (swim up to the
     * air cell, step out of lava or fire to the nearest standing cell); it is met the moment the line is calm again.
     */
    public static Desire safe() {
        RunJob job = new RunJob(Brain.SAFE_HELPER + ".job", TaskKind.BASE_BED, bb -> {
            Object w = bb.fact(SAFE_WAY_FACT);
            if (!(w instanceof List<?> l) || l.isEmpty()) {
                bb.port.log("death line: no way out found here");
                return null;
            }
            List<Step> steps = new ArrayList<>();
            for (Object o : l) if (o instanceof Step st) steps.add(st);
            bb.port.log("death line: " + steps.get(0).text());
            return JobPort.TaskSpec.steps(TaskKind.BASE_BED, steps, "death line", Tuning.l("judge.safeMaxS") * 1000L,   // structural: s to ms
                    Tuning.l("judge.safeStallS") * 1000L);   // structural: s to ms
        });
        return new Desire(Brain.SAFE_HELPER, Desire.Kind.UPKEEP, job, bb -> lineFires(bb) ? 1 : -1)
                .infeasible(bb -> bb.fact(SAFE_WAY_FACT) instanceof List<?> l && !l.isEmpty() ? null : "no way out found here")
                .met(bb -> !lineFires(bb));
    }

    /** Judgment 6d: blackboard fact, where a finished line ends ({@link BackTo}); null: nowhere known. */
    public static final String BACK_FACT = "judge.backTo";

    /** Judgment 6d: the place a finished line comes back to, its words ("you", "the spot", "the main chest"), and how near is there. */
    public record BackTo(int x, int y, int z, String words, int near) {}

    /**
     * Judgment 6d (m0j 2026-12-16: "by default lets have it come back to me ... Otherwise, it should go where the main
     * chest is or a default spot I give it"): when the line of orders ends with an order met, the stack pushes this helper:
     * walk to m0j (seen online), else the spot m0j set (aa spot here), else the main chest; met within its {@code near}
     * blocks. A -d line ends at the chest by its own deposit and is not brought back.
     */
    public static Desire back() {
        RunJob job = new RunJob(Brain.BACK_HELPER + ".job", TaskKind.EXPLORE, bb -> {
            if (!(bb.fact(BACK_FACT) instanceof BackTo t)) return null;
            bb.port.log("line done: back to " + t.words() + " at " + t.x() + " " + t.y() + " " + t.z());
            return JobPort.TaskSpec.steps(TaskKind.EXPLORE, List.of(new Step.Walk(t.x(), t.y(), t.z(), t.near())), "back to " + t.words(),
                    Tuning.l("judge.backMaxS") * 1000L, Tuning.l("judge.safeStallS") * 1000L * 6);   // structural: s to ms; review: never an endless chase
        });
        return new Desire(Brain.BACK_HELPER, Desire.Kind.UPKEEP, job, bb -> backNear(bb) ? -1 : 1)
                .infeasible(bb -> bb.fact(BACK_FACT) instanceof BackTo ? null : "nowhere to come back to (you are not seen, no spot set, no main chest known)")
                .met(AaDesires::backNear);
    }

    /** Judgment 7: blackboard fact, the cleanup radius when something of mine waits to be taken down or put back (Integer); null: nothing. */
    public static final String CLEAN_FACT = "judge.clean";

    /**
     * Judgment 7 (m0j Q7 "cleanup always", stress-test decision 1: escape blocks removed after when it can): at a line's
     * end, before the walk back, take down the scaffold I placed (pillars, bridges, plugs) and put back what I broke,
     * within the radius the adapter gives (restore mode auto only). What cannot be done stays in the ledger (aa litter).
     */
    public static Desire clean() {
        RunJob job = new RunJob(Brain.CLEAN_HELPER + ".job", TaskKind.EXPLORE, bb -> {
            if (!(bb.fact(CLEAN_FACT) instanceof Integer r)) return null;
            bb.port.log("line done: cleaning up within " + r);
            return JobPort.TaskSpec.steps(TaskKind.EXPLORE, List.of(new Step.Restore(false, r), new Step.PutBack(r)), "clean up");
        });
        return new Desire(Brain.CLEAN_HELPER, Desire.Kind.UPKEEP, job, bb -> bb.fact(CLEAN_FACT) instanceof Integer ? 1 : -1)
                .infeasible(bb -> bb.fact(CLEAN_FACT) instanceof Integer ? null : "nothing of mine to take down or put back here");
    }

    static final int BACK_DY = 4;   // structural: blocks up or down that still count as "back"

    /** At the back-to place (within its near), or none known. */
    static boolean backNear(Blackboard bb) {
        if (!(bb.fact(BACK_FACT) instanceof BackTo t) || bb.in.pos == null || bb.in.pos.length < 3) return false;   // structural: x y z
        int[] p = bb.in.pos;
        long dx = p[0] - t.x(), dz = p[2] - t.z();
        // review: flat distance (the walk's near is flat) with a few blocks up or down (m0j on a step, in a hole)
        return dx * dx + dz * dz <= (long) (t.near() + 1) * (t.near() + 1) && Math.abs(p[1] - t.y()) <= BACK_DY;
    }

    /**
     * Judgment step 5 (plans/judgment.md build order 5): the heal helper. Runs only when the task stack pushes it at a
     * step end (HeartForecast): eat first when the bar is under 18 (the game heals only at 18 and over), then wait for the
     * hearts; met at {@code judge.healTo}.
     */
    public static Desire heal() {
        RunJob job = new RunJob(Brain.HEAL_HELPER + ".job", TaskKind.WAIT, bb -> {
            if (!(bb.fact(Brain.HEAL_FACT) instanceof io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Verdict v)) return null;
            List<Step> steps = new ArrayList<>();
            if (v.call() == io.github.mojolowjo.entropybot.aa.judge.HeartForecast.Call.EAT_WAIT) {
                // review (step 5): one bite may leave the bar under 18 (no regeneration): eat until the bag's best food reaches it
                List<Double> bites = new ArrayList<>();
                for (var e : bb.in.bag.entrySet()) {
                    double nu = io.github.mojolowjo.entropybot.aa.brain.FoodModel.nutritionOf(e.getKey());
                    if (nu > 0 && e.getValue() != null) for (int i = 0; i < e.getValue(); i++) bites.add(nu);
                }
                bites.sort(java.util.Comparator.reverseOrder());
                double bar = bb.in.food;
                for (double nu : bites) {
                    if (bar >= io.github.mojolowjo.entropybot.aa.judge.HeartForecast.REGEN_FOOD) break;
                    steps.add(new Step.Eat());
                    bar += nu;
                }
                if (steps.isEmpty()) steps.add(new Step.Eat());   // the bag's food was not read: one meal, the forecast asks again
            }
            steps.add(new Step.Wait((int) Math.ceil(Math.max(1, v.waitS()))));   // structural: at least one second
            bb.port.log("heal: " + v.why());
            return JobPort.TaskSpec.steps(TaskKind.WAIT, steps, "heal");
        });
        return new Desire(Brain.HEAL_HELPER, Desire.Kind.UPKEEP, job,
                bb -> bb.in.health < io.github.mojolowjo.entropybot.aa.judge.HeartForecast.healTo() ? 1 : -1)
                .met(bb -> bb.in.health >= io.github.mojolowjo.entropybot.aa.judge.HeartForecast.healTo());
    }

    private static boolean lineFires(Blackboard bb) {
        return bb.fact(Brain.LINE_FACT) instanceof io.github.mojolowjo.entropybot.aa.judge.DeathLine.Verdict v && v.fires();
    }

    /** The new brain: the owner's orders (added as they come) and the stack's helpers: food, the death line's way out, heal. */
    public static Brain build(List<Need> rungs) {
        List<Desire> ds = new ArrayList<>();
        for (Need r : rungs) ds.add(need(r));
        ds.add(safe());             // judgment step 4: the death line's way out
        ds.add(heal());             // judgment step 5: heal at a step end when hearts are low
        ds.add(clean());            // judgment 7: a finished line cleans up first
        ds.add(back());             // judgment 6d: a finished line comes back to m0j, the spot or the main chest
        Brain brain = new Brain("brain", "the task stack", ds.toArray(new Desire[0]));
        for (Need r : rungs) r.bindFailures(brain.failures);          // the pickers' and the Ways rows' memories
        return brain;
    }
}
