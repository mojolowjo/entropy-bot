package io.github.mojolowjo.entropybot.baritone;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** B7e (E1): the safety net's rules (the sim's "safety" run, ported): owned or not, the restore list, the "set" save hack. */
class SafetyNetTest {

    /** start-defaults (owner 2026-11-09): a stale settings.txt line is named and put back at the start; a default is quiet. */
    @Test
    void aStaleSettingsFileLineIsPutBackAtTheStart() {
        assertEquals(List.of("allowBreak", "allowPlace"), SafetyRules.START_DEFAULT);
        assertNull(SafetyRules.startDrift("allowBreak", true, true), "at its default: nothing to put back");
        assertEquals("allowPlace false (settings.txt) -> true (the default)", SafetyRules.startDrift("allowPlace", false, true));
    }

    @Test
    void theRestoreListLeavesBreakingAndPlacingToTheForkProcesses() {
        // 0.39.z8 (owner 2026-10-22, "remove the old job habit"): allowBreak / allowPlace / allowBreakAnyway are each
        // fork process's own for its run; "stop" never flips them
        // 0.39.z77 hotbar: allowInventory is the fork run lease's too (Baritone reaches into the bag for its tool)
        assertEquals(List.of("buildIgnoreExisting"), SafetyRules.RESTORE_FALSE);
        assertFalse(SafetyRules.RESTORE_FALSE.contains("allowInventory") || SafetyRules.RESTORE_RESET.contains("allowInventory")
                || SafetyRules.RESTORE_FALSE_IF_PRESENT.contains("allowInventory"), "no stop restore turns the lease's allowInventory off");
        assertEquals(List.of("lavaCellCost"), SafetyRules.RESTORE_RESET);
        assertEquals(List.of("backfill", "allowBreakNextToWater", "allowBreakNextToLava", "pathUnderWater"),SafetyRules.RESTORE_FALSE_IF_PRESENT);
    }

    @Test
    void timing() {
        assertTrue(SafetyRules.protectedDue(7, false), "not put yet: at once");
        assertFalse(SafetyRules.protectedDue(7, true));
        assertTrue(SafetyRules.protectedDue(400, true), "again every 200 ticks");
        assertTrue(SafetyRules.netDue(300));
        assertFalse(SafetyRules.netDue(200));
        assertEquals("protected blocks: hash, 1234", SafetyRules.kindLine("hash", 1234));
    }
}
