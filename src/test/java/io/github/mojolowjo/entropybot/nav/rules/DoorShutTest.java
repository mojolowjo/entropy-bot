package io.github.mojolowjo.entropybot.nav.rules;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** m0j 2026-11-30 edge lanes: which doors and gates bar a traverse, so the move opens them. */
class DoorShutTest {
    @BeforeAll
    static void boot() { io.github.mojolowjo.entropybot.sim.SimSearch.boot(); }

    @Test
    void closedDoorAcrossTheWayIsShutAndAnOpenOneIsNot() {
        BlockState door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST);
        assertTrue(BlockRules.shut(door, 1, 0, true), "walking east into a closed east-facing door");
        assertFalse(BlockRules.shut(door, 0, 1, true), "walking along it (south) is not barred");
        assertFalse(BlockRules.shut(door.setValue(DoorBlock.OPEN, true), 1, 0, true), "open: swung aside");
        assertFalse(BlockRules.shut(Blocks.IRON_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST), 1, 0, true),
                "an iron door is never opened by hand");
    }

    @Test
    void closedGateIsShut() {
        BlockState gate = Blocks.OAK_FENCE_GATE.defaultBlockState();
        assertTrue(BlockRules.shut(gate, 1, 0, true));
        assertFalse(BlockRules.shut(gate.setValue(FenceGateBlock.OPEN, true), 1, 0, true));
        assertFalse(BlockRules.shut(Blocks.STONE.defaultBlockState(), 1, 0, true));
    }
}
