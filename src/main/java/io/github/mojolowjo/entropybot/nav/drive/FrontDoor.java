package io.github.mojolowjo.entropybot.nav.drive;

import java.util.Map;
import java.util.TreeMap;

/**
 * Front door F3 (to-do/nav-front-door.md): the counts behind {@code aa nav status}'s walks line: travel walks taken by
 * our nav, walks Baritone took (nav.front 0, a reflex or a goal that is not a fixed cell), and the walks our nav
 * refused or failed, by our nav's stage ("no route 2, gave up 1"): each is a failed step, never a walk Baritone takes over
 * (off Baritone 0b), and a line in nav-failures.jsonl.
 *
 * <p>Pure (JUnit: FrontDoorTest). Loader notes: none (plain Java).
 */
public final class FrontDoor {
    private int ours, baritone, failed;
    private final Map<String, Integer> why = new TreeMap<>();

    /** A walk our nav took. */
    public synchronized void ours() { ours++; }

    /** A walk Baritone took. */
    public synchronized void baritone() { baritone++; }

    /** A walk our nav refused or failed; {@code stage}: our nav's stage words ("no route"). */
    public synchronized void refused(String stage) {
        failed++;
        why.merge(stage == null || stage.isBlank() ? "unknown" : stage, 1, Integer::sum);
    }

    /** "walks: our nav 5, Baritone 1, failed 2 (no route 2)". */
    public synchronized String status() {
        StringBuilder b = new StringBuilder("walks: our nav ").append(ours).append(", Baritone ").append(baritone)
                .append(", failed ").append(failed);
        if (!why.isEmpty()) {
            StringBuilder w = new StringBuilder();
            why.forEach((k, v) -> w.append(w.length() == 0 ? "" : ", ").append(k).append(' ').append(v));
            b.append(" (").append(w).append(')');
        }
        return b.toString();
    }
}
