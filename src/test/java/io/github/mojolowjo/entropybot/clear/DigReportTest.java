package io.github.mojolowjo.entropybot.clear;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The end texts of a dig. */
class DigReportTest {
    static final ClearBox BOX = ClearBox.of(0, 50, 0, 3, 52, 3);
    static final String LABEL = "digging 0 50 0 to 3 52 3";

    static FakeWorld empty() {
        FakeWorld w = new FakeWorld();
        w.fill(0, 3, 50, 52, 0, 3, "air");
        return w;
    }

    static DigMask.Leftover left(FakeWorld w) {
        return new DigMask(BOX, false, true, null).leftover(w);
    }

    @Test
    void doneWhenNothingBreakableIsLeft() {
        String t = DigReport.text(LABEL, 48, left(empty()), null, 0);
        assertEquals("done: " + LABEL + " - broke 48 blocks", t);
    }

    @Test
    void doneNamesWhatItLeftOnPurpose() {
        FakeWorld w = empty();
        w.set(0, 50, 0, "chest");
        w.set(1, 50, 0, "oak_planks");
        w.set(2, 50, 2, "iron_ore");
        String t = DigReport.text(LABEL, 1, left(w), null, 0);
        assertTrue(t.startsWith("done: " + LABEL + " - broke 1 block (left 2 protected, e.g. 0 50 0, 1 ore left in place for you)"), t);
    }

    @Test
    void gaveUpListsTheUnreachable() {
        FakeWorld w = empty();
        w.set(2, 51, 1, "stone");
        w.set(3, 51, 1, "dirt");
        String t = DigReport.text(LABEL, 30, left(w), "no way to the rest", 0);
        assertTrue(t.startsWith("stopped: " + LABEL + " - gave up (no way to the rest) - broke 30 blocks; 2 left (2 unreachable, e.g. 2 51 1)"), t);
        assertTrue(t.contains(" - next: dig the rest again from closer"), t);
        assertTrue(t.contains("2 51 1"));
    }

    @Test
    void aStallIsNamed() {
        FakeWorld w = empty();
        w.set(2, 51, 1, "stone");
        String t = DigReport.text(LABEL, 0, left(w), "no progress for 25 s", 0);
        assertTrue(t.contains("gave up (no progress for 25 s)"), t);
        assertTrue(t.contains("broke 0 blocks; 1 left (1 unreachable"), t);
    }

    @Test
    void waterLeftIsBlockedByWater() {
        FakeWorld w = empty();
        w.set(1, 50, 1, "stone");
        w.set(1, 51, 1, "water");
        String t = DigReport.text(LABEL, 12, left(w), null, 0);
        assertTrue(t.startsWith(ClearEngine.BLOCKED_BY + "water at 1 51 1 - broke 12 blocks; 1 left (1 next to water/lava, e.g. 1 50 1)"), t);
        assertTrue(ClearEngine.blockedByLiquid(t));
        assertTrue(t.endsWith("next: say the same dig with water to seal it off first"), t);
    }

    @Test
    void lavaSaysLava() {
        FakeWorld w = empty();
        w.set(1, 50, 1, "stone");
        w.set(2, 50, 1, "lava");
        assertTrue(DigReport.text(LABEL, 0, left(w), "no way to the rest", 0).startsWith("blocked by lava at 2 50 1"));
    }

    @Test
    void maskErrorsAreNamed() {
        String t = DigReport.text(LABEL, 5, left(empty()), null, 3);
        assertTrue(t.startsWith("done: "), t);
        assertTrue(t.contains("the mask failed 3 times"), t);
    }

    @Test
    void aPauseOrStallWithNothingLeftIsDone() {
        // 0.30.2 (trial 8 door cut: broke 2, 0 left, ended "gave up" and stopped the house chain)
        assertEquals("done: " + LABEL + " - broke 2 blocks", DigReport.text(LABEL, 2, left(empty()), "no way to the rest", 0));
        assertEquals("done: " + LABEL + " - broke 48 blocks", DigReport.text(LABEL, 48, left(empty()), "no progress for 25 s", 0));
    }

    /** 0.30.2 (trial 8: a dirt block left in the house): an idle builder that left a plain diggable block is stopped. */
    @Test
    void idleWithADiggableBlockLeftIsStopped() {
        FakeWorld w = empty();
        w.set(2, 51, 2, "dirt");
        String t = DigReport.text(LABEL, 40, left(w), null, 0);
        assertTrue(t.startsWith("stopped: " + LABEL + " - broke 40 blocks; 1 left (1 unreachable, e.g. 2 51 2)"), t);
    }

    @Test
    void noToolUsesPlainDigsText() {
        assertEquals("stopped: " + LABEL + " - needs a pickaxe for stone (broke 54 blocks) - next: craft wooden_pickaxe 1",
                DigReport.noTool(LABEL, 54, "stone"));
        assertEquals("stopped: " + LABEL + " - needs a better pickaxe for obsidian (broke 1 block) - next: craft stone_pickaxe 1 (iron_pickaxe for diamond, gold, redstone)",
                DigReport.noTool(LABEL, 1, "obsidian"));
        assertTrue(DigWhy.pickaxeText("deepslate").startsWith("needs a pickaxe for deepslate"));
    }

}
