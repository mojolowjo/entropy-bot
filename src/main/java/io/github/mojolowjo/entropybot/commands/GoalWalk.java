package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.nav.drive.DriveLive;
import io.github.mojolowjo.entropybot.nav.drive.Trip;
import io.github.mojolowjo.entropybot.nav.drive.TripAsk;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalComposite;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalGetToBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalLevel;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalUnderSky;
import io.github.mojolowjo.entropybot.nav.search.goals.HasGoalPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;

import java.util.List;

/**
 * Off-baritone step 1f: one walk to a goal, held by the step that asked for it (dig down, up to the surface, the climb, the
 * first walk to a vein, a deposit, a trail leg). Our nav drives it; a walk that fails says why and never goes to Baritone. It
 * knows its trip by number, so it never reads another walk's result. While steps that are not moved yet still leave Baritone
 * driving, the start waits up to {@link #HANDOVER_MS} for it to let go. Every end is one log line. Game thread only.
 * Pure but {@link #LIVE} (JUnit: GoalWalkTest, a fake {@link Car}). Loader notes: vanilla {@code LocalPlayer} for the feet.
 */
public final class GoalWalk {
    private static final Logger LOG = LogUtils.getLogger();

    /** structural: how long a start waits for Baritone to let go; goes with Baritone (off-baritone step 9). */
    static final long HANDOVER_MS = 2000;

    public enum State { RUNNING, ARRIVED, ENDED }

    /**
     * Why it ended. NO_WAY: the search saw every way there is; NOT_KNOWN: it ran out of time, nodes or loaded chunks first;
     * MOVE_FAILED: a move did not come off; NOT_ALLOWED: the guard refused; GAVE_UP: no progress; STOPPED: a pause, a danger
     * trip, a cancel or another walk (no failure of the walk); WORLD_GONE; ERROR.
     */
    public enum Kind { NO_WAY, NOT_KNOWN, MOVE_FAILED, NOT_ALLOWED, GAVE_UP, STOPPED, WORLD_GONE, ERROR }

    /** The end of a walk that did not arrive: its kind, the reason and the feet (null: no player). */
    public record End(Kind kind, String why, int[] feet) {
        /** "no way (every way seen) at 10 64 0". */
        public String text() { return words(kind) + " (" + why + ")" + (feet == null ? "" : " at " + Jobs.fmt(feet)); }
    }

    /**
     * What is asked: the goal, the one it is priced with and searched first when that is another (null: the goal), the cell for
     * the lines (null: none), and whether the route may break and place blocks.
     */
    public record Ask(Goal goal, Goal first, int[] to, boolean breaks, boolean places, double airWork) {
        public Ask(Goal goal, Goal first, int[] to, boolean breaks, boolean places) { this(goal, first, to, breaks, places, 0); }

        /** Stand by the block at {@code c}. */
        public static Ask beside(BlockPos c) { return new Ask(new GoalGetToBlock(c), null, cell(c), true, true); }

        /** The feet end in the cell {@code c}. */
        public static Ask into(BlockPos c) { return new Ask(new GoalBlock(c.getX(), c.getY(), c.getZ()), null, cell(c), true, true); }

        /** The feet end at any cell from {@code minY} to {@code maxY}; the way is priced to level {@code y} of them. */
        public static Ask level(int minY, int maxY, int y) {
            return new Ask(new GoalLevel(minY, maxY), minY == maxY ? null : new GoalLevel(y, y), null, true, true);
        }

        /** The feet end in one of the cells, whichever is reached first. */
        public static Ask anyOf(List<BlockPos> cells) {
            Goal[] g = new Goal[cells.size()];
            for (int i = 0; i < g.length; i++) g[i] = new GoalBlock(cells.get(i).getX(), cells.get(i).getY(), cells.get(i).getZ());
            return new Ask(new GoalComposite(g), null, null, true, true);
        }

        /** Any other goal; the walk is priced and searched to it. */
        public static Ask to(Goal g) { return new Ask(g, null, g instanceof HasGoalPos h ? cell(h.getGoalPos()) : null, true, true); }

        /** The feet end under open sky. */
        public static Ask underSky(GoalUnderSky g) { return new Ask(g, null, null, true, true); }

        /** The same with breaking and placing as said. */
        public Ask hands(boolean breaks, boolean places) { return new Ask(goal, first, to, breaks, places, airWork); }

        /** The same, with {@code ticks} of work at its end that needs the breath when that end is under water. */
        public Ask work(double ticks) { return new Ask(goal, first, to, breaks, places, ticks); }

        private static int[] cell(BlockPos c) { return new int[]{c.getX(), c.getY(), c.getZ()}; }
    }

