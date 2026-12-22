package io.github.mojolowjo.entropybot.commands;

import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.aa.brain.GameClock;
import io.github.mojolowjo.entropybot.aa.moves.StationPlace;
import io.github.mojolowjo.entropybot.clear.OwnStations;
import io.github.mojolowjo.entropybot.gui.Gui;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.hands.HandWorld;
import io.github.mojolowjo.entropybot.hands.OwnHand;
import io.github.mojolowjo.entropybot.hands.PlaceCells;
import io.github.mojolowjo.entropybot.nav.drive.DriveLive;
import io.github.mojolowjo.entropybot.nav.drive.HandSight;
import io.github.mojolowjo.entropybot.nav.drive.HandTouch;
import io.github.mojolowjo.entropybot.nav.drive.NavPricing;
import io.github.mojolowjo.entropybot.nav.search.goals.Goal;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalBesideBlock;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalComposite;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalNear;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalReachBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.slf4j.Logger;

import java.util.List;
import java.util.Set;

/**
 * Off-baritone step 5: the game as the hands see it ({@link HandWorld}): the live level, the bag, the guard, our nav's walks
 * ({@link GoalWalk}) and the driver's look and click ({@link DriveLive#touch}). It decides nothing; {@link OwnHand} and
 * {@link PlaceCells} do. Game thread only. Pure: no (JUnit: OwnHandTest runs the hands on a fake). Loader notes: vanilla
 * {@code Level}, {@code BlockState}, {@code Inventory}, {@code Level#isUnobstructed}, registries; the same on Fabric.
 */
public final class HandsLive implements HandWorld {
    private static final Logger LOG = LogUtils.getLogger();

    private static final double INNER = 0.5;                                   // structural: the feet end somewhere in the cell, not at its middle
    private static final int HAND_BREAK = 30, WRONG_TOOL = 100;                // game fact: hardness times this over the tool's speed is a break in ticks
    private static final int MS_PER_TICK = 50;                                 // game fact: 20 ticks a second
    private static final int NEAR = 2;                                         // structural: near enough for its chunk to be there
    private static final int SLOTS = 36;                                       // game fact: the player inventory has 36 slots

    /** The game's own hands. */
    public static OwnHand hand() {
        HandsLive w = new HandsLive();
        return new OwnHand(w, w::near, at -> DriveLive.INSTANCE.touch(new HandTouch(null, null, new Vec3(at[0], at[1], at[2]), false, false, false)));
    }

    private static LocalPlayer p() { return Minecraft.getInstance().player; }
    private static Level lv() { return Minecraft.getInstance().level; }

    // ---- the cell for "near me" ----

    /** A table or furnace is used from here and taken back through the same side, so one side will do; a chest stays. */
    private PlaceCells.Ask near(String item, BlockPos feet, int radius) {
        if (!OwnStations.station(item) && !OwnStations.container(item)) return new PlaceCells.Ask(feet, feet, Math.max(1, radius), false, false);
        int[] f = {feet.getX(), feet.getY(), feet.getZ()};
        StationPlace.Ask a = StationPlace.ask(f, Jobs.feetSurface(lv(), f[0], f[1], f[2]), StationPlace.base);
        LOG.info("[entropybot] hands: place {} {} (reach {})", item, a.why(), a.radius());
        return new PlaceCells.Ask(feet, new BlockPos(a.center()[0], a.center()[1], a.center()[2]), a.radius(), a.surface(), !OwnStations.container(item));
    }

    @Override public PlaceCells.World cells(String item) {
        LocalPlayer p = p();
        Level lv = lv();
        BlockState block = item(item) instanceof BlockItem b ? b.getBlock().defaultBlockState() : null;
        return new PlaceCells.World() {
            @Override public boolean empty(BlockPos q) {
                BlockState s = lv.getBlockState(q);
                return s.canBeReplaced() && s.getFluidState().isEmpty();
            }
            @Override public boolean solidTop(BlockPos q) { return lv.getBlockState(q).isFaceSturdy(lv, q, Direction.UP); }
            @Override public boolean wet(BlockPos q) { return !lv.getFluidState(q).isEmpty(); }
            @Override public boolean falls(BlockPos q) { return lv.getBlockState(q).getBlock() instanceof FallingBlock; }
            @Override public boolean obstructed(BlockPos q) { return block != null && !lv.isUnobstructed(block, q, CollisionContext.of(p)); }
            @Override public double breakTicks(BlockPos q) { return HandsLive.breakTicks(p, lv, q); }
            @Override public int surfaceY(int x, int z) {
                int y = io.github.mojolowjo.entropybot.world.SurfaceHeightLive.noLeaves(lv, x, z);
                return y == io.github.mojolowjo.entropybot.world.SurfaceHeight.NOT_KNOWN ? PlaceCells.NO_SURFACE : y;
            }
        };
    }

