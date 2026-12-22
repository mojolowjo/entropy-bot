package io.github.mojolowjo.entropybot.aa.moves;

/**
 * What a failed use of a station tells the next plan. The bot's own station that no place to stand sees is dug to (rule 16; run
 * EU 10:45:13: the helmet's smelt at the bot's own furnace 8 61 3 stopped the order with "no stand within reach" again and
 * again). When the search saw every way and none leads to it, that is a fact about the station: it is held by its cell, with the
 * hands' own words. A search that ran out of time or of loaded chunks is never one (rule 15). Pure (JUnit: J6cEuTest). Loader
 * notes: none.
 */
public final class UseEnds {
    private UseEnds() {}

    /** The fact a failed use leaves: {@code own} station at {@code cell} and {@code noWay} (every way was seen); else null. */
    public static FactChange.Fact fact(int[] cell, boolean own, boolean noWay, String why) {
        if (!own || !noWay || cell == null || cell.length < 3) return null;      // structural: x y z
        return new FactChange.Fact("source " + io.github.mojolowjo.entropybot.aa.NeedChain.stationKey(cell[0], cell[1], cell[2]),
                "my station at " + cell[0] + " " + cell[1] + " " + cell[2] + ": " + why);
    }
}
