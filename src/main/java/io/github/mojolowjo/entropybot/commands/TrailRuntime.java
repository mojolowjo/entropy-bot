package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.TickPrice;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.trail.Trail;
import io.github.mojolowjo.entropybot.aa.trail.Trails;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * D4 adapter: records the trail from the feet each client tick (only an on-ground cell change does any work), reads the
 * world's trail.json at join and writes it every trail.saveS when changed, notes the fork's saved routes (IPricedPath
 * routeCounts, read by name: rule 7 "not readable in this fork jar"), and prices one level up from Baritone's own costs
 * ({@link #climb}). Loader notes: vanilla LocalPlayer#blockPosition / onGround, Level block states and
 * ItemStack#getDestroySpeed through GameTimesLive; Baritone's ActionCosts and Settings; BotFiles for the file. Client
 * thread only; never throws.
 */
public final class TrailRuntime {
    private static final Logger LOG = LoggerFactory.getLogger("entropybot");

    private TrailRuntime() {}

    private static BlockPos lastFeet;
    private static long lastSave;
    private static long forkSaved = -1;
    private static long probeLast = -1;

    /** The board's trails (null: no AA runtime yet). */
    static Trails trails() {
        Commands c = Core.INSTANCE.commands;
        return c == null || c.aaRuntime == null ? null : Trails.of(c.aaRuntime.bb);
    }

    /** The trail of the dimension the bot is in (null: no world or no runtime). */
    static Trail here() {
        Trails t = trails();
        var lv = Minecraft.getInstance().level;
        return t == null || lv == null ? null : t.of(io.github.mojolowjo.entropybot.guard.Guard.dimOf(lv));
    }

    public static void tick(long tick) {
        try {
            tickInner(tick);
        } catch (RuntimeException | LinkageError e) {
            LOG.warn("[entropybot] trail: the recorder failed this tick: {}", e.toString());
        }
    }

    private static void tickInner(long tick) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        Trails ts = trails();
        if (p == null || mc.level == null || ts == null) return;
        String key = Core.INSTANCE.worldKey();
        var files = Core.INSTANCE.files();
        if (key == null || files == null) return;
        if (!ts.loaded() || !key.equals(ts.world())) {
            LOG.info("[entropybot] trail: {}", ts.load(key, files.readJson(Trails.FILE)));
            lastFeet = null;
        }
        Trail t = ts.of(io.github.mojolowjo.entropybot.guard.Guard.dimOf(mc.level));
        t.loadedEmpty();
        noteForkRoute(t);
        if (StepSignalsLive.destroyStage(p) >= 0) t.breakTick();     // D4 pass two: breaking time is kept apart from the walk's seconds
        if (p.onGround()) {
            BlockPos f = p.blockPosition();
            if (!f.equals(lastFeet)) {
                lastFeet = f;
                int depth = Jobs.belowSurface(mc.level, f.getX(), f.getY(), f.getZ());
                int before = t.segs().size();
                // job-price (run JAO): hysteresis - a lip flicker neither opens nor clears (trail.openAfterS / openDepth / clearAfterS)
                String line = t.offer(new Trail.Cell(f.getX(), f.getY(), f.getZ()), tick, depth, Tuning.i("trail.jumpBlocks"),
                        Tuning.get("trail.openAfterS"), Tuning.i("trail.openDepth"), Tuning.get("trail.clearAfterS"));
                if (line != null) LOG.info("[entropybot] {}", line);
                if (probe() && t.segs().size() > before) {
                    var s = t.segs().get(t.segs().size() - 1);
                    LOG.info("[entropybot] probe trail: segment #{} {} -> {} {} {} s{} | {} segments", t.segs().size(), s.from().text(), s.to().text(),
                            s.oneWay() ? "ONE_WAY drop " + s.drop() : "WALK", Math.round(s.walkedS()), s.forkRoute() ? " (a fork route)" : "", t.segs().size());
                }
            }
        }
        if (probe() && tick - probeLast >= 20L * 60) {          // structural: one count line a minute (ticks)
            probeLast = tick;
            LOG.info("[entropybot] probe trail: {}", counts(t));
        }
        if (ts.dirty() && tick - lastSave >= 20L * Tuning.get("trail.saveS")) {   // structural: 20 ticks a second
            lastSave = tick;
            String r = files.writeJson(Trails.FILE, ts.save());
            if (r.startsWith("ok")) ts.written();
            else LOG.warn("[entropybot] trail: couldn't write {}: {}", Trails.FILE, r);
        }
    }

    static boolean probe() { return Tuning.get("debug.trailProbe") > 0; }

    /** "recorded N, chosen N, walked N, breaks N | OPEN, N segments". */
    static String counts(Trail t) {
        return "segments recorded " + t.recorded + ", trail chosen " + t.chosen + ", segments walked " + t.walked + ", breaks " + t.breaks
                + " | " + t.state() + ", " + t.segs().size() + " segments" + (t.broken() == null ? "" : ", " + t.broken());
    }

    /** D11 build 2: a route our pricing saved while a walk segment was walked marks that segment's stored route. */
    private static void noteForkRoute(Trail t) {
        long[] r = io.github.mojolowjo.entropybot.nav.drive.NavPricing.INSTANCE.queue().routeCounts();
        long saved = r[4];                                  // structural: {asked, reused, changed, not loaded, saved}
        if (forkSaved >= 0 && saved > forkSaved) t.forkSaved();
        forkSaved = saved;
    }

    /**
     * One level up in the chain's seconds, from our search's own costs: a pillar level (JUMP_ONE_BLOCK_COST + the walk lease's
     * blockPlacementPenalty, walk.placePenalty) and a dug stair level (ReflexGoals.digLevelTicks over the dearest of the
     * cells round the feet as the search prices a break: the best hotbar item's mining ticks + blockBreakAdditionalPenalty).
     */
    static Trail.Climb climb(LocalPlayer p) {
        double pillar = TickPrice.walkS(io.github.mojolowjo.entropybot.nav.cost.ActionCosts.JUMP_ONE_BLOCK_COST + Tuning.get("walk.placePenalty"));
        double stair = Double.NaN;
        try {
            var lv = p.level();
            BlockPos f = p.blockPosition();
            double penalty = io.github.mojolowjo.entropybot.nav.config.NavConfig.defaults().breaking().blockBreakAdditionalPenalty();
            double dearest = 0;
            for (BlockPos q : new BlockPos[]{f.above(2), f.north().above(), f.south().above(), f.east().above(), f.west().above()}) {
                if (!lv.isLoaded(q)) continue;
                var st = lv.getBlockState(q);
                if (st.getCollisionShape(lv, q).isEmpty() || st.getDestroySpeed(lv, q) < 0) continue;
                double best = GameTimesLive.breakSeconds(p, st, net.minecraft.world.item.ItemStack.EMPTY);
                for (int i = 0; i < net.minecraft.world.entity.player.Inventory.getSelectionSize(); i++) {
                    var it = p.getInventory().getItem(i);
                    if (!it.isEmpty()) best = Math.min(best, GameTimesLive.breakSeconds(p, st, it));
                }
                dearest = Math.max(dearest, best * io.github.mojolowjo.entropybot.aa.brain.GameTimes.TPS + penalty);
            }
            if (!Double.isInfinite(dearest)) stair = TickPrice.walkS(io.github.mojolowjo.entropybot.aa.moves.ReflexGoals.digLevelTicks(dearest));
        } catch (RuntimeException | LinkageError e) {
            LOG.info("[entropybot] trail: the stair level price was not read ({}); the pillar price alone", e.toString());
        }
        int throwaway = 0;
        try {
            throwaway = io.github.mojolowjo.entropybot.aa.AaEscape.throwaway(io.github.mojolowjo.entropybot.gui.Gui.inventory(p));
        } catch (RuntimeException | LinkageError e) {
            LOG.info("[entropybot] trail: the bag's throwaway blocks were not read ({}); no pillar price", e.toString());
        }
        return new Trail.Climb(pillar, stair, throwaway);
    }

    /**
     * D4 pass two: the trail's return price from the feet, on to {@code target} from the trail's start, added once: the
     * stored route from the start to the target when one exists, or the estimate from the start. {@code target} null: nothing on (the target is chosen at the start).
     */
    static Trail.Price priced(LocalPlayer p, Trail t, int[] target) {
        Trail.Price pr = t.price(climb(p), Core.INSTANCE.tick());
        if (pr == null || !pr.whole() || target == null || t.start() == null) return pr;
        double ticks = Trail.routeTicks(routeList(), t.start(), target, Tuning.i("trail.routeReach"));
        if (!Double.isNaN(ticks)) return pr.on(TickPrice.walkS(ticks), "a stored route");
        double e = LivePathPrice.INSTANCE.estimateFrom(t.start().arr(), target[0], target[1], target[2]);
        return pr.on(e, Double.isNaN(e) ? "no stored route and no estimate from " + t.start().text() : "the estimate, no stored route");
    }

    /** The routes our pricing keeps in this world. */
    static java.util.List<String> routeList() { return io.github.mojolowjo.entropybot.nav.drive.NavPricing.INSTANCE.queue().routeList(); }

    /**
     * D4: the walk back by the trail, one goal of our nav at a time, newest first. One that
     * ends short breaks the trail there with its reason (rule 7). Shared by the deposit and the walk up to the surface.
     */
    static final class Walker {
        enum State { RUNNING, DONE, BROKEN }
        record Tick(State state, String line) {}

        private final String who;
        private final java.util.List<Trail.Goal> goals;
        /** job-climb: how the price climbs the one-way segments (null: no climb, or no level price). */
        private final Trail.ClimbHow how;
        private int idx;
        private GoalWalk walk;
        private Trail.Leg leg = Trail.Leg.WALK;

        Walker(String who, Trail t) {
            this.who = who;
            this.goals = t.way(Tuning.i("trail.climbLegUp"));
            t.chosen++;
            Trail.ClimbHow h = null;
            int levels = t.levels();
            var p = net.minecraft.client.Minecraft.getInstance().player;
            if (levels > 0 && p != null) {
                h = climb(p).how(levels);
                LOG.info("[entropybot] trail: {} climbs {} one-way level{} as priced: {}", who, levels, levels == 1 ? "" : "s",
                        h == null ? "no level price (a plain walk up)" : h == Trail.ClimbHow.PILLAR ? "a pillar (placing the bag's spare blocks, no breaks)" : "dug stairs");
            }
            this.how = h;
        }

        int size() { return goals.size(); }

        void cancel() {
            if (walk != null) walk.cancel("the trail leg is over");
            walk = null;
        }

        private boolean arrived(Trail.Leg l, BlockPos at, LocalPlayer p) {
            return l.exact() ? p.blockPosition().equals(at) : StepHands.beside(at, p);
        }

        Tick tick(LocalPlayer p) {
            Trail t = here();
            if (t == null || t.state() != Trail.State.OPEN || idx >= goals.size()) {
                cancel();
                if (t != null && t.state() == Trail.State.OPEN) {
                    String line = t.clear("back at its start by the walk back");
                    if (line != null) LOG.info("[entropybot] {}", line);
                }
                return new Tick(State.DONE, who + ": back at the trail's start");
            }
            var g = goals.get(idx);
            BlockPos at = new BlockPos(g.at().x(), g.at().y(), g.at().z());
            Trail.Leg l = walk != null ? leg : Trail.leg(g, how);
            if (arrived(l, at, p)) {
                cancel();
                idx++;
                t.walked++;
                if (probe()) LOG.info("[entropybot] probe trail: walked to {} ({} of {}) | {}", g.at().text(), idx, goals.size(), counts(t));
                return new Tick(State.RUNNING, who + ": by the trail, at " + g.at().text());
            }
            if (walk == null) {
                io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.setIntent(io.github.mojolowjo.entropybot.guard.BreakPolicy.Intent.TRAVEL, who);     // keep-out and the stations judged as travel
                leg = l;
                // the leg as the price chose it: a pillar places and breaks nothing, stairs and plain walks as any walk
                var ask = l.exact() ? GoalWalk.Ask.into(at) : GoalWalk.Ask.beside(at);
                walk = GoalWalk.start(p, ask.hands(!Boolean.FALSE.equals(l.breaks()), !Boolean.FALSE.equals(l.place())), who + " by the trail");
                String as = l == Trail.Leg.WALK ? "" : " as " + l.how();
                return new Tick(State.RUNNING, who + ": by the trail to " + g.at().text() + as + " (" + (idx + 1) + " of " + goals.size() + ")");
            }
            if (walk.state() != GoalWalk.State.RUNNING) {
                var end = walk.end();
                var again = walk.again();
                if (again == GoalWalk.Again.WAIT) return new Tick(State.RUNNING, who + ": by the trail to " + g.at().text() + " - " + walk.waitText());
                walk = null;
                if (again == GoalWalk.Again.START)      // stopped from outside: no fact about the trail, the leg starts again
                    return new Tick(State.RUNNING, who + ": by the trail to " + g.at().text() + " - its walk was stopped (" + end.why() + ")");
                String why = end == null ? "it arrived beside it" : end.text();
                return new Tick(State.BROKEN, t.breakAt(g, Trail.breakText(g.at().text(), leg, Jobs.fmt(Jobs.here(p)), why)));
            }
            return new Tick(State.RUNNING, who + ": by the trail to " + g.at().text() + " - walking (" + Jobs.fmt(Jobs.here(p)) + ")");
        }
    }
}