    /** The break's time with the best tool in the bag; infinite for what cannot be broken, holds things, or would let water or sand in. */
    private static double breakTicks(LocalPlayer p, Level lv, BlockPos q) {
        BlockState s = lv.getBlockState(q);
        float hard = s.getDestroySpeed(lv, q);
        if (s.isAir() || !s.getFluidState().isEmpty() || hard < 0 || s.hasBlockEntity() || OwnStations.mineAt(q.getX(), q.getY(), q.getZ())
                || OwnStations.station(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString()) || NavPricing.INSTANCE.noBreak(q.getX(), q.getY(), q.getZ()) != null) return Double.POSITIVE_INFINITY;
        double best = hard * (s.requiresCorrectToolForDrops() ? WRONG_TOOL : HAND_BREAK);
        for (ItemStack i : p.getInventory().items) {
            if (!i.isEmpty()) best = Math.min(best, hard * (!s.requiresCorrectToolForDrops() || i.isCorrectToolForDrops(s) ? HAND_BREAK : WRONG_TOOL) / Math.max(1f, i.getDestroySpeed(s)));
        }
        return best;
    }

    // ---- the state of things ----

    @Override public long tick() { return Core.INSTANCE.tick(); }
    @Override public boolean present() { return p() != null && lv() != null && Minecraft.getInstance().gameMode != null; }
    @Override public String held() {
        if (Core.INSTANCE.reflexes.hold()) return "a danger move has the bot";
        GoalWalk g = GoalWalk.running();
        return g != null && g != own ? "another walk drives (" + g.label() + ")" : null;
    }

    @Override public int ticks(int n) {
        LocalPlayer p = p();
        var info = p == null ? null : p.connection.getPlayerInfo(p.getUUID());
        return GameClock.latencyTicks(n) + (info == null ? 0 : info.getLatency() / MS_PER_TICK);
    }

    @Override public BlockPos feet() {
        int[] f = Jobs.here(p());
        return new BlockPos(f[0], f[1], f[2]);
    }

    @Override public boolean steady() { return p().onGround() || p().isInWater() || p().onClimbable(); }
    @Override public boolean loaded(BlockPos q) { return lv().isLoaded(q); }
    @Override public String name(BlockPos q) { return BuiltInRegistries.BLOCK.getKey(lv().getBlockState(q).getBlock()).getPath(); }
    @Override public Object state(BlockPos q) { return lv().getBlockState(q); }

    @Override public boolean air(BlockPos q) {
        BlockState s = lv().getBlockState(q);
        return s.isAir() || s.getBlock() instanceof LiquidBlock;
    }

    @Override public boolean soft(BlockPos q) { return lv().getBlockState(q).canBeReplaced(); }

    @Override public boolean holds(BlockPos q, String item) {
        BlockState s = lv().getBlockState(q);
        return !s.isAir() && s.getBlock().asItem() == item(item);
    }

    @Override public boolean supported(BlockPos q) {
        if (outline(q)) return true;
        for (Direction d : Direction.values()) if (support(q.relative(d))) return true;
        return false;
    }

    /** Something to click there that does not give way. */
    private static boolean support(BlockPos q) {
        BlockState s = lv().getBlockState(q);
        return !s.isAir() && !s.canBeReplaced() && !s.getShape(lv(), q).isEmpty();
    }

    /** Grass or thin snow in the cell: a click on it puts the block in its place. */
    private static boolean outline(BlockPos q) {
        BlockState s = lv().getBlockState(q);
        return !s.isAir() && s.canBeReplaced() && !s.getShape(lv(), q).isEmpty();
    }

