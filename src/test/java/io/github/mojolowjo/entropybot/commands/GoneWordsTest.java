package io.github.mojolowjo.entropybot.commands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Off Baritone, step 0b: every removed word answers in one line that it is out, and digs stop at dig.maxCells. */
class GoneWordsTest {
    @Test void rawBaritoneIsGone() {
        assertEquals(OldWords.NO_RAW, OldWords.removedAnswer("b", "set allowSprint true", "b set allowSprint true"));
        assertEquals(OldWords.NO_RAW, OldWords.removedAnswer("baritone", "goto 1 2 3", "baritone goto 1 2 3"));
    }

    @Test void stripMiningIsOutForNow() {
        assertEquals(OldWords.NO_STRIP, OldWords.removedAnswer("stripmine", "3 16", "stripmine 3 16"));
        for (String a : new String[]{"strip", "strip iron_ore 64,coal_ore 16 east", " Strip any 40"}) assertTrue(OldWords.stripWord(a), a);
        for (String a : new String[]{"stripped_oak_log 4", "iron_ingot 16", null}) assertFalse(OldWords.stripWord(a), a);
    }

    /** The planner's strip pricing is still in the code (tidied after step 9); nothing in the mod can switch it on or feed it. */
    @Test void noCodeCanSwitchTheStripWayOn() throws Exception {
        String ways = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/io/github/mojolowjo/entropybot/aa/brain/StripWays.java"));
        assertTrue(ways.contains("private static volatile boolean on = false;"), "off from the start");      // the tests themselves turn it on (StripsOnInTests)
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            for (var f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String s = java.nio.file.Files.readString(f);
                assertFalse(s.contains("StripWays.set("), "switches the strip way on: " + f);
                assertFalse(s.contains(".withStrip("), "gives the planner strip facts: " + f);
            }
        }
    }

    /** A world saved with the strip way on loses the key, tells it once, and keeps the rest of its switch. */
    @Test void anOldSaveWithTheStripWayOnDropsIt() {
        var sw = com.google.gson.JsonParser.parseString("{\"on\":true,\"heldUntil\":5,\"waysStrip\":true}").getAsJsonObject();
        assertTrue(io.github.mojolowjo.entropybot.aa.AaSwitch.dropStrip(sw), "it was on: said");
        assertEquals("{\"on\":true,\"heldUntil\":5}", sw.toString());
        assertFalse(io.github.mojolowjo.entropybot.aa.AaSwitch.dropStrip(sw), "said once");
        var off = com.google.gson.JsonParser.parseString("{\"on\":true,\"waysStrip\":false}").getAsJsonObject();
        assertFalse(io.github.mojolowjo.entropybot.aa.AaSwitch.dropStrip(off), "it was off: nothing to say");
        assertEquals("{\"on\":true}", off.toString());
    }

    @Test void digsOverTheLimitAreRefused() {
        assertNull(DigCommands.tooBig(1));
        assertNull(DigCommands.tooBig(64), "the wheat way's 8x8 patch still digs");
        assertEquals("error: digs over 64 blocks are out while the bot moves to its own system (this one is 65)", DigCommands.tooBig(65));
    }
}