    /** What the walk needs of the driver: our nav in the game, a fake in the test. */
    interface Car {
        /** The Baritone job that still drives (its name), or null: free. */
        String busy();
        /** Tells Baritone to let go. */
        void free();
        /** Starts the trip; null: started (or there already), else why not. */
        String start(TripAsk ask);
        long tripNo();
        /** The running or last trip. */
        Trip trip();
        int parts();
        void stop(String why);
        /** The cells the feet go through on the route driven now; empty while it is searched. */
        List<int[]> route();
        /** What holds the body now (another walk, a reflex or danger move, a Baritone job), or null: free to start. */
        String held();
        long ms();
        /** The feet, or null with no player or level. */
        int[] feet();
    }

    /** What the step does with a walk that was stopped from outside: nothing was, wait, start it again, or it is over for good. */
    public enum Again { NOT_STOPPED, WAIT, START, OVER }

    private static GoalWalk current;
    /** The waits for Baritone to let go this session; they go with Baritone (off-baritone 2e, step 9). */
    private static long waits, waitMs, waitMax;

    private final Car car;
    private final Ask ask;
    private final String label;
    private final long since;
    private long tripNo = -1;
    private State state = State.RUNNING;
    private End end;
    private boolean saidWait;
    /** A fight's or a pillar's walk: a job that lets go of its own walk does not end it. */
    private boolean bodyOwn;

    private GoalWalk(Car car, Ask ask, String label) {
        this.car = car;
        this.ask = ask;
        this.label = label;
        this.since = car.ms();
    }

    /** Starts the walk (the one running ends STOPPED). Read {@link #state()}; it is never null and never throws for a refusal. */
    public static GoalWalk start(LocalPlayer p, Ask ask, String label) { return start(LIVE, ask, label); }

    /** The walk of a fight or a pillar (engine.OwnWalk): what holds the jobs is not ended by a job being held. */
    public static GoalWalk startOwn(LocalPlayer p, Ask ask, String label) { return own(start(LIVE, ask, label)); }

    static GoalWalk own(GoalWalk w) {
        w.bodyOwn = true;
        return w;
    }

    static GoalWalk start(Car car, Ask ask, String label) {
        if (current != null) current.cancel("replaced by " + label);
        GoalWalk w = new GoalWalk(car, ask, label);
        current = w;
        if (car.feet() == null) w.ended(Kind.WORLD_GONE, "no player or level");
        else {
            if (car.busy() != null) car.free();
            w.poll();
        }
        return w;
    }

    /** The walk that runs now, or null: for idle, cancel, the status lines and the progress watch. */
    public static GoalWalk running() {
        GoalWalk w = current;
        return w != null && w.state() == State.RUNNING ? w : null;
    }

    /** Ends the running walk of a job or a step, if any; a fight's or a pillar's ends with it (Reflexes.stopAttack). */
    public static void cancelRunning(String why) {
        GoalWalk w = current;
        if (w != null && !w.bodyOwn) w.cancel(why);
    }

    public State state() {
        poll();
        return state;
    }

    /** The end, or null while it runs or when it arrived. */
    public End end() { return end; }

    public String label() { return label; }

    public Ask ask() { return ask; }

    /** Waiting for Baritone to let go: no trip yet. */
    public boolean waiting() { return state == State.RUNNING && tripNo < 0; }

    /**
     * Whether to start this walk again: a walk stopped by another walk, a pause or a danger move is no failure, but it never
     * takes the body from what stopped it; the owner's "aa nav stop" is final (as {@code Jobs.oursStep} has it).
     */
    public Again again() {
        if (state() != State.ENDED || end.kind() != Kind.STOPPED) return Again.NOT_STOPPED;
        if (end.why().startsWith("aa nav stop")) return Again.OVER;
        return car.held() == null ? Again.START : Again.WAIT;
    }

    /** The walk to go on with, for a caller with nothing of its own to decide: this one, or the same asked again once what stopped it is gone. */
    public GoalWalk goOn() { return again() == Again.START ? start(car, ask, label) : this; }

    /** Not over yet: it runs, or waits for what stopped it. */
    public boolean going() { return state() == State.RUNNING || again() == Again.WAIT; }

    /** "waiting, another walk drives (stopped: replaced by trip x)", for the step's line while {@link Again#WAIT}. */
    public String waitText() { return "waiting, " + car.held() + " (stopped: " + (end == null ? "-" : end.why()) + ")"; }

    /** Ends it STOPPED; nothing when it is over. */
    public void cancel(String why) {
        if (state != State.RUNNING) return;
        boolean mine = tripNo >= 0 && car.tripNo() == tripNo;
        if (mine) {
            Trip t = car.trip();
            if (t != null && !t.running()) { poll(); return; }                 // it was over: its own end stands
            car.stop(why);
        }
        ended(Kind.STOPPED, why);
    }

    /** The cells the feet go through on this walk's route; empty while it is searched, waits or is over. */
    public List<int[]> routeCells() { return state() == State.RUNNING && tripNo >= 0 ? car.route() : List.of(); }