    @Override public String inWay(BlockPos q, String item) {
        LocalPlayer p = p();
        BlockState s = item(item) instanceof BlockItem b ? b.getBlock().defaultBlockState() : null;
        VoxelShape v = s == null ? null : s.getCollisionShape(lv(), q, CollisionContext.of(p));
        if (v == null || v.isEmpty()) return null;
        AABB box = v.bounds().move(q);
        if (p.getBoundingBox().intersects(box)) return "I";
        for (Entity e : lv().getEntities(p, box)) if (!e.isRemoved() && e.blocksBuilding) return "a " + BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
        return null;
    }

    // ---- the bag ----

    private static Item item(String id) {
        ResourceLocation rl = ResourceLocation.tryParse(id);
        return rl == null ? Items.AIR : BuiltInRegistries.ITEM.get(rl);
    }

    @Override public int count(String item) { return p().getInventory().countItem(item(item)); }

    @Override public String notABlock(String item) {
        return item(item) instanceof BlockItem ? null : item + (item(item) == Items.AIR ? " is no item of this game" : " is not a block item (the hands place blocks only)");
    }

    @Override public String take(String item) {
        LocalPlayer p = p();
        Item it = item(item);
        if (p.getMainHandItem().is(it)) return null;
        var inv = p.getInventory();
        for (int i = 0; i < SLOTS; i++) {
            if (!inv.getItem(i).is(it) || inv.getItem(i).isEmpty()) continue;
            return io.github.mojolowjo.entropybot.engine.Hotbar.toHand(Minecraft.getInstance(), p, i) ? null : item + " is in the bag, but a menu is open";
        }
        return "no " + item.replaceFirst("^minecraft:", "") + " in the bag";
    }

    @Override public String inHand() {
        ItemStack s = p().getMainHandItem();
        return s.isEmpty() ? "nothing" : Gui.itemId(s).replaceFirst("^minecraft:", "");
    }

    @Override public int menu() { return p().containerMenu.containerId; }
    @Override public boolean screen() { return Minecraft.getInstance().screen != null; }
    @Override public void shutMenu() { if (p().containerMenu != p().inventoryMenu) p().closeContainer(); }

    // ---- the guard ----

    private static String guard(BlockPos q, String action) {
        Level lv = lv();
        var v = Guard.INSTANCE.core.checkUnlogged(Guard.dimOf(lv), q.getX(), q.getY(), q.getZ(), action, Guard.INSTANCE.infoFor(lv, q));
        return v.allowed() ? null : "the guard (" + action + "): " + v.reason();
    }

    @Override public String placeNo(BlockPos q) { return guard(q, "place"); }
    @Override public String breakNo(BlockPos q) { return guard(q, "break"); }

    @Override public String standNo(BlockPos f) {
        return FenceRules.walkVerdict(io.github.mojolowjo.entropybot.api.BotAPI.check(Guard.dimOf(lv()), f.getX(), f.getY(), f.getZ(), "go"));
    }

    // ---- the eyes ----

    private static Vec3 eye(LocalPlayer p, boolean sneak) { return new Vec3(p.getX(), p.getY() + p.getEyeHeight(sneak ? Pose.CROUCHING : Pose.STANDING), p.getZ()); }

    @Override public Aim see(BlockPos on, boolean top) { return see(p(), eye(p(), false), p().blockInteractionRange(), on, top); }

    private static Aim see(LocalPlayer p, Vec3 eye, double reach, BlockPos on, boolean top) {
        HandSight.Seen s = top ? HandSight.side(p, eye, reach, on, List.of(Direction.UP)) : HandSight.any(p, eye, reach, on);
        return s == null ? null : new Aim(on, s.face(), s.at(), false, top);
    }

    @Override public Aim seePlace(BlockPos cell) { return seePlace(p(), eye(p(), true), p().blockInteractionRange(), cell); }

    private static Aim seePlace(LocalPlayer p, Vec3 eye, double reach, BlockPos cell) {
        if (outline(cell)) {
            HandSight.Seen s = HandSight.any(p, eye, reach, cell);
            if (s != null) return new Aim(cell, null, s.at(), true, false);
        }
        for (Direction d : HandSight.FACE_ORDER) {
            BlockPos on = cell.relative(d.getOpposite());
            if (!support(on)) continue;
            HandSight.Seen s = HandSight.side(p, eye, reach, on, List.of(d));
            if (s != null) return new Aim(on, d, s.at(), true, false);
        }
        return null;
    }

