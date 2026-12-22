package io.github.mojolowjo.entropybot.nav.drive;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.engine.Hotbar;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.mixin.DriveMixinGameModeAccess;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Nav step 8, the game side of our driver: the owner's test verbs ({@code aa nav look|walk|break|place|go|stop|status}; go: step 9a's {@link Pilot} on a route our planner made, {@link LiveRoute}),
 * and on each client tick's start what the {@link Driver} asks for: the keys ({@link NavInput} in {@code player.input}),
 * the head turn ({@link LookMath}, set on the player), a held break ({@code continueDestroyBlock}, the
 * {@code isDestroying} flag set false after it as Baritone's BlockBreakHelper does), a right click ({@code useItemOn}), and
 * the hand ({@link HotbarChoice}). Each task's end is one {@code [entropybot] nav ...} line in latest.log. A verb is refused
 * while Baritone drives, and the driver lets go when Baritone starts (MoversTest: nav/drive/ is the second home of
 * keys, camera, break and place). Pure (JUnit: none, the adapter; DriverTest, LookMathTest, KeysTest and
 * HotbarChoiceTest cover the decisions). Loader notes: NeoForge {@code ClientTickEvent.Pre} (EntropyBot); vanilla
 * {@code LocalPlayer.input}, {@code setYRot/setXRot}, {@code Entity.pick}, {@code Level.clip},
 * {@code MultiPlayerGameMode.continueDestroyBlock / stopDestroyBlock / useItemOn}, {@code BlockState.getDestroyProgress},
 * {@code ItemStack.getDestroySpeed / isCorrectToolForDrops}, {@code Inventory.selected}; the accessor mixin
 * {@link DriveMixinGameModeAccess}; Baritone's API for "is it driving". Fabric: the same vanilla calls, its client tick
 * callback, and the accessor through a refmap.
 */
public final class DriveLive {
    public static final DriveLive INSTANCE = new DriveLive();
    private static final Logger LOG = LogUtils.getLogger();

    private final DriveConfig config = DriveConfig.defaults();
    private final Driver driver = new Driver(config);
    private final Keys keys = new Keys();
    private ClientLevel level;
    private boolean hitting, sprinting;
    private final Pilot pilot = new Pilot();
    private LiveRoute route;
    private io.github.mojolowjo.entropybot.nav.search.goals.Goal goal;
    private int parts;
    /** No Baritone (m0j 2026-11-29): failed moves planned again on this trip (at most Tuning nav.retries). */
    private int retries;
    private String last = "nothing yet";

    private DriveLive() {}

    /** aa nav ...: the owner's test verbs. Returns the reply; the result comes later as a log line. */
    public String command(String arg) {
        String[] a = arg == null ? new String[0] : arg.trim().split("\\s+");
        String verb = a.length == 0 ? "" : a[0];
        try {
            switch (verb) {
                case "status":
                    return "nav: " + (searching() ? trip.name() + " searching for its way" : pilot.driving() ? pilot.name() + " driving, " + pilot.where() : driver.task() == null ? "idle" : Driver.name(driver.task()) + " running")
                            + ", keys " + keys + "; last: " + last + "; " + check.status() + "; " + pilot.steerStatus()
                            + (steer == null ? "" : ", " + steer.status()) + (book == null ? "" : "; " + book.status()) + "; " + failures.status() + " (failures: <world>/nav/nav-failures.jsonl); " + door.status() + "; " + search.status();
                case "stop": {
                    String line = stopTrip("aa nav stop");
                    return line == null ? "nav: nothing running" : "nav " + line;
                }
                case "look":
                    return start(new Driver.Look(Float.parseFloat(a[1]), Float.parseFloat(a[2])));
                case "walk":
                    return start(new Driver.Walk(Double.parseDouble(a[1])));
                case "break":
                    return start(new Driver.Break(new BetterBlockPos(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]))));
                case "place":
                    return start(new Driver.Place(new BetterBlockPos(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]))));
                case "steer":                                                   // m0j 2026-11-29: watch the steerer navigate the whole way first
                    steerNext = true;
                    try {
                        return go(cell(a), java.util.Arrays.asList(a).subList(4, a.length).contains("parkour"));
                    } finally {
                        steerNext = false;                                       // review: an early "not started" leaves no steer flag behind
                    }
                case "show":
                    return show(a.length > 1 ? a[1] : "on");
                case "go":
                    return go(cell(a), java.util.Arrays.asList(a).subList(4, a.length).contains("parkour"));
                default:
                    return USAGE;
            }
        } catch (ArrayIndexOutOfBoundsException | NumberFormatException e) {
            return "nav: " + e.getMessage() + " - " + USAGE;
        }
    }

    /** The test verb's trip: aa nav go|steer x y z, hands off for a steer trip and with the word "walk". */
    private TripAsk cell(String[] a) {
        int[] to = {Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3])};
        boolean hands = !steerNext && !java.util.Arrays.asList(a).subList(4, a.length).contains("walk");
        return new TripAsk(new io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock(to[0], to[1], to[2]), null, hands, hands, to, 0, null);
    }

    static final String USAGE = "usage: aa nav look <yaw> <pitch> | walk <blocks> | break <x y z> | place <x y z> | go <x y z> [parkour] [walk] | travel <x y z> [near <n>] | stop | status | steer <x y z> [parkour] | show [on|slow|off]";

    /** The tick rate {@code aa nav show slow} sets (the client follows a slower server tick rate: ClockMixinMinecraft). */
    static final int SLOW_RATE = 4;                                           // structural: a fifth of normal speed, slow enough to follow a jump by eye
    /** Vanilla's tick rate, put back by aa nav show off. */
    static final int NORMAL_RATE = 20;                                        // structural: the game's own ticks a second
    private boolean slowSet;
    /** aa nav steer (m0j 2026-11-29): the next go is a steer-only trip; the running trip is one. */
    private boolean steerNext, steerTrip;

    /**
     * aa nav show (m0j 2026-11-29: see the simulation before it decides): on draws the steerer's tries and the route
     * checker's flight in the world (SimShowRender); slow also sets the game's tick rate to {@link #SLOW_RATE} with the
     * vanilla {@code tick rate} command (needs commands allowed); off clears the drawing and puts the rate back to 20.
     */
    private String show(String how) {
        LocalPlayer p = Minecraft.getInstance().player;
        switch (how) {
            case "on", "slow" -> {
                SimShow.set(true);
                if (how.equals("slow")) {
                    if (p == null) return "nav show: on, but no world to slow down";
                    p.connection.sendCommand("tick rate " + SLOW_RATE);
                    slowSet = true;
                    return "nav show: on, slow (tick rate " + SLOW_RATE + "; needs commands allowed): steerer tries green = held, white = not, red = hurts; blue = the route checker's ghost";
                }
                return "nav show: on: steerer tries green = held, white = not, red = hurts; blue = the route checker's ghost over the planned cells";
            }
            case "off" -> {
                SimShow.set(false);
                if (slowSet && p != null) {
                    p.connection.sendCommand("tick rate " + NORMAL_RATE);
                    slowSet = false;
                    return "nav show: off, tick rate 20 again";
                }
                return "nav show: off";
            }
            default -> {
                return USAGE;
            }
        }
    }

    /** aa nav show on a steer-only trip: the ghost body's track, the fan for the tick being planned or played, and the state. */
    private void showSteerTrip(GhostRollout r) {
        io.github.mojolowjo.entropybot.nav.steer.SteerPlan plan = pilot.steerPlan();
        if (plan == null) return;
        int n = plan.frames().size(), k = pilot.steerFrame();
        boolean planning = plan.status() == io.github.mojolowjo.entropybot.nav.steer.SteerPlan.Status.RUNNING;
        int at = planning ? -1 : Math.max(0, k - 1);
        int fanAt = planning ? r.fans.size() - 1 : Math.min(at, r.fans.size() - 1);
        for (int i = fanAt; i >= 0 && i > fanAt - 3; i--) {                    // the tries are kept every other tick: the nearest
            if (!r.fans.get(i).isEmpty()) {
                SimShow.fan(r.fans.get(i), plan.frames().get(Math.min(i, n - 1)).option());
                break;
            }
        }
        SimShow.trip(r.track, planning ? "steer trip: the ghost is steering, " + n + " ticks so far"
                : "steer trip: playing tick " + k + " of " + n, at);
    }

    /** Step 9a: parts of one trip in a row that end no nearer to the goal, at most (a part ends where the search's budget ran out; a long way over loaded edges has many good ones). */
    static final int MAX_PARTS = 20;                                         // structural: a test verb's guard against a loop

    /** aa nav go x y z: plan with our planner and drive with the pilot. */
    private boolean parkour;
    /** The running (or last) trip as it was asked. */
    private TripAsk ask;
    private final RouteCheck check = new RouteCheck();
    private GhostSteer steer;                                                    // steering S2: the ghost the pilot's steerer tries options on
    private Pilot.Steer lastSteer = Pilot.Steer.OFF;

    /** True while a trip of our nav drives or searches for its way (the reflexes stay off then: m0j 2026-11-27, steering plan). */
    public boolean driving() {
        return pilot.driving() || searching();
    }

    /** Off-baritone step 4: how the last break asked for by {@link #breakAt} ended. */
    public record Broke(boolean ok, String why) {}

    private Broke broke;

    /**
     * Breaks one block from where the bot stands: the head turns to a face in sight, the best tool goes in the hand, only this
     * block is hit, held until it is gone. Null: it runs ({@link #broke()} has the end); else why it did not start.
     */
    public String breakAt(BlockPos pos) {
        broke = null;
        String said = start(new Driver.Break(BetterBlockPos.from(pos)));
        return breaking() ? null : said;
    }

    public boolean breaking() { return driver.task() instanceof Driver.Break; }

    /** The end of the last {@link #breakAt}, or null while it runs. */
    public Broke broke() { return broke != null ? broke : breaking() ? null : new Broke(false, "stopped from outside"); }

    /** Stops a running break; the button goes up. */
    public void stopBreak(String why) { if (breaking()) stopTrip(why); }

    private HandTouch touch;
    private HandTouch.Result touched;

    /** Off-baritone step 5: the hands' look and click for the next tick; asked again each tick, else the keys go up. A trip or a task goes first. */
    public void touch(HandTouch t) { touch = t; }

    /** What came of the last {@link #touch}; null before the first. A click is told once. */
    public HandTouch.Result touched() {
        HandTouch.Result r = touched;
        if (r != null && r.clicked()) touched = new HandTouch.Result(false, false, r.under());
        return r;
    }

    /** One tick of the hands: the turn, then the click, only when the crosshair is on the asked block, the sneak has reached the game and no menu is open. */
    private void touchTick(Minecraft mc, LocalPlayer p, HandTouch t) {
        if (baritoneDriving()) { touched = new HandTouch.Result(false, false, "nothing: Baritone is driving"); return; }
        keys.set(t.sneak() ? java.util.EnumSet.of(Keys.Key.SNEAK) : java.util.EnumSet.noneOf(Keys.Key.class));
        if (keys.moving() && !(p.input instanceof NavInput)) p.input = new NavInput(keys);
        else if (!keys.moving() && p.input instanceof NavInput) p.input = new KeyboardInput(mc.options);
        LookMath.Turn to = LookMath.toward(p.getX(), p.getEyeY(), p.getZ(), t.at().x, t.at().y, t.at().z);
        LookMath.Turn n = LookMath.step(p.getYRot(), p.getXRot(), to.yaw(), to.pitch(), config.maxTurn(), mc.options.sensitivity().get());
        p.setYRot(n.yaw());
        p.setXRot(n.pitch());
        if (t.on() == null) return;
        BlockHitResult hr = crosshair(p);
        boolean on = hr != null && hr.getBlockPos().equals(t.on()) && (t.face() == null || hr.getDirection() == t.face());
        boolean menu = p.containerMenu != p.inventoryMenu || mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>;
        String under = menu ? "a menu is open" : describe(mc, hr);
        if (!t.click() || !on || menu || p.isShiftKeyDown() != t.sneak()) { touched = new HandTouch.Result(false, false, under); return; }
        InteractionResult r = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hr);
        if (t.item() && r == InteractionResult.PASS) r = mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);   // as the game itself does: a bucket pours by its own use
        if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
        touched = new HandTouch.Result(true, r.consumesAction(), under);
    }

    private boolean afloat;

    /** Off-baritone step 3: with no trip of its own the body is kept at the top of the water (jump held) while the bot takes a breath. */
    public void afloat(boolean on) {
        if (afloat && !on && !driving() && driver.task() == null) letGo(Minecraft.getInstance());
        afloat = on;
    }

    /** The trip waits for its route (off-baritone step 1d); no key is held but jump in water. */
    public boolean searching() { return search.running(); }

    /** The running trip's goal, or the last one's (null before the first): what the progress watch reads. */
    public io.github.mojolowjo.entropybot.nav.search.goals.Goal goal() { return goal; }

    /** Stops the route and tells the checker the real part's end is unknown (stopped from outside). */
    private String stopRoute(String why) {
        String line = pilot.stop(why);
        if (line == null && searching()) line = trip.name() + ": stopped while searching for its way (" + why + ")";
        search.cancel();
        if (line != null) {
            check.realEnded(io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.UNKNOWN, why);
        }
        tripEnded(false, Trip.Stage.STOPPED, why);
        return line;
    }

    // ---- front door F1 (to-do/nav-front-door.md): a trip a caller can read, and every failure logged ----

    private Trip trip;
    private long tripStart;
    private final NavFailures failures = new NavFailures();

    /** Front door F3: the walks line (our nav, Baritone, fallbacks by reason), counted by the travel job. */
    public final FrontDoor door = new FrontDoor();

    /** Stops whatever drives (the trip ends STOPPED with {@code why}, not a failure) and lets the keys go; the line said, or null. */
    public String stopTrip(String why) {
        String line = driver.stop(why);
        String route = stopRoute(why);
        line = line != null ? line : route;
        letGo(Minecraft.getInstance());
        if (line != null) {
            say(line);
        }
        return line;
    }

    /**
     * Front door F3: the caller gives up on a running trip ({@code why}: the travel job's no-progress check): the trip
     * ends FAILED at GAVE_UP (a nav failure, logged to the file), then the route stops.
     */
    public void giveUp(String why) {
        if (trip == null || !trip.running()) return;
        tripEnded(false, Trip.Stage.GAVE_UP, why);
        stopTrip(why);
    }

    /** F3 review 5: the number of the last trip started (each try counts), so a walk job knows its own trip from a newer one. */
    private long tripNo;

    public long tripNo() { return tripNo; }

    /** The cells the feet go through on the part driven now; empty while its way is searched. */
    public List<int[]> routeCells() {
        LiveRoute r = route;
        return !pilot.driving() || r == null ? List.of() : pilot.cells();
    }

    /** How many parts the running or last trip was planned in. */
    public int parts() { return parts; }

    /** The last trip (running, arrived or failed), or null before the first. */
    public Trip trip() { return trip; }

    /**
     * Front door: a walk to x y z (within {@code near}, 0 = the cell) with our planner and pilot, gap jumps with Tuning
     * nav.parkour, breaking and placing with Tuning nav.hands (m0j 2026-11-29 chose "turn our hands on": with the Baritone
     * backup off, the only lanes that failed needed a break or a place; 0 is the old walk only). Null when it started
     * (read {@link #trip()}), else why not (the trip is then FAILED with that reason).
     */
    public String startTrip(int x, int y, int z, int near, String name) { return startTrip(x, y, z, near, false, name); }

    /** todo 2: the same; {@code beside}: x y z is a block and the trip ends standing by it (its priced goal, with nav.price 1). */
    public String startTrip(int x, int y, int z, int near, boolean beside, String name) {
        BlockPos cell = new BlockPos(x, y, z);
        boolean hands = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.hands") != 0;
        // todo 2: a walk to a station, or to within some blocks of a cell, was priced to stand by that cell: the trip searches that
        // goal and ends at its first cell in reach of what was asked (the station's own cell was "no route" for minutes, armor
        // game 2026-12-21 10:14-10:19)
        var stand = NavPricing.on() && (near > 0 || beside) ? new io.github.mojolowjo.entropybot.nav.search.goals.GoalGetToBlock(cell) : null;
        var end = stand != null ? (near > 0 ? new io.github.mojolowjo.entropybot.nav.search.goals.GoalComposite(new io.github.mojolowjo.entropybot.nav.search.goals.GoalNear(cell, near), stand) : stand)
                : near > 0 ? new io.github.mojolowjo.entropybot.nav.search.goals.GoalNear(cell, near)
                : new io.github.mojolowjo.entropybot.nav.search.goals.GoalBlock(x, y, z);
        return startTrip(new TripAsk(end, stand, hands, hands, new int[]{x, y, z}, near, name));
    }

    /**
     * Off-baritone step 1c, the one way in: a trip to any goal. Null when it started (its route is searched for first; read
     * {@link #trip()}), else why not. {@code nav.hands} 0 takes breaking and placing off whatever was asked.
     */
    public String startTrip(TripAsk ask) {
        // gap jumps (m0j 2026-11-28: the gap lanes fell back to Baritone, which bridged them): our parkour, no mid-jump placing
        boolean parkour = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.parkour") != 0;
        boolean hands = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.hands") != 0;
        String r = go(new TripAsk(ask.goal(), ask.stand(), ask.breaks() && hands, ask.places() && hands, ask.to(), ask.near(), ask.name(), ask.airWork()), parkour);
        return trip != null && (trip.running() || trip.state() == Trip.State.ARRIVED) ? null : r;
    }

    /** Ends the running trip once: ARRIVED, or FAILED at {@code stage}; a failure of our nav goes to the log file. */
    private void tripEnded(boolean ok, Trip.Stage stage, String why) {
        if (trip == null || !trip.running()) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        int[] feet = p == null ? null : new int[]{p.getBlockX(), p.getBlockY(), p.getBlockZ()};
        long ticks = mc.level == null ? 0 : mc.level.getGameTime() - tripStart;
        trip = ok ? trip.arrived(feet, ticks) : trip.failed(stage, why, feet, ticks);
        if (ok && priced(ask)) NavPricing.INSTANCE.arrived(ask.first());
        if (book != null) {
            LOG.info("[entropybot] {}", book.status());
            saveBook();
        }
        String line = failures.ended(trip, System.currentTimeMillis(), ground(mc, p));
        if (line != null) {
            LOG.info("[entropybot] nav failure ({}): {} - {}", Trip.text(stage), trip.name(), why);
            writeFailure(line);
        }
    }

    // ---- scenario library (m0j 2026-11-29): one book per world, <world>/nav/scenarios.tsv, read at the first trip,
    // written (off the tick) when a trip ends with something new in it ----
    private io.github.mojolowjo.entropybot.nav.steer.ScenarioBook book;
    private java.nio.file.Path bookFile;

    /** The book for this world's folder (read from its file the first time), or null with no world folder yet. */
    private io.github.mojolowjo.entropybot.nav.steer.ScenarioBook book() {
        var files = io.github.mojolowjo.entropybot.Core.INSTANCE.files();
        if (files == null) return null;
        java.nio.file.Path f = files.worldRoot().resolve("nav").resolve("scenarios.tsv");
        if (book != null && f.equals(bookFile)) return book;
        saveBook();                                                             // another world: the old book first
        book = new io.github.mojolowjo.entropybot.nav.steer.ScenarioBook(io.github.mojolowjo.entropybot.aa.brain.Tuning.i("steer.bookMisses"),
                io.github.mojolowjo.entropybot.aa.brain.Tuning.i("steer.bookMax"), io.github.mojolowjo.entropybot.aa.brain.Tuning.i("steer.bookPerSpot"));
        bookFile = f;
        if (java.nio.file.Files.exists(f)) {
            try {
                book.read(java.nio.file.Files.readAllLines(f, java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException | RuntimeException e) {
                Quiet.warn("scenario book not read from " + f + " (" + e + "); starting an empty one", e);
            }
        }
        LOG.info("[entropybot] {} (from {})", book.status(), f);
        return book;
    }

    /** Writes the book if it changed: the lines are taken on this thread, the file is written off it. */
    private void saveBook() {
        if (book == null || !book.changed()) return;
        List<String> lines = book.lines();
        java.nio.file.Path f = bookFile;
        book.saved();
        WRITER.submit(() -> {
            try {
                java.nio.file.Files.createDirectories(f.getParent());
                java.nio.file.Path tmp = f.resolveSibling("scenarios.tsv.tmp");
                java.nio.file.Files.write(tmp, lines, java.nio.charset.StandardCharsets.UTF_8);
                java.nio.file.Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.io.IOException | RuntimeException e) {
                LOG.warn("[entropybot] scenario book not written to {}: {}; written again after the next trip", f, e.toString());
                Minecraft.getInstance().execute(() -> { if (book != null && f.equals(bookFile)) book.unsaved(); });
            }
        });
    }

    /** "feet air, under grass_block, in water, head under": the ground where a trip ended. */
    private static String ground(Minecraft mc, LocalPlayer p) {
        if (p == null || mc.level == null) return "no world";
        BlockPos f = p.blockPosition();
        return "feet " + name(mc.level.getBlockState(f)) + ", under " + name(mc.level.getBlockState(f.below()))
                + (p.isInWater() ? ", in water" : "") + (p.isUnderWater() ? ", head under" : "") + (p.isInLava() ? ", in lava" : "")
                + (p.onClimbable() ? ", on a climbable" : "") + (p.onGround() ? "" : ", in the air");
    }

    private static final java.util.concurrent.ExecutorService WRITER = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "entropybot-nav-failures");
        t.setDaemon(true);
        return t;
    });

    private static void writeFailure(String line) {
        var files = io.github.mojolowjo.entropybot.Core.INSTANCE.files();
        if (files == null) {
            LOG.warn("[entropybot] nav failure not written (no world folder yet): {}", line);
            return;
        }
        java.nio.file.Path d = files.worldRoot().resolve("nav");
        WRITER.submit(() -> {
            try {
                java.nio.file.Files.createDirectories(d);
                java.nio.file.Files.writeString(d.resolve("nav-failures.jsonl"), line + "\n", java.nio.charset.StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (java.io.IOException | RuntimeException e) {
                LOG.warn("[entropybot] nav failure not written to {}: {} ({})", d, e.toString(), line);
            }
        });
    }

    /** The trip's first goal is one the pricing keeps a path to, made with the same rules (a trip without hands is walked by others). */
    private static boolean priced(TripAsk ask) {
        boolean hands = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.hands") != 0;
        return NavPricing.on() && ask != null && ask.breaks() == hands && ask.places() == hands;
    }

    private String go(TripAsk ask, boolean parkour) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        String name = ask.label();
        if (p == null || mc.level == null) {
            stopRoute("replaced by " + name);                                    // F1 review 2: the old trip ends first
            tripNo++;
            this.ask = ask;
            trip = Trip.running(name, null, ask.to(), ask.near());
            tripEnded(false, Trip.Stage.WORLD_GONE, "no world");
            return "nav: not started, no world";
        }
        var reflexes = io.github.mojolowjo.entropybot.Core.INSTANCE.reflexes;
        baritoneGrace = 0;                                                       // S4 review: no grace left over from an earlier trip
        if (baritoneDriving() && reflexes.hold()) {                             // steering S4: the trip takes over from a reflex
            say(name + ": takes over from the " + reflexes.yieldToNav("aa nav go takes over") + " reflex");
            baritoneGrace = BARITONE_GRACE_TICKS;
        }
        if (baritoneDriving() && baritoneGrace == 0) {
            String old = stopRoute("replaced by " + name);                       // F1 review 2: the old trip ends first
            if (old != null) {
                say(old);
                letGo(mc);
            }
            tripNo++;
            this.ask = ask;
            trip = Trip.running(name, here(p), ask.to(), ask.near());
            tripEnded(false, Trip.Stage.STOPPED, "Baritone is driving");
            return "nav " + name + ": not started, Baritone is driving (aa nav waits until it is idle)";
        }
        steerTrip = steerNext;                                                   // aa nav steer: this trip is a steer-only one
        steerNext = false;
        String was = driver.stop("replaced by " + name);
        String ended = stopRoute("replaced by " + name);
        if (was != null || ended != null) {
            say(was != null ? was : ended);
            letGo(mc);
        }
        this.ask = ask;
        this.goal = ask.goal();
        level = mc.level;
        tripNo++;
        trip = Trip.running(name, here(p), ask.to(), ask.near());
        tripStart = mc.level.getGameTime();
        parts = 0;
        idleParts = 0;
        nearest = Double.POSITIVE_INFINITY;
        retries = 0;
        this.parkour = parkour;
        pilot.resetCounts();
        plugOff = false;
        return "nav " + plan(p, true, false);
    }

    private int idleParts;
    /** The goal's own estimate from the nearest place a part of this trip ended at. */
    private double nearest;

    /** A part was walked to its end: did it bring the feet nearer to the goal than any before? */
    private void partEnded(BetterBlockPos feet) {
        double h = feet == null ? Double.POSITIVE_INFINITY : goal.heuristic(feet.x, feet.y, feet.z);
        if (h < nearest) {
            nearest = h;
            idleParts = 0;
        } else idleParts++;
    }

    /** One search's answer: the route it was made on and its path, or why there is none. */
    private record Found(LiveRoute route, io.github.mojolowjo.entropybot.nav.search.Path path, String how, String failed,
                         io.github.mojolowjo.entropybot.nav.search.Stop stop, boolean floor, BetterBlockPos best, PlugPlan plug, String plugNote, long ms) {}

    private final RouteSearch<Found> search = new RouteSearch<>();
    /** The part being searched is the trip's first or one after a failed move (the pilot starts), else it goes on. */
    private boolean searchFirst;

    /**
     * Plans the next part of the trip. The path its price kept is walked at once; else the search runs off the game thread
     * (off-baritone step 1d) and {@link #searchTick} hands it to the pilot when it lands. Returns the line said.
     */
    private String plan(LocalPlayer p, boolean first, boolean again) {
        String name = trip.name();
        if (!again) parts++;
        BetterBlockPos feet = NavPricing.on() ? NavPricing.INSTANCE.start() : new MoveDriver.Body(p.getX(), p.getY(), p.getZ(), 0, 0, 0, true, false, 0, 0).feet();
        if (goal.isInGoal(feet.x, feet.y, feet.z) && io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.inGoalArrives") != 0) {
            tripEnded(true, Trip.Stage.NONE, "");
            stopRoute("arrived");
            String there = name + ": already there (feet " + feet + ")";
            say(there);
            return there;
        }
        // built here: they read the player, the guard's prices and the hazard cells
        LiveRoute dry = LiveRoute.of(p, parkour, ask.breaks(), ask.places(), false, ask.airWork());
        // todo 2: the walk goes the way its price found, while that is still kept from here; else it searches as before
        // (not after a failed move: the same kept path would run into the same move, review 1)
        var offer = !priced(ask) || retries > 0 ? null : NavPricing.INSTANCE.offer(ask.first());
        var kept = offer == null ? null : offer.path();
        boolean keptToGoal = kept != null && !kept.steps().isEmpty() && goal.isInGoal(kept.getDest().x, kept.getDest().y, kept.getDest().z);
        // a priced path is driven one part at a time, but it is known to reach the goal: its whole cost is what a plugged way must beat
        double keptWhole = keptToGoal ? kept.ticksRemainingFrom(0) : kept != null ? offer.whole() : Double.POSITIVE_INFINITY;
        boolean plug = plugAllowed(p);
        if (kept != null && !(plug && wet(dry, kept)))
            return land(p, new Found(dry, WalkRules.endAt(kept, goal), "the priced path", "", null, true, null, null, null, 0), first);
        LiveRoute plugged = plug ? LiveRoute.of(p, parkour, ask.breaks(), ask.places(), true, ask.airWork()) : null;
        String how = kept != null ? "the priced path" : offer == null ? "" : "its own search: " + offer.why();
        long searchMs = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.searchMs"), failMs = io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.searchFailMs");
        double plugReach = io.github.mojolowjo.entropybot.aa.brain.Tuning.get("nav.plugReach"), plugTicks = io.github.mojolowjo.entropybot.aa.brain.Tuning.get("nav.plugTicks") + io.github.mojolowjo.entropybot.aa.brain.Tuning.get("nav.plugCost");
        var g = goal;
        var st = ask.stand();
        searchFirst = first;
        search.ask(tripNo, level, again, () -> searched(dry, plugged, feet, g, st, kept, keptWhole, how, searchMs, failMs, plugReach, plugTicks),
                () -> { dry.cancel(); if (plugged != null) plugged.cancel(); }, NavPricing.INSTANCE.executor(), System.nanoTime());
        if (!first || again) return name + ": searching the next part";
        String line = name + ": searching for its way from " + feet + (how.isEmpty() ? "" : " (" + how + ")");
        say(line);
        return line;
    }

    /** The search itself, off the game thread: the goal, or within reach of it, and the way with the wet holes plugged when that is better. */
    private static Found searched(LiveRoute dry, LiveRoute plugged, BetterBlockPos feet, io.github.mojolowjo.entropybot.nav.search.goals.Goal goal,
                                  io.github.mojolowjo.entropybot.nav.search.goals.Goal stand, io.github.mojolowjo.entropybot.nav.search.Path kept, double keptWhole,
                                  String how, long searchMs, long failMs, double plugReach, double plugTicks) {
        long t0 = System.nanoTime();
        LiveRoute route = dry;
        var path = kept;
        String failed = "";
        io.github.mojolowjo.entropybot.nav.search.Stop stop = null;
        if (path == null) {
            var r = dry.plan(feet, stand == null ? goal : stand, searchMs, failMs);
            path = r.getPath().orElse(null);
            if (path == null && stand != null && !stand.equals(goal)) {           // no way to stand by the cell: within reach of it will do (review 1)
                r = dry.plan(feet, goal, searchMs, failMs);
                path = r.getPath().orElse(null);
            }
            stop = r.stop();
            failed = r.getType().name().toLowerCase(java.util.Locale.ROOT) + (r.failure() == null ? "" : ", " + r.failure())
                    + (stop == io.github.mojolowjo.entropybot.nav.search.Stop.CHUNKS ? ", chunks not loaded" : ", stop " + stop)
                    + (dry.airWhy == null ? "" : ", " + dry.airWhy);
        }
        if (path != null && NavPricing.on()) path = WalkRules.endAt(path, goal);
        // water plugging (m0j 2026-11-29): plan again as if the holes feeding flowing water were plugged, and take that
        // route when it reaches the goal and the first does not, or it is cheaper with the plugging priced in
        PlugPlan plugPlan = null;
        String plugNote = null;
        boolean toGoal = path != null && !path.steps().isEmpty() && goal.isInGoal(path.getDest().x, path.getDest().y, path.getDest().z);
        double whole = toGoal ? path.ticksRemainingFrom(0) : kept != null ? keptWhole : Double.POSITIVE_INFINITY;
        if (plugged != null && (whole == Double.POSITIVE_INFINITY || wet(dry, path))) {
            var r2 = plugged.plan(feet, goal, searchMs, failMs);
            var path2 = r2.getPath().orElse(null);
            if (path2 != null && !path2.steps().isEmpty()) {
                PlugPlan pp = PlugPlan.of(path2.steps(), plugged.plugView.dried(), plugReach);
                boolean toGoal2 = r2.getType() == io.github.mojolowjo.entropybot.nav.search.PathCalculationResult.Type.SUCCESS_TO_GOAL;
                double c2 = path2.ticksRemainingFrom(0) + pp.sources * plugTicks;
                if (!pp.ok()) {
                    plugNote = "plug: not used, " + pp.why;
                } else if (pp.sources > 0 && toGoal2 && c2 < whole) {
                    plugNote = String.format(java.util.Locale.ROOT, "plug: %d hole%s to plug, %.0f ticks priced with the plugging, against %s without", pp.sources,
                            pp.sources == 1 ? "" : "s", c2, whole < Double.POSITIVE_INFINITY ? String.format(java.util.Locale.ROOT, "%.0f", whole) : "no route to the goal");
                    route = plugged;
                    how = "plugged";
                    path = path2;
                    plugPlan = pp;
                } else if (pp.sources > 0) {
                    plugNote = String.format(java.util.Locale.ROOT, "plug: not worth it (%.0f ticks with %d hole%s plugged, %.0f without)", c2, pp.sources, pp.sources == 1 ? "" : "s", whole);
                }
            }
        }
        return new Found(route, path, how, failed, stop, dry.floor(feet), dry.best, plugPlan, plugNote, (System.nanoTime() - t0) / 1_000_000);   // structural: nanoseconds to milliseconds
    }

    /** One tick of waiting for a route: no key but jump in water, so the body does not sink; then the route goes to the pilot. */
    private void searchTick(Minecraft mc, LocalPlayer p) {
        if (p == null || mc.level == null) {
            tripEnded(false, Trip.Stage.WORLD_GONE, "the world is gone");
            search.cancel();
            keys.releaseAll();
            return;
        }
        if (baritoneDrivingNow()) {
            say(stopRoute("let go while searching: Baritone is driving (the two never drive together)"));
            letGo(mc);
            return;
        }
        switch (search.poll(tripNo, mc.level, f -> WalkRules.atStart(f.path(), here(p)), System.nanoTime())) {
            case NONE -> { }
            case WAITING -> hold(mc, p);
            case ASK_AGAIN -> plan(p, searchFirst, true);
            case ENDED -> {
                tripEnded(false, Trip.Stage.STOPPED, search.why());
                say(trip.name() + ": " + search.why() + " while searching");
                letGo(mc);
            }
            case FAILED -> {
                tripEnded(false, Trip.Stage.ERROR, "the search failed: " + search.why());
                say(trip.name() + ": the search failed: " + search.why() + " [failed]");
                letGo(mc);
            }
            case LANDED -> {
                land(p, search.landed(), searchFirst);
                if (!pilot.driving()) letGo(mc);
            }
        }
    }

    /** No route yet: nothing held, only jump while the body is in water. */
    private void hold(Minecraft mc, LocalPlayer p) {
        boolean swim = p.isInWater() || p.isInLava();
        keys.set(swim ? java.util.EnumSet.of(Keys.Key.JUMP) : java.util.EnumSet.noneOf(Keys.Key.class));
        if (swim && !(p.input instanceof NavInput)) p.input = new NavInput(keys);
        else if (!swim && p.input instanceof NavInput) p.input = new KeyboardInput(mc.options);
    }

    /** The found route goes to the pilot, or the trip ends with why there is none. Returns the line said. */
    private String land(LocalPlayer p, Found f, boolean first) {
        String name = trip.name();
        route = f.route();
        var path = f.path();
        trip = trip.searched(f.stop(), f.best() == null ? null : new int[]{f.best().x, f.best().y, f.best().z});
        if (path == null || path.steps().isEmpty()) {
            Trip.Stage stage = Trip.noWay(f.stop(), f.floor());
            String line = name + ": " + Trip.text(stage) + " (" + f.failed() + (f.floor() ? "" : ", the start cell holds no body")
                    + (route.context.advisorFailure() == null ? "" : ", the guard's prices failed: " + route.context.advisorFailure())
                    + (f.best() == null ? "" : ", got as far as " + f.best()) + ", " + f.ms() + " ms) [failed]";
            String priced = NavPricing.INSTANCE.walks.noRoute(ask.first(), Minecraft.getInstance().level == null ? 0 : Minecraft.getInstance().level.getGameTime());
            if (priced != null) LOG.info("[entropybot] nav: {} ({})", priced, f.how().isEmpty() ? "its own search" : f.how());
            tripEnded(false, stage, line.substring(name.length() + 2).replace(" [failed]", ""));
            stopRoute(Trip.text(stage));
            say(line);
            return line;
        }
        PlugPlan plugPlan = f.plug();
        if (first && steerTrip) {
            pilot.startSteer(path, name);                                        // the steerer walks a ghost the whole way first
        } else if (first) {
            pilot.start(path, name);
        } else {
            pilot.next(path);
        }
        if (!steerTrip && plugPlan == null) {                                     // 9c: the ghost flies it first (not a plugged route: it flies the water as it is now)
            check.start(path, route, p, config.walkTurn(), Minecraft.getInstance().options.sensitivity().get());
        } else if (plugPlan != null) {
            check.realEnded(io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.UNKNOWN, "replaced by a plugged part (not checked)");
        }
        if (first) {                                                             // steering S2: one ghost for the trip
            if (steer == null || !steer.isFor(p)) {                              // one per player, so its counters add up over trips
                steer = GhostSteer.ready() ? new GhostSteer(p, config.walkTurn(), Minecraft.getInstance().options.sensitivity().get()) : null;
            }
            if (steer == null) say("steer: OFF, the ghost's accessor mixins did not apply (see the game log); moves drive as before");
            lastSteer = Pilot.Steer.OFF;
        }
        pilot.ghost(steer);
        pilot.air(route.context.air == null ? null : new RouteAir(p, route.context));
        pilot.plugs(plugPlan == null ? List.of() : plugPlan.tasks);
        if (f.plugNote() != null) say(f.plugNote());
        if (first) pilot.book(book());
        String line = name + ": part " + parts + " planned, " + path.steps().size() + " moves, " + Math.round(path.ticksRemainingFrom(0)) + " ticks priced, "
                + (goal.isInGoal(path.getDest().x, path.getDest().y, path.getDest().z) ? "to the goal" : "a part of the way") + " (" + f.ms() + " ms" + (f.how().isEmpty() ? "" : ", " + f.how()) + ")";
        say(line);
        return line;
    }

    /** Water plugging: off with nav.plug 0, on a trip that may not place, steer trips, after a failed plug, and with no spare block in the bag. */
    private boolean plugAllowed(LocalPlayer p) {
        if (io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.plug") == 0 || !ask.places() || steerTrip || plugOff) return false;
        return SpareBlocks.any(p);
    }

    /** A plug failed on this trip: no more plugging until the next trip. */
    private boolean plugOff;

    /** The route passes flowing or falling water (feet or head). */
    private static boolean wet(LiveRoute route, io.github.mojolowjo.entropybot.nav.search.Path path) {
        for (var s : path.steps()) {
            for (var c : PlugPlan.cells(s)) {
                int l = io.github.mojolowjo.entropybot.nav.world.PlugView.level(route.view.get0(c.x, c.y, c.z));
                if (l != io.github.mojolowjo.entropybot.nav.world.Plugs.NONE && l != io.github.mojolowjo.entropybot.nav.world.Plugs.SOURCE) return true;
            }
        }
        return false;
    }

    private String start(Driver.Task t) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null || mc.gameMode == null) {
            return "nav: not started, no world";
        }
        if (baritoneDriving()) {
            return "nav " + Driver.name(t) + ": not started, Baritone is driving (aa nav waits until it is idle)";
        }
        if (t instanceof Driver.Break b && Guard.INSTANCE.vetoBreak(new BlockPos(b.pos().x, b.pos().y, b.pos().z))) {
            say(Driver.name(t) + ": not started, the guard refuses this block (its log line says why) [failed]");
            return "nav " + Driver.name(t) + ": not started, the guard refuses this block";
        }
        String route = stopRoute("replaced by " + Driver.name(t));
        if (route != null) {
            say(route);
            letGo(mc);
        }
        String hand = hand(mc, p, t);
        String was = driver.start(t);
        level = mc.level;
        if (was != null) {
            say(was);
        }
        say(Driver.name(t) + ": started" + (hand.isEmpty() ? "" : ", " + hand));
        return "nav " + Driver.name(t) + ": started" + (hand.isEmpty() ? "" : ", " + hand) + " (the result goes to the log)";
    }

    /** ClientTickEvent.Pre: one driver tick. */
    public void preTick() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        HandTouch t = touch;
        touch = null;                                                            // asked anew each tick
        if (SimShow.on) {
            SimShow.tick();
            if (SimShow.trip != null && !pilot.steerOnly()) SimShow.trip = null;   // review: the steer trip's track goes when the trip ends
        }
        if (searching()) {
            searchTick(mc, p);
            return;
        }
        if (pilot.driving()) {
            pilotTick(mc, p);
            return;
        }
        if (t != null && driver.task() == null && p != null && mc.level != null && mc.gameMode != null && !mc.isPaused()) {
            touchTick(mc, p, t);
            return;
        }
        if (afloat && driver.task() == null && p != null && mc.level != null) {
            hold(mc, p);
            return;
        }
        if (driver.task() == null) {
            if (keys.moving() || hitting || sprinting || (p != null && p.input instanceof NavInput)) {
                letGo(mc);
            }
            return;
        }
        if (p == null || mc.level == null || mc.gameMode == null) {
            String line = driver.stop("the world is gone");
            keys.releaseAll();
            hitting = false;
            say(line);
            return;
        }
        if (hitting) {
            ((DriveMixinGameModeAccess) mc.gameMode).entropybot$setDestroying(true);     // Baritone's restore of last tick's hold
        }
        Driver.Task task = driver.task();
        Driver.Act act = driver.tick(see(mc, p, task));
        if (act.ended() != null && task instanceof Driver.Break) broke = new Broke(act.ok(), act.ended());
        keys.set(act.keys());
        if (keys.moving() && !(p.input instanceof NavInput)) {
            p.input = new NavInput(keys);
        } else if (!keys.moving() && p.input instanceof NavInput) {
            p.input = new KeyboardInput(mc.options);
        }
        if (act.look() != null) {
            LookMath.Turn n = LookMath.step(p.getYRot(), p.getXRot(), act.look().yaw(), act.look().pitch(), config.maxTurn(), mc.options.sensitivity().get());
            p.setYRot(n.yaw());
            p.setXRot(n.pitch());
        }
        HitResult hr = p.pick(p.blockInteractionRange(), 1.0f, false);
        if (act.hit() && hr instanceof BlockHitResult b && hr.getType() == HitResult.Type.BLOCK && on(task, b, false)) {
            if (mc.gameMode.continueDestroyBlock(b.getBlockPos(), b.getDirection())) {
                p.swing(InteractionHand.MAIN_HAND);
            }
            hitting = mc.gameMode.isDestroying();
            ((DriveMixinGameModeAccess) mc.gameMode).entropybot$setDestroying(false);   // vanilla's continueAttack(false) must not abort it
        } else if (hitting) {
            mc.gameMode.stopDestroyBlock();
            hitting = false;
        }
        if (act.use() && hr instanceof BlockHitResult b && hr.getType() == HitResult.Type.BLOCK && on(task, b, true)) {
            InteractionResult r = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, b);
            if (r.consumesAction()) {
                p.swing(InteractionHand.MAIN_HAND);
            }
        }
        if (act.ended() != null) {
            letGo(mc);
            say(act.ended() + (act.ok() ? "" : " [failed]"));
        }
    }

    /**
     * Review 2026-11-27: the hit or click goes only to the task's own block (a break) or a support face next to the
     * cell (a place), read after this tick's turn, never to whatever the head ended on.
     */
    private static boolean on(Driver.Task task, BlockHitResult b, boolean place) {
        if (!place && task instanceof Driver.Break br) {
            return b.getBlockPos().equals(new BlockPos(br.pos().x, br.pos().y, br.pos().z));
        }
        if (place && task instanceof Driver.Place pl) {
            return b.getBlockPos().relative(b.getDirection()).equals(new BlockPos(pl.pos().x, pl.pos().y, pl.pos().z));
        }
        return false;
    }

    /** Review 2026-11-27: after a failed tick the driver stops and lets go, so no key stays held. */
    public void panic(Throwable why) {
        try {
            search.cancel();
            // F1 review 3: the trip ends as an error, then the pilot and driver stop (each guarded, so a failing
            // bookkeeping step never leaves the pilot driving into the same error every tick)
            try { tripEnded(false, Trip.Stage.ERROR, "error: " + why); } catch (RuntimeException e) { Quiet.warn("DriveLive.panic: the trip's end was not recorded", e); }
            String route = pilot.stop("error: " + why);
            if (route != null) say(route + " [failed]");
            String line = driver.stop("error: " + why);
            letGo(Minecraft.getInstance());
            if (line != null) {
                say(line + " [failed]");
            }
        } catch (Throwable caught) {
            keys.releaseAll();
            hitting = false;
            Quiet.warn("DriveLive.panic failed, keys released", caught);
        }
    }

    private Driver.See see(Minecraft mc, LocalPlayer p, Driver.Task t) {
        Driver.Target target = switch (t) {
            case Driver.Break b -> breakTarget(mc, p, b.pos());
            case Driver.Place pl -> placeTarget(mc, p, pl.pos());
            default -> null;
        };
        return new Driver.See(p.getYRot(), p.getXRot(), p.getX(), p.getZ(), mc.isPaused(), baritoneDriving(), mc.level == level, target);
    }

    private Driver.Target breakTarget(Minecraft mc, LocalPlayer p, BetterBlockPos cell) {
        BlockPos pos = new BlockPos(cell.x, cell.y, cell.z);
        BlockState st = mc.level.getBlockState(pos);
        BlockHitResult under = crosshair(p);
        boolean empty = st.isAir() || st.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock;   // grass and snow can be broken, whatever may be placed into them
        Vec3 aim = empty ? null : visible(mc, p, pos);
        String refusal = null;
        if (!empty && aim == null) {
            refusal = String.format(Locale.ROOT, "no face of %s in sight within reach (%.1f blocks, reach %.1f)",
                    name(st), Math.sqrt(p.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos))), p.blockInteractionRange());
        }
        LookMath.Turn turn = aim == null ? new LookMath.Turn(p.getYRot(), p.getXRot()) : LookMath.toward(p.getX(), p.getEyeY(), p.getZ(), aim.x, aim.y, aim.z);
        boolean on = under != null && under.getBlockPos().equals(pos);
        return new Driver.Target(empty, turn, on, empty ? 0f : st.getDestroyProgress(p, mc.level, pos), refusal, describe(mc, under));
    }

    private Driver.Target placeTarget(Minecraft mc, LocalPlayer p, BetterBlockPos cell) {
        BlockPos pos = new BlockPos(cell.x, cell.y, cell.z);
        BlockState st = mc.level.getBlockState(pos);
        BlockHitResult under = crosshair(p);
        boolean empty = st.isAir() || st.canBeReplaced();
        String refusal = null;
        Vec3 aim = null;
        Direction face = null;
        BlockPos support = null;
        if (empty) {
            ItemStack held = p.getMainHandItem();
            if (SpareBlocks.count(held) == 0) {
                refusal = SpareBlocks.none(p);
            } else if (p.getBoundingBox().intersects(new AABB(pos))) {
                refusal = "I stand in " + pos.toShortString();
            } else {
                for (Direction d : Direction.values()) {
                    BlockPos s = pos.relative(d);
                    BlockState ss = mc.level.getBlockState(s);
                    if (ss.isAir() || ss.canBeReplaced()) {
                        continue;
                    }
                    Vec3 point = Vec3.atCenterOf(pos).add(d.getStepX() * 0.51, d.getStepY() * 0.51, d.getStepZ() * 0.51);  // structural: just past the shared face
                    BlockHitResult r = ray(mc, p, point);
                    if (r != null && r.getBlockPos().equals(s) && r.getDirection() == d.getOpposite()) {
                        aim = point;
                        face = d.getOpposite();
                        support = s;
                        break;
                    }
                }
                if (aim == null) {
                    refusal = "no face to place against in sight within reach (reach " + p.blockInteractionRange() + ")";
                }
            }
        }
        LookMath.Turn turn = aim == null ? new LookMath.Turn(p.getYRot(), p.getXRot()) : LookMath.toward(p.getX(), p.getEyeY(), p.getZ(), aim.x, aim.y, aim.z);
        boolean on = under != null && support != null && under.getBlockPos().equals(support) && under.getDirection() == face;
        return new Driver.Target(empty, turn, on, 0f, refusal, empty ? describe(mc, under) : name(st));
    }

    /** The first of the block's centre and its six face centres the eyes see within reach, or null. */
    public static Vec3 visible(Minecraft mc, LocalPlayer p, BlockPos pos) {
        List<Vec3> points = new ArrayList<>();
        points.add(Vec3.atCenterOf(pos));
        for (Direction d : Direction.values()) {
            points.add(Vec3.atCenterOf(pos).add(d.getStepX() * 0.49, d.getStepY() * 0.49, d.getStepZ() * 0.49));   // structural: just inside a face
        }
        for (Vec3 v : points) {
            BlockHitResult r = ray(mc, p, v);
            if (r != null && r.getBlockPos().equals(pos)) {
                return v;
            }
        }
        return null;
    }

    /** The block the eyes' ray toward {@code point} hits within reach, or null. */
    static BlockHitResult ray(Minecraft mc, LocalPlayer p, Vec3 point) {
        Vec3 eye = p.getEyePosition();
        Vec3 dir = point.subtract(eye);
        if (dir.length() > p.blockInteractionRange() + 0.87) {                      // structural: half a block's diagonal
            return null;
        }
        Vec3 end = eye.add(dir.normalize().scale(p.blockInteractionRange()));
        BlockHitResult r = mc.level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, p));
        return r.getType() == HitResult.Type.BLOCK ? r : null;
    }

    static BlockHitResult crosshair(LocalPlayer p) {
        HitResult hr = p.pick(p.blockInteractionRange(), 1.0f, false);
        return hr instanceof BlockHitResult b && hr.getType() == HitResult.Type.BLOCK ? b : null;
    }

    private static String describe(Minecraft mc, BlockHitResult under) {
        return under == null ? "nothing in reach" : name(mc.level.getBlockState(under.getBlockPos())) + " at " + under.getBlockPos().toShortString()
                + " (" + under.getDirection().getName() + " face)";
    }

    private static String name(BlockState st) {
        return st.getBlock().builtInRegistryHolder().key().location().getPath();
    }

    /** Puts the best tool (a break) or a full block (a place) in the hand; says what it chose, or "" for a look or walk. */
    private static String hand(Minecraft mc, LocalPlayer p, Driver.Task t) {
        BlockPos pos = switch (t) {
            case Driver.Break b -> new BlockPos(b.pos().x, b.pos().y, b.pos().z);
            case Driver.Place pl -> new BlockPos(pl.pos().x, pl.pos().y, pl.pos().z);
            default -> null;
        };
        if (pos == null) {
            return "";
        }
        BlockState st = mc.level.getBlockState(pos);
        var inv = p.getInventory();
        List<HotbarChoice.Slot> bag = new ArrayList<>();
        for (int i = 0; i < 36; i++) {                                               // structural: the player inventory's 36 slots
            ItemStack s = inv.getItem(i);
            if (s.isEmpty() && i != inv.selected) {
                continue;
            }
            boolean correct = !st.requiresCorrectToolForDrops() || s.isCorrectToolForDrops(st);
            bag.add(new HotbarChoice.Slot(i, s.getCount(), s.isEmpty() ? 1f : s.getDestroySpeed(st), correct, SpareBlocks.count(s) > 0));
        }
        int pick = t instanceof Driver.Break ? HotbarChoice.tool(bag, inv.selected) : HotbarChoice.block(bag, inv.selected);
        if (pick < 0) {
            return t instanceof Driver.Break ? "hand: " + itemName(p.getMainHandItem()) + " (nothing breaks it better)" : "hand: " + SpareBlocks.none(p);
        }
        if (pick != inv.selected) {
            if (pick < 9) {                                                          // structural: the hotbar is slots 0-8
                inv.selected = pick;
            } else if (!Hotbar.toHand(mc, p, pick)) {
                return "hand: " + itemName(inv.getItem(pick)) + " is in the bag but a menu is open";
            }
        }
        return "hand: " + itemName(p.getMainHandItem()) + " (slot " + inv.selected + ")";
    }

    /** A stack that places a full solid block that stays put (no falling block, no block entity). */
    static boolean fullBlock(ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) {
            return false;
        }
        if (bi.getBlock() instanceof FallingBlock || bi.getBlock() instanceof EntityBlock) {
            return false;
        }
        BlockState st = bi.getBlock().defaultBlockState();
        return st.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    private static String itemName(ItemStack s) {
        return s.isEmpty() ? "empty hand" : s.getItem().builtInRegistryHolder().key().location().getPath();
    }

    /** One pilot tick: the move's keys, the head's yaw (walking turns at walkTurn a tick), sprint, the trip's next part. */
    private void pilotTick(Minecraft mc, LocalPlayer p) {
        if (p == null || mc.level == null) {
            tripEnded(false, Trip.Stage.WORLD_GONE, "the world is gone");
            String line = stopRoute("the world is gone");
            keys.releaseAll();
            sprinting = false;
            say(line);
            return;
        }
        if (hitting && mc.gameMode != null) {
            ((DriveMixinGameModeAccess) mc.gameMode).entropybot$setDestroying(true);     // Baritone's restore of last tick's hold
        }
        MoveDriver.Body b = new MoveDriver.Body(p.getX(), p.getY(), p.getZ(), p.getDeltaMovement().x, p.getDeltaMovement().y, p.getDeltaMovement().z,
                p.onGround(), p.horizontalCollision, p.getYRot(), p.getXRot());
        LiveRoute r = route;
        MoveDriver.MoveWorld w = r.world();
        LiveHands hands = new LiveHands(mc, p, r.view);
        Pilot.Act act;
        if (steer != null) steer.newTick();
        try {
            act = pilot.tick(b, w, hands, mc.isPaused(), baritoneDrivingNow(), mc.level == level, r::impossible);
        } catch (RuntimeException | LinkageError e) {
            if (steer == null) throw e;
            GhostSteer.warn(e);                                                  // the ghost broke: steering off for this trip
            steer = null;
            pilot.ghost(null);
            say("steer: OFF for this trip, the ghost failed (" + e + ")");
            act = pilot.tick(b, w, hands, mc.isPaused(), baritoneDriving(), mc.level == level, r::impossible);
        }
        if (SimShow.on) SimShow.publishTest(pilot.heldChoice());                // aa nav show: this tick's tries (none: the last test stays)
        String news = pilot.takeNews();
        if (news != null) say(news);
        if (SimShow.on && pilot.steerOnly() && steer != null && steer.lastRollout() != null) showSteerTrip(steer.lastRollout());
        if (pilot.steering() != lastSteer) {
            say("steer: " + pilot.steering().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ') + " at " + pilot.where()
                    + String.format(java.util.Locale.ROOT, " (feet %.1f %.1f %.1f)", p.getX(), p.getY(), p.getZ()));
            lastSteer = pilot.steering();
        }
        if (pilot.steering() == Pilot.Steer.OFF) check.tick();                   // while steering the ghost is the steerer's
        if (act.replan()) {
            check.realEnded(io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.PART_DONE, "");
            keys.releaseAll();                                                 // nothing held while the next part is searched
            partEnded(NavPricing.INSTANCE.start());
            if (idleParts >= MAX_PARTS) {
                letGo(mc);
                tripEnded(false, Trip.Stage.GAVE_UP, "gave up after " + parts + " parts, the last " + idleParts + " no nearer to the goal");
                pilot.stop("gave up");
                say(pilot.name() + ": gave up after " + parts + " parts, the last " + idleParts + " no nearer to the goal [failed]");
                return;
            }
            plan(p, false, false);
            if (!pilot.driving()) {
                letGo(mc);
            }
            return;
        }
        keys.set(act.keys());
        if (keys.moving() && !(p.input instanceof NavInput)) {
            p.input = new NavInput(keys);
        } else if (!keys.moving() && p.input instanceof NavInput) {
            p.input = new KeyboardInput(mc.options);
        }
        boolean sprint = keys.isDown(Keys.Key.SPRINT) && keys.isDown(Keys.Key.FORWARD);
        boolean fed = p.getFoodData().getFoodLevel() > 6 || p.getAbilities().mayfly;   // structural: LocalPlayer.hasEnoughFoodToStartSprinting
        if (sprint && fed && !p.horizontalCollision && !p.isSprinting()) {   // again after vanilla dropped it (a bump)
            p.setSprinting(true);
        } else if (!sprint && sprinting && p.isSprinting()) {
            p.setSprinting(false);
        }
        sprinting = sprint;
        if (act.yaw() != null || act.pitch() != null) {
            float ty = act.yaw() == null ? p.getYRot() : act.yaw(), tp = act.pitch() == null ? p.getXRot() : act.pitch();
            LookMath.Turn n = LookMath.step(p.getYRot(), p.getXRot(), ty, tp, config.walkTurn(), mc.options.sensitivity().get());
            p.setYRot(n.yaw());
            p.setXRot(n.pitch());
        }
        if (act.ended() != null && !act.ok() && !Pilot.letGo(act.ended()) && retries < io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.retries") && idleParts < MAX_PARTS) {
            // no Baritone (m0j 2026-11-29): a failed move plans again from where the body stands, as Baritone recalculates
            // (cloud lane 11: a route priced two places with one block in the bag failed at the second place)
            retries++;
            String why = act.ended().substring(Math.max(0, act.ended().indexOf(": ") + 2));
            if (why.startsWith(Pilot.PLUG)) plugOff = true;                     // a plug that failed is not tried again this trip
            check.realEnded(io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.FAILED, why);
            letGo(mc);                                                         // review: the old hand wish, sprint and break end too
            LOG.info("[entropybot] nav failure (move failed, planning again {} of {}): {} - {}", retries, io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.retries"), trip.name(), why);
            say(act.ended() + " - planning again from here (" + retries + " of " + io.github.mojolowjo.entropybot.aa.brain.Tuning.i("nav.retries") + ")");
            plan(p, true, false);
            if (!pilot.driving()) {
                letGo(mc);
            }
            return;
        }
        if (act.ended() != null) {
            check.realEnded(act.ok() ? io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.ARRIVED
                            : Pilot.letGo(act.ended()) ? io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.UNKNOWN   // PR 6 review: not the route's fault
                            : io.github.mojolowjo.entropybot.nav.check.CheckBook.Real.FAILED,
                    act.ended().substring(Math.max(0, act.ended().indexOf(": ") + 2)));
            tripEnded(act.ok(), Pilot.letGo(act.ended()) ? Trip.Stage.STOPPED : Trip.Stage.MOVE_FAILED,     // F1 review 1: a pause, Baritone or a world change is not our nav's failure
                    act.ended().substring(Math.max(0, act.ended().indexOf(": ") + 2)));
            letGo(mc);
            say(act.ended() + (act.ok() ? "" : " [failed]"));
            return;
        }
        hands(mc, p, act.hand());
    }

    private MoveDriver.Hand wish;
    private int useWait;

    /**
     * Nav step 9b: the move's hand wish. A new wish puts the best tool (a break) or a full block (a place) in the hand and
     * says so; the hit or click goes only to the wished cell (a break: the crosshair on it; a place: on a face next to it,
     * or on the replaceable cell itself), read after this tick's turn; the guard may refuse a break, which stops the trip.
     */
    private void hands(Minecraft mc, LocalPlayer p, MoveDriver.Hand h) {
        if (h == null || mc.gameMode == null) {
            if (hitting && mc.gameMode != null) {
                mc.gameMode.stopDestroyBlock();
            }
            hitting = false;
            wish = null;
            return;
        }
        BlockPos pos = new BlockPos(h.cell().x, h.cell().y, h.cell().z);
        if (h.use()) {                                                           // m0j 2026-11-30 edge lanes: open a door or a gate
            if (hitting) {                                                       // review: a break in progress ends first
                mc.gameMode.stopDestroyBlock();
                hitting = false;
            }
            if (wish == null || !wish.use() || !wish.cell().equals(h.cell())) {
                say(pilot.name() + ": " + pilot.where() + ", open " + pos.toShortString());
                useWait = 0;
            }
            wish = h;
            BlockHitResult hr = crosshair(p);
            if (h.click() && useWait-- <= 0 && hr != null && hr.getBlockPos().equals(pos)) {
                InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hr);
                if (res.consumesAction()) {
                    p.swing(InteractionHand.MAIN_HAND);
                }
                useWait = 8;                                                     // structural: twice vanilla's right-click delay, so a slow server's reply is not undone by a second click
            }
            return;
        }
        boolean fresh = wish == null || wish.place() != h.place() || !wish.cell().equals(h.cell());
        wish = h;
        if (!h.place() && fresh && Guard.INSTANCE.vetoBreak(pos)) {
            tripEnded(false, Trip.Stage.GUARD, "the guard refuses to break " + pos.toShortString());
            String line = stopRoute("the guard refuses to break " + pos.toShortString() + " (its log line says why)");
            letGo(mc);
            say(line + " [failed]");
            return;
        }
        if (fresh || (h.place() && SpareBlocks.count(p.getMainHandItem()) == 0)) {
            Driver.Task t = h.place() ? new Driver.Place(h.cell()) : new Driver.Break(h.cell());
            String chose = hand(mc, p, t);
            if (fresh) {                                                         // PR 5 review: said once per wish, not every retry
                say(pilot.name() + ": " + pilot.where() + ", " + (h.place() ? "place at " : "break ") + pos.toShortString() + ", " + chose);
            }
        }
        BlockHitResult hr = crosshair(p);
        if (!h.place() && h.click() && hr != null && hr.getBlockPos().equals(pos)) {
            if (mc.gameMode.continueDestroyBlock(hr.getBlockPos(), hr.getDirection())) {
                p.swing(InteractionHand.MAIN_HAND);
            }
            hitting = mc.gameMode.isDestroying();
            ((DriveMixinGameModeAccess) mc.gameMode).entropybot$setDestroying(false);   // vanilla's continueAttack(false) must not abort it
        } else if (hitting) {
            mc.gameMode.stopDestroyBlock();
            hitting = false;
        }
        if (h.place() && h.click() && hr != null && SpareBlocks.count(p.getMainHandItem()) > 0
                && (hr.getBlockPos().equals(pos) || (hr.getBlockPos().relative(hr.getDirection()).equals(pos)
                && io.github.mojolowjo.entropybot.nav.rules.BlockRules.canPlaceAgainst(route.view, hr.getBlockPos().getX(), hr.getBlockPos().getY(), hr.getBlockPos().getZ())))) {
            // PR 5 review: only against a block the fork places against (READY_TO_PLACE), never a chest or door
            InteractionResult res = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, hr);
            if (res.consumesAction()) {
                p.swing(InteractionHand.MAIN_HAND);
            }
        }
    }

    private void letGo(Minecraft mc) {
        keys.releaseAll();
        wish = null;
        LocalPlayer p = mc.player;
        if (sprinting && p != null) {
            p.setSprinting(false);
        }
        sprinting = false;
        if (p != null && p.input instanceof NavInput) {
            p.input = new KeyboardInput(mc.options);
        }
        if (hitting && mc.gameMode != null) {
            ((DriveMixinGameModeAccess) mc.gameMode).entropybot$setDestroying(true);
            mc.gameMode.stopDestroyBlock();
        }
        hitting = false;
    }

    /** Steering S4: ticks after a reflex was told to stop in which Baritone's last process may still show in control. */
    static final int BARITONE_GRACE_TICKS = 5;                                  // structural: a few ticks for Baritone's control manager to clear
    private int baritoneGrace;

    /** Baritone drives, past the grace ticks after a reflex handed over. */
    private boolean baritoneDrivingNow() {
        if (baritoneGrace > 0) {
            baritoneGrace--;
            return false;
        }
        return baritoneDriving();
    }

    private static boolean baritoneDriving() {
        try {
            IBaritone b = BaritoneAPI.getProvider().getPrimaryBaritone();
            return b != null && (b.getPathingBehavior().isPathing() || b.getPathingControlManager().mostRecentInControl().isPresent());
        } catch (Throwable t) {
            Quiet.warn("DriveLive.baritoneDriving failed, counting Baritone as driving", t);
            return true;
        }
    }

    private static int[] here(LocalPlayer p) { return new int[]{p.getBlockX(), p.getBlockY(), p.getBlockZ()}; }

    private void say(String line) {
        last = line;
        LOG.info("[entropybot] nav {}", line);
    }
}
