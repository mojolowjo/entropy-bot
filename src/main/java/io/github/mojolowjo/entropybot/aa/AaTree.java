package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Condition;
import io.github.mojolowjo.entropybot.aa.core.GuardSelector;
import io.github.mojolowjo.entropybot.aa.core.JobPort;
import io.github.mojolowjo.entropybot.aa.core.MemoryFallback;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.RunJob;
import io.github.mojolowjo.entropybot.aa.core.Status;
import io.github.mojolowjo.entropybot.aa.core.TaskKind;

import java.util.List;

/**
 * AA v0 (AA_PLAN 1): the tree, built in Java (no tree file). ROOT = GuardSelector over the TASK SLOT (MemoryFallback;
 * the danger guard that paused it for the air, lava and creeper reflexes went with them, m0j 2026-11-28): [2a] the owner's
 * order (adopted: a job the owner started runs in the slot until it ends), [2b] the brain (the task stack: the owner's
 * {@code aa want} / {@code aa build} orders and their helpers). m0j 2026-12-16: the old needs ladder and the idle options
 * are gone with the old brain. {@link #mermaid()} exports the static tree for the docs; node ids are stable for the snapshot.
 *
 * <p>Pure (JUnit: AaTreeTest). Loader notes: none.
 */
public final class AaTree {
    public final GuardSelector root;
    public final MemoryFallback slot;
    /** The brain: the task stack's desire list (the orders and their helpers). */
    public final io.github.mojolowjo.entropybot.aa.brain.Brain brain;

    private AaTree(GuardSelector root, MemoryFallback slot, io.github.mojolowjo.entropybot.aa.brain.Brain brain) {
        this.root = root;
        this.slot = slot;
        this.brain = brain;
        brain.optionOf = d -> d.node instanceof Need n && n.picker() != null ? n.picker().chosenId() : null;
    }

    public static AaTree build() {
        AaTree[] self = new AaTree[1];
        // m0j 2026-11-28 (to-do/no-reflexes.md): no danger guard. It paused the slot while the air, lava and creeper
        // reflexes moved the bot; they are gone, so nothing would move it. The death line (the task stack) cuts in instead.
        // [2a] the owner's order: adopted while a job that is not AA's runs
        Node owner = new Node("owner", "the owner's order (a job of the owner's runs)") {
            private String seen;
            private long since;

            @Override protected Status run(Blackboard bb) {
                if (seen == null) {
                    if (bb.in.otherJob == null) return fail("no order of the owner's");
                    seen = bb.in.otherJob;
                    since = bb.clock.now();
                    bb.tracer.decision(bb.clock.now(), "owner", TaskKind.OWNER, seen, "the owner's order runs in the slot");
                    bb.port.log("owner's job in the slot: " + seen);
                }
                if (bb.in.otherJob != null) return Status.RUNNING;
                bb.tracer.outcome(bb.clock.now(), "done");
                bb.port.log("owner's job ended after " + (bb.clock.now() - since) / 1000 + "s: " + seen);  // structural: milliseconds per second
                seen = null;
                return Status.SUCCESS;
            }

            @Override public void halt(String why) { seen = null; }
        };

        // the new brain (m0j 2026-12-16): the task stack; the old idle options and upkeep rungs are gone
        io.github.mojolowjo.entropybot.aa.brain.Brain brain = AaDesires.build(AaDesires.needs());
        MemoryFallback slot = new MemoryFallback("slot", "the task slot", owner, brain);
        GuardSelector root = new GuardSelector("root", "AA",
                new GuardSelector.Branch(new Condition("slot?", "always", bb -> true), slot));
        self[0] = new AaTree(root, slot, brain);
        return self[0];
    }

    /** One tick from the root. */
    public Status tick(Blackboard bb) {
        bb.tracer.beginTick();
        Status s = root.tick(bb);
        bb.tracer.counts.ticks++;
        return s;
    }

    /** Who drives: "owner" (a job of the owner's), "orders" (an aa want / aa build order), "helper" (on the stack) or "none". */
    public String driver() {
        Node r = slot.runningChild();
        if (r == null) return "none";
        if (r == brain) {
            var d = brain.runningDesire();
            return d == null ? "none" : d.kind == io.github.mojolowjo.entropybot.aa.brain.Desire.Kind.OWNER ? "orders" : "helper";
        }
        return r.id;
    }

    /** Status: there is no danger guard any more (the death line on the task stack cuts in). */
    public String dangerWhy() { return "no guard (the death line decides)"; }

    /** The owner's order may preempt a brain task (AA_PLAN 14 Q1 yes). */
    public boolean preemptForOwner(Blackboard bb, String verb) {
        Node r = slot.runningChild();
        if (r == null || r.id.equals("owner")) return false;
        slot.preempt("preempted by owner: " + verb);
        bb.tracer.counts.preempts++;
        bb.port.log("preempted for the owner's " + verb);
        return true;
    }

    /** Every node, depth first. */
    public List<Node> nodes() {
        List<Node> out = new java.util.ArrayList<>();
        root.walk(out::add);
        return out;
    }

    /** The static tree as Mermaid (for the docs). */
    public String mermaid() {
        StringBuilder b = new StringBuilder("graph TD\n");
        root.walk(n -> {
            b.append("  ").append(mid(n.id)).append("[\"").append(n.id).append(": ").append(n.label.replace("\"", "'")).append("\"]\n");
            for (Node c : n.children()) b.append("  ").append(mid(n.id)).append(" --> ").append(mid(c.id)).append('\n');
        });
        return b.toString();
    }

    private static String mid(String id) { return id.replaceAll("[^A-Za-z0-9]", "_"); }
}
