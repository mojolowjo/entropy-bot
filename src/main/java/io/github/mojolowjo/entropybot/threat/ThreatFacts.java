package io.github.mojolowjo.entropybot.threat;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Three numbers about danger the rest of the mod reads: when a spot is lit, how far to look for one, and when the bot
 * counts as armed. (Off Baritone 0b, m0j 2026-12-22: the fact sheet for the old danger ways went; nothing read it.)
 * Pure. Loader notes: none.
 */
public final class ThreatFacts {
    private ThreatFacts() {}

    /** Light this high is lit (spawning stops); the lit-spot search reaches this far (ThreatRuntime). */
    public static int lit() { return Tuning.i("threatFacts.lit"); }
    public static int litMaxDist() { return Tuning.i("threatFacts.litMaxDist"); }
    /** A weapon hit at least this (a wooden sword) counts as armed. */
    public static double armed() { return Tuning.get("danger.fightHit"); }
}
