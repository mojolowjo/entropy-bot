package io.github.mojolowjo.entropybot.aa.brain;

/**
 * Director P1 "kit and stash" (aa-kit): what an item is worth by its role in the game's data (tools and armour, food,
 * light, workstations) and what the deposit keeps. m0j 2026-12-16: the recover-the-kit and stash desires went with the
 * old brain; the item worths stay for the deposit, the junk rules and the tech tree.
 *
 * <p>Pure (JUnit: KitTest). Loader notes: none.
 */
public final class Kit {
    private Kit() {}

    // ---- worth ----

    static String path(String id) { int i = id.indexOf(':'); return i < 0 ? id : id.substring(i + 1); }

    /** A tool's or armour piece's worth from the game's item data (0: not one, or no data: said once by ItemWorth). */
    public static double toolValue(String id) { return ItemWorth.gear(id); }

    /** One food item: the data's food worth (0 none). */
    public static double foodValue(String id) { return ItemWorth.food(id); }

    /** What the deposit verb keeps, by role and never by name: damageable gear (tools, armour, shield, bow), food, torch-like light, workstations. */
    public static boolean kept(String id) {
        return toolValue(id) > 0 || foodValue(id) > 0 || ItemWorth.damageable(id) || ItemWorth.lightSource(id) || ItemWorth.station(id);
    }

    /** One item's worth (any kind): the data; an item the game gives no data for is {@code kit.unknown}, said once. */
    public static double itemValue(String id) {
        double t = toolValue(id);
        if (t > 0) return t;
        double f = foodValue(id);
        if (f > 0) return f;
        if (ItemWorth.lightSource(id)) return Tuning.get("worth.lightK") * 14;
        var w = ItemWorth.of(id);
        if (w.known() && w.value() > 0) return w.value();
        ItemWorth.warnOnce("kit:" + id, path(id) + " has no worth in the game's data (" + w.why() + "); using the prior " + Tuning.get("kit.unknown"));
        return Tuning.get("kit.unknown");
    }

}
