package io.github.mojolowjo.entropybot.engine;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** m0j 2026-11-28 (to-do/no-reflexes.md): the reflexes are gone; nothing in the body watch starts on its own. */
class ReflexesGoneTest {
    private static final Path DIR = Path.of("src/main/java/io/github/mojolowjo/entropybot/engine");

    @Test void theReflexClassesAreGone() {
        for (String f : new String[]{"FireReflex", "CreeperSprint", "ShoreWatch", "ReflexProbe", "SurvivalRules"})
            assertFalse(Files.exists(DIR.resolve(f + ".java")), f + " is back");
        assertFalse(Files.exists(Path.of("src/main/java/io/github/mojolowjo/entropybot/aa/moves/ReflexLadder.java")), "ReflexLadder is back");
    }

    @Test void noReflexStartsOnItsOwn() throws Exception {
        String src = Files.readString(DIR.resolve("Reflexes.java"));
        for (String reflex : new String[]{"p.respawn(", "sendCommand(\"home\")", "isUnderWater(", "nearestThreat(", "nearestCreeper(",
                "wantsMeal(", "hitResponse(", "swimUp(", "FluidTags"})
            assertFalse(src.contains(reflex), "a reflex is back in Reflexes: " + reflex);
        int eat = src.indexOf("startEating(mc, p);");
        assertTrue(eat > 0, "the asked-for meal is gone");
        assertTrue(src.lastIndexOf("eatRequested &&", eat) > src.lastIndexOf(";", eat - 1) - 200, "a meal starts only when asked");
        assertEquals(1, src.split("startEating\\(mc, p\\);", -1).length - 1, "one place starts a meal");
        assertEquals(1, src.split("fight\\(mc, p, ", -1).length - 1, "one place starts a fight (the forced target)");
        assertTrue(src.contains("Threat ft = forcedThreat(p, mc);\n        if (ft != null) {"), "a fight is only the forced target");
    }
}
