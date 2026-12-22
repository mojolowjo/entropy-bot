package io.github.mojolowjo.entropybot.baritone;

import io.github.mojolowjo.entropybot.guard.PolicyStats;

/**
 * Review sent back (5): where {@link CostAdvisorHook#breakMultiplier} was asked from, as data, so the counts can be
 * tested without the game. The break site (Baritone's break cost) asks and counts its own denies through the
 * judge; the place site ({@link CostAdvisorHook#placeNeedsRefusedBreak}) was asked once by placeCost already, so every deny
 * is counted once here at the place site and the judge is not asked again. Pure.
 */
record BreakSite(String site) {

    static final BreakSite COST = new BreakSite(PolicyStats.SITE_ASTAR_COST), PLACE = new BreakSite(PolicyStats.SITE_ASTAR_PLACE);

    boolean forPlace() { return PolicyStats.SITE_ASTAR_PLACE.equals(site); }

    /** A refusal before the judge (walking only, a no-break run, no dimension) is counted here only for a place. */
    void earlyDeny(PolicyStats stats, String reason) { if (forPlace()) stats.deny(site, reason); }

    /** The judge counts an ask of its own only for the break site (placeCost counted the place's). */
    boolean judgeAsks() { return !forPlace(); }

    /** MINE's own ask is counted only at the break site. */
    void mineAsk(PolicyStats stats) { if (!forPlace()) stats.ask(site); }
}
