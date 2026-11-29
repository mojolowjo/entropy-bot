package io.github.mojolowjo.entropybot.nav.drive;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Camera flick (m0j 2026-11-29): over the point it faces, the head keeps its facing instead of spinning. */
class YawNearCentreTest {
    private static MoveDriver.Body at(double x, double z, float yaw) {
        return new MoveDriver.Body(x, 64, z, 0, 0, 0, false, false, yaw, 0);
    }

    @Test
    void overTheCentreTheHeadKeepsItsFacing() {
        // just past the landing cell's centre (205.5, 430.5) while facing east (-90): the raw direction would be west (90)
        assertEquals(-90f, MoveDriver.yawTo(at(205.55, 430.49, -90f), 205.5, 430.5), 1e-4);
        assertEquals(-90f, MoveDriver.yawTo(at(205.45, 430.6, -90f), 205.5, 430.5), 1e-4);
    }

    @Test
    void fartherAwayItFacesThePoint() {
        assertEquals(-90f, MoveDriver.yawTo(at(204.5, 430.5, 0f), 205.5, 430.5), 1e-3);   // one block west: face east
        assertEquals(0f, MoveDriver.yawTo(at(205.5, 429.5, 90f), 205.5, 430.5), 1e-3);    // one block north: face south
    }
}
