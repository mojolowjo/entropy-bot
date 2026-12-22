package io.github.mojolowjo.entropybot.hands;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** Off-baritone step 5: which cell a station or a block goes into. */
class PlaceCellsTest {
    /** All rock but the cells opened. */
    static final class Rock implements PlaceCells.World {
        final Set<BlockPos> open = new HashSet<>(), water = new HashSet<>(), sand = new HashSet<>(), hard = new HashSet<>(), mob = new HashSet<>();
        final Map<BlockPos, Double> ticks = new HashMap<>();
        int surface = PlaceCells.NO_SURFACE;

        Rock open(int x, int y, int z) { open.add(new BlockPos(x, y, z)); return this; }
        @Override public boolean empty(BlockPos p) { return open.contains(p) && !water.contains(p); }
        @Override public boolean solidTop(BlockPos p) { return !open.contains(p) && !water.contains(p); }
        @Override public boolean wet(BlockPos p) { return water.contains(p); }
        @Override public boolean falls(BlockPos p) { return sand.contains(p); }
        @Override public double breakTicks(BlockPos p) { return hard.contains(p) ? Double.POSITIVE_INFINITY : ticks.getOrDefault(p, 12.0); }
        @Override public boolean obstructed(BlockPos p) { return mob.contains(p); }
        @Override public int surfaceY(int x, int z) { return surface; }
    }

    static final Function<BlockPos, String> YES = p -> null;

    static PlaceCells.Ask ask(BlockPos feet, boolean oneSide) { return new PlaceCells.Ask(feet, feet, 3, false, oneSide); }

    static Rock shaft(BlockPos feet) {
        Rock r = new Rock();
        for (int y = 0; y < 8; y++) r.open.add(feet.above(y));
        return r;
    }

    static Rock field(BlockPos feet) {
        Rock r = new Rock();
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = 0; y < 4; y++) r.open.add(feet.offset(x, y, z));
        r.surface = feet.getY();
        return r;
    }

    @Test
    void onFlatGroundTheNearestCellIsFreeAndNothingIsCleared() {
        BlockPos f = new BlockPos(0, 64, 0);
        var p = PlaceCells.pick(new PlaceCells.Ask(f, f, 3, true, true), field(f), YES, YES);
        assertEquals(new PlaceCells.Cell(new BlockPos(-1, 64, 0), false, false), p.cells().get(0));
        assertEquals(28, p.cells().size(), "29 columns within 3 blocks less the bot's own");
    }

    /** The start photo's three shaft spots (four failures): "no station cell with room within 3 blocks". */
    @Test
    void inAOneWideShaftAStationGoesIntoTheWall() {
        for (BlockPos f : List.of(new BlockPos(27, 49, 34), new BlockPos(27, 58, 34), new BlockPos(-18, 22, -59))) {
            var p = PlaceCells.pick(ask(f, true), shaft(f), YES, YES);
            assertEquals(8, p.cells().size(), "four walls at foot height, four at head height");
            var c = p.cells().get(0);
            assertTrue(c.clear() && c.tight(), c.toString());
            assertEquals(1, c.at().distManhattan(f), "beside the feet");
        }
    }

    @Test
    void theQuickestWallIsCleared() {
        BlockPos f = new BlockPos(27, 49, 34);
        Rock r = shaft(f);
        r.ticks.put(f.south().above(), 3.0);
        assertEquals(f.south().above(), PlaceCells.pick(ask(f, true), r, YES, YES).cells().get(0).at());
    }

    @Test
    void aChestThatStaysIsNotPutIntoANiche() {
        BlockPos f = new BlockPos(27, 49, 34);
        var p = PlaceCells.pick(ask(f, false), shaft(f), YES, YES);
        assertTrue(p.cells().isEmpty());
        assertTrue(p.why().contains("4 in a niche"), p.why());
    }

    @Test
    void noWallBesideWaterOrUnderSandIsCleared() {
        BlockPos f = new BlockPos(0, 30, 0);
        Rock r = shaft(f);
        r.water.add(f.offset(2, 0, 0));                                          // beside the east wall's foot cell
        r.sand.add(f.offset(-1, 1, 0));                                          // over the west wall's foot cell
        r.hard.add(f.north());
        var cells = PlaceCells.pick(ask(f, true), r, YES, YES).cells().stream().map(PlaceCells.Cell::at).toList();
        assertFalse(cells.contains(f.east()), "water behind it");
        assertFalse(cells.contains(f.west()), "sand comes down");
        assertFalse(cells.contains(f.north()), "bedrock");
        assertEquals(f.south(), cells.get(0));
    }

    @Test
    void theOnlyFreeCellIsKeptClearSoAWallIsCleared() {
        BlockPos f = new BlockPos(0, 30, 0);
        Rock r = shaft(f).open(1, 30, 0).open(1, 31, 0).open(2, 30, 0).open(2, 31, 0);
        assertEquals(new PlaceCells.Cell(f.east(), false, false), PlaceCells.pick(ask(f, true), r, YES, YES).cells().get(0));
        Function<BlockPos, String> keep = p -> p.getZ() == 0 && p.getX() > 0 ? "kept clear" : null;
        var c = PlaceCells.pick(ask(f, true), r, keep, YES).cells().get(0);
        assertTrue(c.clear());
        assertNotEquals(f.east(), c.at());
    }

    @Test
    void allRefusedSaysWhyAndHowMany() {
        BlockPos f = new BlockPos(0, 64, 0);
        var p = PlaceCells.pick(ask(f, true), field(f), q -> "the guard (place): spawn", q -> "the guard (break): spawn");
        assertTrue(p.cells().isEmpty());
        assertTrue(p.why().startsWith("no cell with room within 3 blocks of 0 64 0"), p.why());
        assertTrue(p.why().contains("28 refused: the guard (place): spawn"), p.why());
    }

    @Test
    void aMobInTheCellAndTheOwnColumnAreNotUsed() {
        BlockPos f = new BlockPos(0, 64, 0);
        Rock r = field(f);
        r.mob.add(f.west());
        var cells = PlaceCells.pick(ask(f, true), r, YES, YES).cells().stream().map(PlaceCells.Cell::at).toList();
        assertFalse(cells.contains(f.west()));
        for (BlockPos p : cells) assertFalse(p.getX() == 0 && p.getZ() == 0);
    }

    @Test
    void withNoRoomOnTheSurfaceTheCellsRoundTheFeetAreUsed() {
        BlockPos f = new BlockPos(0, 64, 0);
        Rock r = shaft(f);                                                       // the surface is not known: a hole's bottom
        var p = PlaceCells.pick(new PlaceCells.Ask(f, f, 3, true, true), r, YES, YES);
        assertEquals(1, p.cells().get(0).at().distManhattan(f));
    }
}