    /** "walk dig down: our nav, 2 parts". */
    public String status() {
        return "walk " + label + ": " + (state == State.RUNNING ? waiting() ? "waiting for Baritone to let go" : "our nav, part " + car.parts()
                : state == State.ARRIVED ? "arrived" : end.text());
    }

    private void poll() {
        if (state != State.RUNNING) return;
        if (car.feet() == null) { ended(Kind.WORLD_GONE, "no player or level"); return; }
        if (tripNo < 0) {
            String busy = car.busy();
            if (busy != null) {
                if (car.ms() - since > HANDOVER_MS) ended(Kind.ERROR, "Baritone's " + busy + " still drives after " + HANDOVER_MS + " ms");
                else if (!saidWait) {
                    saidWait = true;
                    LOG.info("[entropybot] walk {}: waiting for Baritone's {} to let go", label, busy);
                }
                return;
            }
            if (saidWait) {
                long ms = car.ms() - since;
                waits++;
                waitMs += ms;
                waitMax = Math.max(waitMax, ms);
                LOG.info("[entropybot] walk {}: Baritone let go after {} ms (hand-over waits: {}, {} ms in all, longest {} ms)", label, ms, waits, waitMs, waitMax);
            }
            car.start(new TripAsk(ask.goal(), ask.first(), ask.breaks(), ask.places(), ask.to(), 0, label, ask.airWork()));
            tripNo = car.tripNo();                                             // a refusal is the trip's own failure, read below
        }
        if (car.tripNo() != tripNo) {
            Trip other = car.trip();
            ended(Kind.STOPPED, "replaced by " + (other == null ? "another trip" : other.name()));
            return;
        }
        Trip t = car.trip();
        if (t == null) { ended(Kind.ERROR, "no trip was made"); return; }
        if (t.running()) return;
        if (t.state() == Trip.State.ARRIVED) {
            state = State.ARRIVED;
            LOG.info("[entropybot] walk {}: arrived ({})", label, tail());
            return;
        }
        ended(kind(t.stage()), t.why());
    }

    /** The trip's stage as the walk's end. */
    static Kind kind(Trip.Stage s) {
        return switch (s) {
            case NO_ROUTE -> Kind.NO_WAY;
            case OUT_OF_TIME -> Kind.NOT_KNOWN;
            case MOVE_FAILED -> Kind.MOVE_FAILED;
            case GUARD -> Kind.NOT_ALLOWED;
            case GAVE_UP -> Kind.GAVE_UP;
            case STOPPED -> Kind.STOPPED;
            case WORLD_GONE -> Kind.WORLD_GONE;
            case NONE, ERROR -> Kind.ERROR;
        };
    }

    static String words(Kind k) { return k.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' '); }

    private void ended(Kind k, String why) {
        state = State.ENDED;
        end = new End(k, why == null || why.isEmpty() ? "no reason given" : why, car.feet());
        LOG.info("[entropybot] walk {}: {}: {} ({})", label, words(k), end.why(), tail());
    }

    private String tail() {
        int[] f = car.feet();
        int n = tripNo < 0 || car.tripNo() != tripNo ? 0 : car.parts();
        return "feet " + (f == null ? "unknown" : Jobs.fmt(f)) + ", " + n + (n == 1 ? " part, " : " parts, ") + (car.ms() - since) / 1000 + " s";   // structural: ms to s
    }

    /** Our nav in the live game. */
    static final Car LIVE = new Car() {
        @Override public String busy() {
            var b = Jobs.baritone();
            return b == null || Jobs.baritoneIdle(b) ? null
                    : b.getPathingControlManager().mostRecentInControl().map(x -> x.displayName()).orElse("path");
        }
        @Override public void free() {
            var b = Jobs.baritone();
            if (b != null) Jobs.cancelBaritone(b);
        }
        @Override public String start(TripAsk ask) { return DriveLive.INSTANCE.startTrip(ask); }
        @Override public long tripNo() { return DriveLive.INSTANCE.tripNo(); }
        @Override public Trip trip() { return DriveLive.INSTANCE.trip(); }
        @Override public int parts() { return DriveLive.INSTANCE.parts(); }
        @Override public void stop(String why) { DriveLive.INSTANCE.stopTrip(why); }
        @Override public List<int[]> route() { return DriveLive.INSTANCE.routeCells(); }
        @Override public String held() {
            if (DriveLive.INSTANCE.driving()) return "another walk drives";
            if (io.github.mojolowjo.entropybot.Core.INSTANCE.reflexes.hold()) return "a danger move holds the bot";
            String b = busy();
            return b == null ? null : "Baritone's " + b + " drives";
        }
        @Override public long ms() { return System.currentTimeMillis(); }
        @Override public int[] feet() {
            Minecraft mc = Minecraft.getInstance();
            return mc == null || mc.player == null || mc.level == null ? null : Jobs.here(mc.player);
        }
    };
}
