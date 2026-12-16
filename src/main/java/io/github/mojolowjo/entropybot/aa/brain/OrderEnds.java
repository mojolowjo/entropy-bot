package io.github.mojolowjo.entropybot.aa.brain;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;

/**
 * sim (owner 2026-11-09, "simulate the parts we need"): the goals tick's pass over the orders, moved out of
 * {@code commands.AaRuntime.goalsTick} as it was so the order-line tests run the same sequence with no game: the met
 * orders leave (their "got" said, their deposit weighed), the honest-loop parks whose facts changed try once more
 * ({@link Goals#retryLoopParks}), the all-parked line is said ({@link Goals#parkedTick}), and then, after every un-park of
 * the pass, each open order's deposit is swept ({@link LineDeposits#sweep}). The game side's own parts come back through {@link Hooks}. No Minecraft or Baritone types.
 * Loader notes: none.
 */
public final class OrderEnds {
    private OrderEnds() {}

    /** The runtime's side of the pass. */
    public interface Hooks {
        /**
         * 0.39.z77 answers (1): a met order whose desire still runs its batch's playbook - the runtime keeps it and its
         * desire stays until that run ends. True: carried on (its desire is not removed here).
         */
        boolean carriesOn(Goals.Goal g);

        /** The order's "got N item (goal n done)" line: logged and whispered. */
        void got(String msg);

        /** A deposit answer to say and act on (null or a null text: nothing). */
        void deposit(LineDeposits.Out out);
    }

    /**
     * Merge review 2026-11-25 (2, serious): the goals pass has nothing to do - no goal among the goals AND nothing owed.
     * The deposit goal is only added by {@link #depositSync}, so a line that came due with no goal left (the owner dropped
     * the line's last open -d order after its others were met) must still reach it; the runtime's goals tick and the
     * order-line replays ask this one test.
     */
    public static boolean idle(Blackboard bb, LineDeposits deposits) {
        return Goals.of(bb).isEmpty() && deposits.owed().isEmpty();
    }

    /**
     * {@code mainAt}: the main chest's cell as text, null: none set. {@code underGround}: the feet are under the surface
     * depth. {@code reachedWhy}: the caller's words for a met order's desire leaving the brain (the runtime's log text;
     * NoChainTextTest keeps such literals out of aa/).
     */
    public static void tick(Blackboard bb, Brain brain, LineDeposits deposits, String mainAt, boolean underGround, String reachedWhy, Hooks h) {
        var goals = Goals.of(bb);
        // lost-after-done (tester-2 w064): a met -d order whose amount the bag no longer holds, its deposit still owed, is
        // open again and priced like any order (read from the bag; a death, a drop, anything). Before the done check, so a
        // line never ends on a bag that lost a finished order's amount
        if (bb.in != null && bb.in.bag != null)
            for (var e : deposits.lostAfterDone(bb.in.bag)) {
                Goals.Goal g = e.getKey();
                if (Goals.reopen(bb, g)) {
                    // merge review 2026-11-25 (7): put back with no stop (Goals.reopen); the brain's holds on it go too, so
                    // the planner prices the rest as the REOPENED line says
                    brain.failures.forget(g.id());
                    brain.add(io.github.mojolowjo.entropybot.aa.AaDesires.ownerGoal(g));
                } else {
                    // merge review 2026-11-25 (3, 5; rule 7): a newer order of the same item holds the key, so the old one
                    // cannot be among the goals again and nothing would ever end it on its line (aa cancel finds goals
                    // only): it leaves its line as an order placed again does (LineDeposits.replaced) - the line ends
                    // now when it was its last open order, else when the others end; both said
                    h.deposit(new LineDeposits.Out(LineDeposits.Kind.NOTED, g.r.key() + " was done and the bag lost its amount, but a newer order of " + g.r.key()
                            + " is among the goals: it is not put back and leaves its line", null));
                    h.deposit(deposits.replaced(g, bb.in.bag, mainAt));
                    continue;
                }
                h.deposit(e.getValue());
            }
        for (var g : Goals.done(bb)) {
            if (!h.carriesOn(g)) brain.remove(g.id(), reachedWhy);
            if (g.helper) continue;                                             // judgment step 5 review: a helper's goal is no order of the owner's
            h.got("got " + Goals.have(Goals.free(bb, g), g) + " " + g.r.key() + " (goal " + g.n + " done)");
            h.deposit(deposits.weigh(g, "done", bb.in.bag, mainAt));                // helper: the bag to the main chest
        }
        // wait-not-park (audit A1): an order whose run ended while it waited on an answer runs again when the answer landed
        Goals.retryWaits(bb, brain.failures);
        // 0.39.z70 (R1 = c): said by Goals (log + whisper); job-lookup: the brain's hold on a retried order is forgotten
        Goals.retryLoopParks(bb, brain.failures);
        // 0.39.z77 climb (run CM 17:43-17:48, rule 7): every order parked - under ground the waiting ones try the climb way once,
        // and the all-parked line (each park and its wake) is said once; said by Goals (log + whisper)
        boolean busy = brain.runningDesire() != null || (bb.in != null && bb.in.otherJob != null);   // one value for parkedTick and stillChanges
        Goals.parkedTick(bb, underGround, brain.failures, busy);
        // helper: the bag of an order stopped for good goes to the chest too; an order that woke is weighed again at its
        // end; parked-holds (owner 2026-11-23): a stopped order that can still wake holds its line's deposit (said once).
        // un-park first (tester-1 w006, 2026-11-22: torch weighed "stopped" at 04:34:10.244 and the line went due; at
        // 04:34:10.249, in this same pass, the climb retry un-parked both orders): the sweep runs after every un-park of
        // this pass (the waits, the loop parks, the climb retry and the look-around), so an order running again is never
        // weighed as stopped
        // hold-bound (owner 2026-11-24): a hold lasts only while something its park waits on can still change
        // job-hold-sight (worlds run 4 w044): and while a parked order's new source can still be seen from here (the sight fact)
        // job-hold-sight review 3: and while a parked order's wake is priced on the planner worker (the port has it in flight)
        var open = Goals.of(bb);
        long sight = bb.in == null ? Long.MAX_VALUE : bb.in.sightAtMs;
        java.util.function.Predicate<Goals.Goal> pricing = o -> BatchWay.pricing(bb, o);
        for (var g : goals)
            if (!g.depositGoal) h.deposit(deposits.sweep(       // deposit-goal: the deposit goal is no -d order: nothing of it is weighed
                    g, bb.in.bag, mainAt, Goals.stillChanges(open, g, underGround, busy, bb.in != null && Goals.worldClimb(bb, g), sight, pricing)));
    }

