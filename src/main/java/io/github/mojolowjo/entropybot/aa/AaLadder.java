package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import io.github.mojolowjo.entropybot.aa.core.Blackboard;

/**
 * What is left of the AA v0 ladder after round 4A N: the rungs, the gates and the ladder order are gone - the needs are {@link Need}s with option sets
 * ({@link AaDesires#needs}), the climb is a priced first step ({@link Ways#climb}). Kept: the shared names and pure
 * helpers below. Loader notes: none.
 */
public final class AaLadder {
    private AaLadder() {}

    /** The climb's label (Step.Climb). */
    public static final String CLIMB = new io.github.mojolowjo.entropybot.aa.moves.Step.Climb().text();

    /** Under this much ground a need whose work wants open ground prices a climb into its row (a tree's leaves never count). */
    public static int surfaceDepth() { return Tuning.i("aaLadder.surfaceDepth"); }

    private static final java.util.regex.Pattern ZERO_GAIN = java.util.regex.Pattern.compile("\\bgot 0 of [1-9]\\d*\\b");

    /** aa-prereq: a task's end that says it got none of what it wanted ("got 0 of 32"). */
    public static boolean zeroGain(String end) { return end != null && ZERO_GAIN.matcher(end).find(); }

    // 0.39.z78 J5 slice 1 (rule 23; audit D6, B3): the camp latch (0.36.a6: a table / furnace seen within aaLadder.campR of
    // the camp counted wherever the bot was) is deleted with its knob - "a station near" is the station lookup alone.

}
