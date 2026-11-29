package io.github.mojolowjo.entropybot.nav.steer;

import java.util.Locale;

/**
 * Ghost steering S1 (plan to-do/nav-steer.md, m0j 2026-11-27: "simulate the action before doing it"): picks the keys for
 * the next few ticks by trying each {@link Choice#OPTIONS option} on a {@link Sim} for {@code horizon} ticks and keeping
 * the best {@link Score}. It faces the target every tick (an option's {@code turn} is added to that), re-tests every
 * {@code every} ticks, and keeps a new choice at least {@code hold} ticks unless the held one now hurts, so it does
 * not flip-flop. It never acts on an untested choice: when the budget cuts a test short, the options not tried in full
 * are left out, and when none was, it holds the last choice (counted as a cut).
 *
 * <p>It gives up, with a reason, when the real body has not got {@code progress} blocks closer to the aim for
 * {@code giveUpTicks} ticks. It says "arrived" once the feet are in a target cell. Progress is the straight distance to
 * the aim, so a detour that leads away from it for longer than that gives up: the steerer is for the next move's cells
 * (the route's A* does the long way round), and S2 hands it a near aim.
 *
 * <p>Pure (JUnit: SteererTest). Loader notes: none; S2 feeds it the ghost player and the real feet.
 */
public final class Steerer {
    /** May the steerer run one more sim tick now? The live one stops at the per-tick ms budget. */
    @FunctionalInterface
    public interface Budget {
        boolean more();

        Budget NONE = () -> true;
    }

    public enum Status { STEERING, ARRIVED, GAVE_UP }

    /** This tick's answer: the keys, the facing, and why. */
    public record Decision(Choice choice, float yaw, Status status, String why) {}

    private final SteerConfig cfg;
    private Option held;
    private boolean heldHurts;
    private int heldTicks, sinceTest, stillTicks;
    /** Ticks into the held option (its keys change at its switch tick); heldTicks counts since it was picked, for the hold. */
    private int optTick;
    private double best = Double.MAX_VALUE;
    private long tests, tries, cuts, switches, lookups;
    /** Scenario library: asked first when set (null: the search only). */
    private ScenarioBook book;

    /** Sets the scenario book the steerer asks first and fills (null: none). */
    public void book(ScenarioBook b) {
        this.book = b;
    }
    private String last = "none yet";

    public Steerer(SteerConfig cfg) {
        this.cfg = cfg;
    }

    /** Starts afresh for a new target (the progress clock and the held choice). */
    public void restart() {
        held = null;
        heldHurts = false;
        heldTicks = sinceTest = stillTicks = optTick = 0;
        best = Double.MAX_VALUE;
    }

    /** One game tick: the real feet at (x, y, z), heading for {@code t}, trying options on {@code sim}. */
    public Decision tick(double x, double y, double z, Target t, Sim sim, Budget budget) {
        if (t.holds(x, y, z)) return new Decision(Choice.STILL, yawTo(x, z, t), Status.ARRIVED, "feet in a target cell");
        double d = t.distance(x, y, z, cfg.upWeight());
        if (d < best - cfg.progress()) {
            best = d;
            stillTicks = 0;
        } else if (++stillTicks > cfg.giveUpTicks()) {
            return new Decision(Choice.STILL, yawTo(x, z, t), Status.GAVE_UP, String.format(Locale.ROOT,
                    "no choice got closer than %.1f blocks for %d ticks (feet at %.1f %.1f %.1f, last: %s)", best, stillTicks, x, y, z, last));
        }
        heldTicks++;
        optTick++;
        if (held == null || ++sinceTest >= cfg.every()) test(t, sim, budget);
        Choice c = held == null ? Choice.STILL : held.at(optTick);
        return new Decision(c, yawTo(x, z, t) + c.turn(), Status.STEERING, last);
    }

    private void test(Target t, Sim sim, Budget budget) {
        sinceTest = 0;
        tests++;
        Option rest = held == null ? null : held.from(optTick);           // what is left of the held option from now
        java.util.List<Option> base = new java.util.ArrayList<>();
        for (Choice o : Choice.OPTIONS) base.add(Option.of(o));
        if (rest != null && !base.contains(rest)) base.add(rest);
        Tried r = new Tried(rest);
        // scenario library (m0j 2026-11-29): the try that got there from a spot like this one goes first; if the ghost
        // gets there with it again, that is the pick and the search is skipped
        Scene.Spot spot = book == null ? null : sim.spot(t);
        r.capture = spot != null;
        boolean lookedUp = false, whole = true;
        for (ScenarioBook.Entry e : book == null ? java.util.List.<ScenarioBook.Entry>of() : book.find(spot)) {
            whole = r.run(java.util.List.of(e.option()), t, sim, budget);
            if (!whole) break;
            if (r.lastRaw < 0) {                                               // the ghost got there with it again: that is the pick
                book.hit(e);
                lookedUp = true;
                break;
            }
            book.miss(e);
        }
        if (whole && !lookedUp) whole = r.run(base, t, sim, budget);
        if (whole && !lookedUp && cfg.refine() && r.pick != null) {
            // finer tries (m0j 2026-11-29): the best few plain choices again, letting go or braking partway through
            java.util.List<Option> top = r.best(cfg.refineTop());
            java.util.List<Option> fine = new java.util.ArrayList<>();
            for (Option o : top) {
                if (!o.single()) continue;
                for (int at = cfg.refineStep(); at < cfg.horizon(); at += cfg.refineStep()) {
                    for (Choice then : Choice.THEN) if (!then.equals(o.first())) fine.add(new Option(o.first(), at, then));
                }
            }
            whole = r.run(fine, t, sim, budget);
        }
        if (!whole) cuts++;
        if (whole && !lookedUp && spot != null && r.pick != null && r.pickRaw < 0) book.put(spot, r.pick, r.touched.get(r.pick));   // it got there: keep it, with what it touched
        if (lookedUp) lookups++;
        if (r.pick == null) {
            last = "budget cut before any try; holding " + (held == null ? "still" : held.name());
            return;
        }
        // a held choice left out by a cut keeps its hold (it was tried in full before); review of S1
        boolean mayChange = held == null || heldTicks >= cfg.hold() || (r.heldTried && heldHurts);
        if (!r.pick.equals(rest) && mayChange) {
            held = r.pick;
            heldHurts = r.pickHurts;
            heldTicks = 0;
            optTick = 0;
            switches++;
        } else if (r.pick.equals(rest)) {
            held = rest;                                                       // the same keys, counted from now
            optTick = 0;
        }
        String score = r.pick.equals(held) ? String.format(Locale.ROOT, "%.2f", r.pickRaw)
                : r.heldTried ? String.format(Locale.ROOT, "%.2f, held over %s", r.heldScore, r.pick.name()) : "untried this time, held";
        last = String.format(Locale.ROOT, "%s (score %s, %d of %d tried)", held.name(), score, r.full, r.total);
    }

