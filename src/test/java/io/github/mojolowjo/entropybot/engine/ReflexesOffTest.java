package io.github.mojolowjo.entropybot.engine;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** job-noreflex (m0j 2026-11-28: "remove the reflexes, all at once"): the reflexes are off by default, one Tuning
 *  switch turns them back on, and step() leaves through offStep before any reflex can start. */
class ReflexesOffTest {
    @AfterEach void reset() { Tuning.reset(); }

    @Test void offByDefault() {
        assertEquals(0, Tuning.i("reflexes.on"));
        assertFalse(Reflexes.on());
    }

    @Test void oneSwitchTurnsThemBackOn() {
        Tuning.set("reflexes.on", 1);
        assertTrue(Reflexes.on());
    }

    @Test void stepLeavesBeforeAnyReflex() throws Exception {
        String src = Files.readString(Path.of("src/main/java/io/github/mojolowjo/entropybot/engine/Reflexes.java"));
        int step = src.indexOf("void step(");
        assertTrue(step >= 0, "step() not found");
        int gate = src.indexOf("if (!on())", step);
        assertTrue(src.indexOf("offStep(mc, p);", gate) > gate, "the gate does not call offStep");
        assertTrue(gate > step, "the reflexes.on gate is missing from step()");
        for (String reflex : new String[]{"followReflexWay(", "dimensionWatch(", "airWatch(", "fire.tick(", "startEating(", "hitResponse("}) {
            int at = src.indexOf(reflex, step);
            if (at >= 0) assertTrue(at > gate, reflex + " runs before the reflexes.on gate");
        }
        int off = src.indexOf("private void offStep(");
        int offEnd = src.indexOf("\n    }", off);
        String body = src.substring(off, offEnd);
        for (String reflex : new String[]{"airWatch(", "fire.tick(", "hitResponse(", "p.respawn(", "dimensionWatch(", "wantsMeal(", "nearestThreat(", "nearestCreeper("})
            assertFalse(body.contains(reflex), "offStep starts a reflex: " + reflex);
    }
}
