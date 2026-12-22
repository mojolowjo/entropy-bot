package io.github.mojolowjo.entropybot.camp;

/**
 * The base's stations by block id, whatever mod replaced the block (from the house plan, which left with the big builds:
 * off Baritone, step 0b). Pure (JUnit: IndoorsTest). Loader notes: none (plain ids).
 */
public final class StationBlocks {
    private StationBlocks() {}

    public static final String[] STATIONS = {"chest", "crafting_table", "furnace"};

    /**
     * 0.30.2: block id {@code id} is station {@code word} (crafting_table, furnace, chest) whatever mod replaced it:
     * the part after the namespace and any path ("visualworkbench:minecraft/crafting_table") ends with the word.
     */
    public static boolean isStation(String id, String word) {
        if (id == null || word == null) return false;
        String s = id.substring(id.indexOf(':') + 1);
        s = s.substring(s.lastIndexOf('/') + 1);
        if (s.startsWith("ender_")) return false;                  // an ender chest is no storage of the base
        return s.equals(word) || s.endsWith("_" + word);
    }
}