    /** One test's tries and the best so far. */
    private final class Tried {
        final Option rest;
        Option pick;
        double pickScore = Double.MAX_VALUE, pickRaw, heldScore = Double.MAX_VALUE;
        boolean pickHurts, heldTried;
        int full, total;
        final java.util.List<Option> order = new java.util.ArrayList<>();
        final java.util.List<Double> scores = new java.util.ArrayList<>();
        /** Scenario library: keep the cells each try that got there touched; the last try's raw score. */
        boolean capture;
        final java.util.Map<Option, int[]> touched = new java.util.HashMap<>();
        double lastRaw;

        Tried(Option rest) {
            this.rest = rest;
        }

        /** Tries each option in full; false when the budget cut one short (it and the rest are left out). */
        boolean run(java.util.List<Option> opts, Target t, Sim sim, Budget budget) {
            total += opts.size();
            for (Option o : opts) {
                sim.reset();
                sim.label(o.name());
                int reachedAt = -1, n = 0;
                while (n < cfg.horizon() && reachedAt < 0) {
                    if (!budget.more()) break;
                    Choice c = o.at(n);
                    sim.step(c, yawTo(sim.x(), sim.z(), t) + c.turn());
                    n++;
                    if (t.holds(sim.x(), sim.y(), sim.z())) reachedAt = n;
                }
                if (n < cfg.horizon() && reachedAt < 0) return false;        // cut short: this and the rest are untried
                if (reachedAt > 0 && cfg.settle() > 0) {
                    // cloud pillar course: a sprint jump's feet passed through the landing cell and flew on past it,
                    // scored as there; a reach counts only if the feet are still in a target cell settle ticks later
                    for (int k = 0; k < cfg.settle(); k++) {
                        if (!budget.more()) return false;
                        Choice c = o.at(n);
                        sim.step(c, yawTo(sim.x(), sim.z(), t) + c.turn());
                        n++;
                    }
                    if (!t.holds(sim.x(), sim.y(), sim.z())) reachedAt = -1;
                }
                full++;
                tries++;
                double s = Score.of(reachedAt, t.distance(sim.x(), sim.y(), sim.z(), cfg.upWeight()), sim.hurt(), sim.air(), cfg);
                lastRaw = s;
                if (capture && s < 0) touched.put(o, sim.touched());
                order.add(o);
                scores.add(s);
                if (o.equals(rest)) {
                    heldTried = true;
                    heldScore = s;
                    heldHurts = sim.hurt();
                    s -= cfg.keepBonus();
                }
                if (s < pickScore) {
                    pickScore = s;
                    pickRaw = o.equals(rest) ? heldScore : s;
                    pick = o;
                    pickHurts = sim.hurt();
                }
            }
            return true;
        }

        /** The {@code k} best single options tried so far. */
        java.util.List<Option> best(int k) {
            java.util.List<Integer> idx = new java.util.ArrayList<>();
            for (int i = 0; i < order.size(); i++) if (order.get(i).single()) idx.add(i);
            idx.sort(java.util.Comparator.comparingDouble(scores::get));
            java.util.List<Option> out = new java.util.ArrayList<>();
            for (int i = 0; i < Math.min(k, idx.size()); i++) out.add(order.get(idx.get(i)));
            return out;
        }
    }

    /** The facing from (x, z) toward the target's aim point (the game's yaw: 0 = south, +z; LookMath.toward's form). */
    static float yawTo(double x, double z, Target t) {
        double dx = t.x() - x, dz = t.z() - z;
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    /** The counters for {@code aa nav status}. */
    public String status() {
        return String.format(Locale.ROOT, "steer: %d tests (%d from the scenario book), %d tries, %d cut short, %d switches; last %s", tests, lookups, tries, cuts, switches, last);
    }

    /** The option held now (its name names the whole try, two parts included), or null. */
    public Option held() { return held; }
    public long cuts() { return cuts; }
    public long switches() { return switches; }
}