    /**
     * deposit-goal plan, stage 3 (piece 4; owner 2026-11-23: the line's deposit is a planned, priced goal): keeps the
     * deposit goal in step with the one owed store ({@link LineDeposits#owed}). Something owed and no deposit goal: the
     * goal is added ({@link Goals#addDeposit}) with its desire; nothing owed and a deposit goal: it leaves with its desire
     * (the put reached the chest, or a wake took the deposit back). Each said (rule 7). Called after {@link #tick} (the
     * runtime's goals pass since stage 4, the simulator's and OrderLineSim's).
     */
    public static void depositSync(Blackboard bb, Brain brain, LineDeposits deposits, Hooks h) {
        var owed = deposits.owed();
        Goals.Goal g = Goals.depositGoal(bb);
        // review 4 (point 1): parked on the main chest's hold - runs again once the hold lifted (the owner's word, a new main
        // chest, room seen, the block a container again); said once (rule 7). While it holds, nothing wakes it
        if (g != null && g.chestHeld && g.parked != null && !owed.isEmpty() && !(MainChest.of(bb) instanceof MainChest.Held)) {
            String line = "the line's deposit runs again: the main chest's hold is lifted (it stopped on: " + g.parked + ")";
            g.parked = null;
            g.chestHeld = false;
            g.park = null;
            g.loopPark = null;
            g.wakeSaid = null;
            g.tries.clear();
            g.triedOn.clear();     // todo 7 (d)
            brain.failures.forget(g.id());           // the chest's held keys of the failed puts go with the hold
            bb.port.log(line);
            bb.port.tellOwner(line);
        }
        if (!owed.isEmpty() && g == null) {
            g = Goals.addDeposit(bb, bb.clock == null ? 0 : bb.clock.now());
            g.depositPutsAtStart = deposits.putsReached();
            brain.add(io.github.mojolowjo.entropybot.aa.AaDesires.ownerGoal(g));
            h.deposit(new LineDeposits.Out(LineDeposits.Kind.NOTED, "the line's deposit of " + io.github.mojolowjo.entropybot.aa.moves.Step.Deposit.onlyText(owed) + " is a goal now", null));
        } else if (owed.isEmpty() && g != null) {
            final Goals.Goal gone = g;
            Goals.of(bb).removeIf(x -> x == gone);
            // short-wake: "nothing is owed now" only when no -d order is open; a wake opened the line again, its deposit follows
            var open = deposits.openOrders();
            String why = deposits.putsReached() > g.depositPutsAtStart ? "in the chest"
                    : open.isEmpty() ? "taken back (nothing is owed now)"
                    : "taken back (the line is open again: its deposit follows when " + String.join(", ", open) + (open.size() == 1 ? " ends)" : " end)");
            brain.remove(g.id(), "the line's deposit: " + why);
            h.deposit(new LineDeposits.Out(LineDeposits.Kind.NOTED, "the line's deposit goal ended: " + why, null));
        }
    }
}
