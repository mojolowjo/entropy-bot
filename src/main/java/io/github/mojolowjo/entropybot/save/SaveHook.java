package io.github.mojolowjo.entropybot.save;

/**
 * Save points: what the brain, the step machine and our nav tell the save points about (plans/save-points.md section 6). One
 * static ear, null outside a game with save points on: every call is then a field read. Said where the thing itself is said,
 * so a trouble is never read back out of a log line. An ear that throws is the save points' problem, never the brain's.
 *
 * <p>Pure (JUnit: SaveRulesTest). Loader notes: none.
 */
public final class SaveHook {
    private SaveHook() {}

    /** What is told. */
    public interface Ear {
        /** Trouble of {@code kind} ("walk", "step", "parked", "stuck", "danger", "died"): what and why; the order or null. */
        void trouble(String kind, String why, String order);
        /** A step of a plan starts. */
        void stepStarts(String step, boolean walk);
        /** The running plan was swapped for another. */
        void planChanged(String order);
    }

    private static volatile Ear ear;

    public static void ear(Ear e) { ear = e; }

    public static void trouble(String kind, String why, String order) { tell(e -> e.trouble(kind, why == null ? "" : why, order)); }

    public static void stepStarts(String step, boolean walk) { tell(e -> e.stepStarts(step, walk)); }

    public static void planChanged(String order) { tell(e -> e.planChanged(order)); }

    private static void tell(java.util.function.Consumer<Ear> what) {
        Ear e = ear;
        if (e == null) return;
        try {
            what.accept(e);
        } catch (RuntimeException x) {
            io.github.mojolowjo.entropybot.Quiet.warn("SaveHook: the save points could not take what they were told", x);
        }
    }
}
