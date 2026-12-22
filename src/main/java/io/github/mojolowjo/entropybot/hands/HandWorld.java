package io.github.mojolowjo.entropybot.hands;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * What the hands ({@link OwnHand}) need of the game: the blocks, the bag, what the eyes see, a walk, a click. The game's one is
 * {@code commands.HandsLive}; a test gives a fake. Pure. Loader notes: BlockPos, Direction and Vec3 only.
 */
public interface HandWorld {
    /** What a walk is for: the bot ends where it can click the block (CLICK: its top), place into the cell, break the block, or just near it. */
    enum For { USE, CLICK, PLACE, BREAK, NEAR }

    /** NO_WAY: the search saw every way there is. STOPPED: something took the bot; AGAIN: it is free again. OVER: called off for good. */
    enum Way { RUNNING, ARRIVED, NO_WAY, FAILED, STOPPED, AGAIN, OVER }

    /** A walk under way. */
    interface Walk {
        Way way();
        /** Where it is, or why it ended. */
        String text();
        void cancel(String why);
    }

    /**
     * Where to look and click.
     *
     * @param on    the block to click
     * @param face  only on this side (null: any)
     * @param at    the point the head turns to
     * @param sneak sneak while clicking: the block takes a block instead of opening
     * @param item  the item in the hand does the work, not the block
     */
    record Aim(BlockPos on, Direction face, Vec3 at, boolean sneak, boolean item) {}

    /** What came of the last {@link #touch}: the click went out, and the game took it; {@code under}: what the crosshair is on. */
    record Touched(boolean clicked, boolean taken, String under) {}

    /** The end of a break. */
    record Broke(boolean ok, String why) {}

    /** Game ticks. */
    long tick();
    /** A player in a world. */
    boolean present();
    /** What else has the bot now (a danger move, a walk of the job), or null. */
    String held();
    /** Ticks an answer of the server takes on top of a wait. */
    int ticks(int n);

    BlockPos feet();
    /** On the ground, in water or on a ladder. */
    boolean steady();
    boolean loaded(BlockPos p);
    /** The block's plain name. */
    String name(BlockPos p);
    /** The block and all its properties: equal means unchanged. */
    Object state(BlockPos p);
    boolean air(BlockPos p);
    /** A block may go into it as it is: air, grass, thin snow, water. */
    boolean soft(BlockPos p);
    /** The block there is the one {@code item} places. */
    boolean holds(BlockPos p, String item);
    /** Something beside the cell a block can be placed against. */
    boolean supported(BlockPos p);
    /** Who stands where {@code item}'s block would go: "I", a creature's name, or null. */
    String inWay(BlockPos p, String item);
    PlaceCells.World cells(String item);

    int count(String item);
    /** Why {@code item} is no block to place, or null. */
    String notABlock(String item);
    /** Puts it in the hand; null: it is there, else why not. */
    String take(String item);
    String inHand();

    /** The number of the open menu, and whether a screen is open: a change of either means something opened. */
    int menu();
    boolean screen();
    /** Shuts a menu that was left open: no click goes out under one. */
    void shutMenu();

    /** Why the guard keeps a block from going into, or out of, the cell, or the bot from standing there; null: allowed. */
    String placeNo(BlockPos p);
    String breakNo(BlockPos p);
    String standNo(BlockPos feet);

    /** A point of the block the eyes see in reach ({@code top}: of its top side, for an item used on it), or null. */
    Aim see(BlockPos on, boolean top);
    /** A side to place against, seen in reach: a top first, then the sides, then an underside; or null. */
    Aim seePlace(BlockPos cell);
    /** Turns the head there on the next tick, and clicks when the crosshair is on it. Asked again each tick; null takes the last ask back. */
    void touch(Aim aim, boolean click);
    /** Null before the first; a click is told once, then {@code clicked} is false. */
    Touched touched();

    /**
     * A walk to do {@code what} at {@code p}; {@code refused}: feet cells already tried in vain. Null: no place to stand sees it.
     * {@code dig}: then dig a way to beside it, never through it.
     */
    Walk walk(For what, BlockPos p, Set<BlockPos> refused, boolean dig);

    /** Starts to break the block, which must be in sight; null: it runs, "" : not this tick, else why not. */
    String startBreak(BlockPos p);
    /** The end of the break, or null while it runs. */
    Broke broke();
    void stopBreak(String why);

    void say(String line);
}
