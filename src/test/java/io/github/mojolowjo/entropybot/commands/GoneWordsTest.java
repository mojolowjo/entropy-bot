package io.github.mojolowjo.entropybot.commands;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Off Baritone, step 0b: every removed word answers in one line that it is out, and digs stop at dig.maxCells. */
class GoneWordsTest {
    @Test void rawBaritoneIsGone() {
        assertEquals(OldWords.NO_RAW, OldWords.removedAnswer("b", "set allowSprint true", "b set allowSprint true"));
        assertEquals(OldWords.NO_RAW, OldWords.removedAnswer("baritone", "goto 1 2 3", "baritone goto 1 2 3"));
    }

    @Test void digsOverTheLimitAreRefused() {
        assertNull(DigCommands.tooBig(1));
        assertNull(DigCommands.tooBig(64), "the wheat way's 8x8 patch still digs");
        assertEquals("error: digs over 64 blocks are out while the bot moves to its own system (this one is 65)", DigCommands.tooBig(65));
    }
}
