package io.github.mojolowjo.entropybot.save;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Save points: when a save is made, which stay, and how troubles are named and counted. */
class SaveRulesTest {
    private final SaveRules r = new SaveRules();
    private final int[] here = {10, 60, 10};

    @AfterEach
    void clear() {
        Tuning.reset();
        SaveHook.ear(null);
    }

    private List<Integer> save(long now) {
        int n = r.next();
        List<Integer> out = new ArrayList<>();
        for (var m : r.made(new SaveRules.Made(n, now, SaveRules.folder(n, "120000", "t")), false)) out.add(m.number());
        return out;
    }

    @Test
    void theTimer_andAWalk_neverNearerThanTheGap() {
        assertEquals("timer", r.due(1_000_000), "the first at once");
        save(1_000_000);
        assertNull(r.due(1_029_999));
        assertEquals("timer", r.due(1_030_000));
        r.ask("walk goto 1 2 3");
        assertNull(r.due(1_009_999), "asked, but within 10 s of the last");
        assertEquals("walk goto 1 2 3", r.due(1_010_000));
        r.skipped(1_012_000);
        assertNull(r.due(1_022_000), "a skipped one is not tried again at once");
    }

    @Test
    void aSlowSave_putsTheTimerToAMinute() {
        save(0);
        assertFalse(r.took(500));
        assertTrue(r.took(501));
        assertFalse(r.took(900), "said once");
        assertNull(r.due(59_999));
        assertEquals("timer", r.due(60_000));
    }

    @Test
    void theOldestGoes_butNotAKeptOne() {
        Tuning.set("save.keep", 3);
        for (int i = 1; i <= 2; i++) assertEquals(List.of(), save(i * 30_000L));
        var t = r.trouble("parked", "no way", "goal.coal", here, 65_000);
        assertEquals(List.of(1, 2), t.saves, "the last, and the one before it");
        List<Integer> gone = new ArrayList<>();
        for (int i = 3; i <= 8; i++) gone.addAll(save(i * 30_000L));
        assertEquals(List.of(3, 4, 5), gone);
        assertTrue(r.pinned(1) && r.pinned(2));
        assertEquals(List.of(1, 2, 6, 7, 8), r.made().stream().map(SaveRules.Made::number).toList());
    }

    /** Step began at 100 s, its own save came 0.2 s later, one more at 130 s, trouble at 140 s: the saves of 100.2 s and 70 s. */
    @Test
    void aStepsTrouble_looksBackToBeforeTheStep() {
        save(70_000);
        r.stepBegan(100_000);
        save(100_200);
        save(130_000);
        assertEquals(List.of(1, 2), r.trouble("walk", "move failed", "goal.coal", here, 140_000).saves);
        assertEquals(List.of(2, 3), r.trouble("stuck", "no progress", "goal.coal", here, 140_000).saves, "no step's trouble: up to now");
    }

    @Test
    void theSameTroubleNearby_countsUp_farAwayItIsNew() {
        save(0);
        var a = r.trouble("walk", "move failed at 12 60 -3", "goal.coal", here, 10_000);
        assertSame(a, r.trouble("walk", "move failed at 14 61 -9", "goal.coal", new int[] {26, 60, 10}, 20_000));
        assertEquals(2, a.times);
        assertNotSame(a, r.trouble("walk", "move failed at 14 61 -9", "goal.coal", new int[] {27, 60, 10}, 20_000), "17 blocks off");
        assertNotSame(a, r.trouble("walk", "move failed at 1 1 1", "goal.iron_ingot", here, 20_000), "another order");
        assertEquals("walk: move failed at # (goal.coal)", a.name);
    }

    @Test
    void pastTheMost_aTroubleIsListedAndKeepsNothing() {
        Tuning.set("save.pinMax", 1);
        save(0);
        assertEquals(List.of(1), r.trouble("parked", "a", "x", here, 1).saves);
        assertEquals(List.of(), r.trouble("parked", "b", "x", here, 1).saves);
        assertEquals(2, r.troubles().size());
    }

    @Test
    void threePlansWithinAMinute_areAFlip() {
        assertFalse(r.planChanged(0));
        assertFalse(r.planChanged(50_000));
        assertFalse(r.planChanged(61_000), "the first is over a minute old");
        assertTrue(r.planChanged(70_000));
        assertFalse(r.planChanged(71_000), "counted from none again");
    }

    @Test
    void savesOnDisk_giveTheNextNumber_andStay() {
        r.found(new SaveRules.Made(41, SaveRules.EARLIER, "041-120000-timer"), true);
        assertEquals(42, r.next());
        assertTrue(r.pinned(41));
        assertEquals(List.of(), r.trouble("parked", "a", "x", here, 1).saves, "an earlier game's save shows nothing of this trouble");
        save(5);
        assertEquals(List.of(42), r.trouble("parked", "b", "x", here, 9).saves);
    }

    @Test
    void aFolderName_isPlain() {
        assertEquals("012-153012-walk-goto-26-63-35", SaveRules.folder(12, "153012", "walk goto 26 63 35"));
        assertEquals("001-000000", SaveRules.folder(1, "000000", "../.."), "nothing of a path gets through");
    }

    @Test
    void theHook_isSilentWithNoEar_andAnEarsErrorStaysItsOwn() {
        SaveHook.trouble("walk", "x", null);
        List<String> heard = new ArrayList<>();
        SaveHook.ear(new SaveHook.Ear() {
            @Override public void trouble(String kind, String why, String order) { heard.add(kind + why); }
            @Override public void stepStarts(String step, boolean walk) { throw new IllegalStateException("test"); }
            @Override public void planChanged(String order) {}
        });
        SaveHook.trouble("walk", null, null);
        assertDoesNotThrow(() -> SaveHook.stepStarts("goto", true));
        assertEquals(List.of("walk"), heard);
    }
}
