package io.github.mojolowjo.entropybot.nav.drive;

import java.util.ArrayList;
import java.util.List;

/**
 * Sim view (m0j 2026-11-29: "Can we visualize what the simulation looks like before it decides which one to do? For
 * moving?"): what the two ghosts tried, kept for {@code SimShowRender} to draw while {@code aa nav show} is on.
 * <ul>
 *   <li>The steerer's last test: each key choice's ghost path for its try ({@link Try}), which one the steerer holds,
 *       and whether a try hurt. A new test replaces the last; it fades {@link #STEER_KEEP} ticks after the last one.</li>
 *   <li>The route checker's part: the planned cells, the ghost's flight over them, and its verdict.</li>
 * </ul>
 * Fed on the game thread (GhostSteer, RouteCheck, DriveLive), read on the render thread: each publish swaps in a new
 * immutable list, so a frame never sees a half-built one. Nothing is kept while it is off.
 *
 * <p>Pure (JUnit: SimShowTest). Loader notes: none; the drawing is {@code SimShowRender}.
 */
final class SimShow {
    private SimShow() {}

    /** One key choice's try: its name, the ghost's feet tick by tick (x, y, z triples), and whether it hurt. */
    record Try(String name, double[] points, boolean hurt) {
        int size() { return points.length / 3; }
    }

    /** The steerer's last test: the tries, the choice it holds after it, and the game tick it came. */
    record Test(List<Try> tries, String held, long tick) {}

    /** The route checker's part: the planned cells (x, y, z triples), the ghost's flight, its verdict (null while flying). */
    record Route(int[] cells, double[] flight, String verdict, boolean refused) {}

    /** A steerer test stays drawn this many game ticks after the last one (it re-tests every 2 while steering). */
    static final int STEER_KEEP = 10;                                          // structural: half a second (2.5 s in show slow), gone soon after steering stops
    /** The most ghost points kept for one route part (a part is at most a few hundred ticks). */
    static final int MAX_FLIGHT = 2000;                                        // structural: a memory cap, not a tuning

    static volatile boolean on;
    static volatile Test test;
    static volatile Route route;
    private static long tick;

    // ---- the steerer's tries, built by GhostSteer between two publishes ----
    private static final List<Try> building = new ArrayList<>();
    private static String tryName;
    private static boolean tryHurt;
    private static double[] tryPts = new double[48];
    private static int tryN;

    /** On or off; off forgets everything drawn. */
    static void set(boolean v) {
        on = v;
        test = null;
        route = null;
        trip = null;
        building.clear();
        tryName = null;
    }

    /** A game tick passed (the steerer's fan fades by these). */
    static void tick() {
        tick++;
        Test t = test;
        if (t != null && tick - t.tick() > STEER_KEEP) test = null;
    }

    /** GhostSteer.reset: a new try starts from the real body. */
    static void tryStart() {
        if (!on) return;
        closeTry();
        tryName = "";
        tryHurt = false;
        tryN = 0;
    }

    /** GhostSteer.step: the ghost's feet after one tick of this choice. */
    static void tryPoint(String choice, double x, double y, double z, boolean hurt) {
        if (!on || tryName == null) return;
        tryName = choice;
        tryHurt |= hurt;
        if (tryN * 3 + 3 > tryPts.length) tryPts = java.util.Arrays.copyOf(tryPts, tryPts.length * 2);
        tryPts[tryN * 3] = x;
        tryPts[tryN * 3 + 1] = y;
        tryPts[tryN * 3 + 2] = z;
        tryN++;
    }

    private static void closeTry() {
        if (tryName != null && tryN > 0) building.add(new Try(tryName, java.util.Arrays.copyOf(tryPts, tryN * 3), tryHurt));
        tryName = null;
        tryN = 0;
    }

    /** DriveLive after the pilot's tick: the tries since the last call become the drawn test, with the held choice. */
    static void publishTest(String held) {
        if (!on) return;
        closeTry();
        if (building.isEmpty()) return;
        test = new Test(List.copyOf(building), held, tick);
        building.clear();
    }

    private static double[] flight = new double[96];
    private static int flightN;

    /** Steer-only trip: the ghost body's track, what the trip is doing, and the frame the real body plays (-1: planning). */
    record Trip(double[] track, String state, int at) {}

    static volatile Trip trip;

    /** GhostRollout after a body tick: the tries the steerer ran for it (closed and taken; empty when it held). */
    static List<Try> takeTries() {
        closeTry();
        List<Try> l = List.copyOf(building);
        building.clear();
        return l;
    }

    /** DriveLive on a steer-only trip: the ghost body's track so far and the trip's state. */
    static void trip(List<double[]> track, String state, int at) {
        if (!on) return;
        double[] t = new double[track.size() * 3];
        for (int i = 0; i < track.size(); i++) System.arraycopy(track.get(i), 0, t, i * 3, 3);
        trip = new Trip(t, state, at);
    }

    /** A fan to draw now (a steer-only trip shows the tries kept with the frame being played or planned). */
    static void fan(List<Try> tries, String held) {
        if (!on || tries.isEmpty()) return;
        test = new Test(tries, held, tick);
    }

    /** RouteCheck.start: a new part (its planned cells); the flight starts empty. */
    static void routeStart(int[] cells) {
        if (!on) return;
        flightN = 0;
        route = new Route(cells, new double[0], null, false);
    }

    /** RouteCheck's ghost after one tick (drawn from the next {@link #routeFlush}). */
    static void routePoint(double x, double y, double z) {
        if (!on || route == null || flightN >= MAX_FLIGHT) return;
        if (flightN * 3 + 3 > flight.length) flight = java.util.Arrays.copyOf(flight, flight.length * 2);
        flight[flightN * 3] = x;
        flight[flightN * 3 + 1] = y;
        flight[flightN * 3 + 2] = z;
        flightN++;
    }

    /** The end of RouteCheck's game tick: the flight so far becomes the drawn one (one copy a tick). */
    static void routeFlush() {
        Route r = route;
        if (!on || r == null || r.flight().length == flightN * 3) return;
        route = new Route(r.cells(), java.util.Arrays.copyOf(flight, flightN * 3), r.verdict(), r.refused());
    }

    /** RouteCheck's verdict on the part (pass, refuse with the reason, flown, unchecked). */
    static void routeVerdict(String verdict, boolean refused) {
        Route r = route;
        if (!on || r == null || r.verdict() != null) return;
        route = new Route(r.cells(), java.util.Arrays.copyOf(flight, flightN * 3), verdict, refused);
    }
}
