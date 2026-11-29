package io.github.mojolowjo.entropybot.nav.steer;

/**
 * Scenario library step 1 (m0j 2026-11-29: "are we able to make it more precise?"): one try the steerer can hold, a
 * {@link Choice} for its first {@code switchAt} ticks and {@code then} after, so a try can let go of the keys partway
 * through a jump or brake before an edge (the plain choices held a whole try could not land the 1x1 pillar course).
 * A single choice is {@code switchAt = NEVER}.
 *
 * <p>Pure (JUnit: SteererTest). Loader notes: none.
 */
public record Option(Choice first, int switchAt, Choice then) {
    /** No switch: the first choice the whole try. */
    public static final int NEVER = Integer.MAX_VALUE;                         // structural: "no second part"

    public static Option of(Choice c) {
        return new Option(c, NEVER, c);
    }

    /** The choice for the {@code tick}th tick of holding it (0 = the tick it was picked). */
    public Choice at(int tick) {
        return tick < switchAt ? first : then;
    }

    /** What is left of this option after {@code ticks} ticks held: the same keys from here on. */
    public Option from(int ticks) {
        if (switchAt == NEVER) return this;
        if (ticks >= switchAt) return of(then);
        return new Option(first, switchAt - ticks, then);
    }

    public boolean single() {
        return switchAt == NEVER;
    }

    /** A name for the log and the drawing: "sprint jump", "sprint jump, let go at 4", "forward jump, back at 6". */
    public String name() {
        if (single()) return first.name();
        return first.name() + ", " + (then.equals(Choice.STILL) ? "let go" : then.name()) + " at " + switchAt;
    }
}