    @Override public void touch(Aim a, boolean click) {
        if (a == null) { DriveLive.INSTANCE.touch(null); return; }
        var b = Jobs.baritone();
        if (b != null && !Jobs.baritoneIdle(b)) Jobs.cancelBaritone(b);         // goes with Baritone (off-baritone step 9)
        DriveLive.INSTANCE.touch(new HandTouch(a.on(), a.face(), a.at(), a.sneak(), a.item(), click));
    }

    @Override public Touched touched() {
        HandTouch.Result r = DriveLive.INSTANCE.touched();
        return r == null ? null : new Touched(r.clicked(), r.taken(), r.under());
    }

    // ---- the walk ----

    @Override public Walk walk(For what, BlockPos q, Set<BlockPos> refused, boolean dig) {
        if (what == For.NEAR) return mine(GoalWalk.start(p(), GoalWalk.Ask.to(new GoalNear(q, NEAR)), "near " + Jobs.fmt(new int[]{q.getX(), q.getY(), q.getZ()})));
        LocalPlayer p = p();
        double reach = p.blockInteractionRange() - INNER, eye = p.getEyeHeight(what == For.PLACE ? Pose.CROUCHING : Pose.STANDING);
        GoalReachBlock g = new GoalReachBlock(q, reach, eye, (x, y, z) -> !refused.contains(new BlockPos(x, y, z)) && !(what == For.PLACE && x == q.getX() && z == q.getZ() && y == q.getY() - 1)
                && LipGoals.standable(lv(), x, y, z) && standNo(new BlockPos(x, y, z)) == null, (x, y, z) -> {
            Vec3 e = new Vec3(x + 0.5, y + eye, z + 0.5);                      // structural: the middle of the cell
            return (what == For.PLACE ? seePlace(p, e, reach, q) : see(p, e, reach, q, what == For.CLICK)) != null;
        });
        if (g.isEmpty() && !dig) return null;
        // the dug way ends beside the block, never through it: its own cell and the one over it are no goal
        Goal beside = dig ? new GoalBesideBlock(q, false) : null;
        Goal goal = beside == null ? g : g.isEmpty() ? beside : new GoalComposite(g, beside);
        String label = (what == For.USE || what == For.CLICK ? "to use " : what == For.PLACE ? "to place at " : "to break ") + Jobs.fmt(new int[]{q.getX(), q.getY(), q.getZ()});
        return mine(GoalWalk.start(p, GoalWalk.Ask.to(goal), label));
    }

    /** The hands' own last walk. */
    private GoalWalk own;

    private Trip mine(GoalWalk g) {
        own = g;
        return new Trip(g);
    }

    /** A walk of our nav. */
    private record Trip(GoalWalk walk) implements Walk {
        @Override public Way way() {
            return switch (walk.state()) {
                case RUNNING -> Way.RUNNING;
                case ARRIVED -> Way.ARRIVED;
                case ENDED -> switch (walk.again()) {
                    case WAIT -> Way.STOPPED;
                    case START -> Way.AGAIN;
                    case OVER -> Way.OVER;
                    case NOT_STOPPED -> walk.end().kind() == GoalWalk.Kind.NO_WAY ? Way.NO_WAY : Way.FAILED;
                };
            };
        }
        @Override public String text() { return walk.end() == null ? walk.status() : walk.end().text(); }
        @Override public void cancel(String why) { walk.cancel(why); }
    }

    // ---- the break ----

    @Override public String startBreak(BlockPos q) {
        String no = DriveLive.INSTANCE.breakAt(q);
        return no == null ? null : no.contains("the guard refuses") ? no : "";
    }

    @Override public Broke broke() {
        var b = DriveLive.INSTANCE.broke();
        return b == null ? null : new Broke(b.ok(), b.why());
    }

    @Override public void stopBreak(String why) { DriveLive.INSTANCE.stopBreak(why); }

    @Override public void say(String line) { LOG.info("[entropybot] hands: {}", line); }
}
