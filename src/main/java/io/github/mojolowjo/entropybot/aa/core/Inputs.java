package io.github.mojolowjo.entropybot.aa.core;

/**
 * AA v0 (AA_PLAN 7): the fixed inputs of the decision step, filled once per AA tick from the brain's sense snapshot
 * (the adapter) or by hand (tests). Harmless defaults: a healthy bot with nothing. {@link #vector()} is the same
 * numbers in a fixed order, scaled 0..1, so a network can read them later without a new format.
 */
public final class Inputs {
    public float health = 20, maxHealth = 20;
    public int food = 20;
    /** aa-food: the food saturation (synced to the client). Not in the vector. */
    public float saturation = 5;
    public boolean hurtRecently;
    /** 0 calm, 1 a reflex holds, 2 a fight/flee/retreat runs (urgent). */
    public int danger;
    public String dangerWhy = "";
    /** Air left in ticks (300 full). */
    public int air = 300;
    public boolean inLavaOrFire;
    public int freeSlots = 36, foodItems, torches, wood, cobble, coal, ironIngots, wool;
    /**
     * B4: the bag by item path ("raw_iron" -> 3) and the bot's dimension id. Not in the vector. AA_ROUND2 6: the source of
     * truth for progress and failure sweeps (Brain.progressSig, OptionMemory.items); the named counts stay for the curves.
     */
    public java.util.Map<String, Integer> bag = java.util.Map.of();
    public String dimension = "minecraft:overworld";
    /** The best pickaxe: tier 0 none, 1 wood/gold, 2 stone, 3 iron, 4 diamond+; its durability left in %; count. */
    public int pickTier, pickPct, pickaxes, planks;
    /** Tool wear as a cost (ToolWear): the best pickaxe's break speed on stone (the game's getDestroySpeed), uses left of all pickaxes. Not in the vector. */
    public float pickSpeed = 4f;
    public int pickLeft = 131;
    /**
     * aa-times: the game's seconds per stone block with the best pickaxe and by hand (GameTimesLive: Efficiency, Haste,
     * water, off the ground all in), -1 = not read (ToolWear falls back to the plain formula). Not in the vector.
     */
    public double digStoneS = -1, handStoneS = -1;
    public boolean bedKnown, bedInBag, tableKnown, furnaceKnown, tableInBag, furnaceInBag, baseChests, baseKnown;
    /**
     * AREAS (0.39.2, AreaFacts): the meanings at the bot's cell, hardest first ("base,work"; "" none); the nearest base
     * area's centre column {x, z} (null none) and its flat distance (-1); the bot stands in the owner's near-me circle
     * (companion mode's soft preference); the owner's note on the place (null). Facts, never permissions.
     */
    public String areasHere = "";
    public int[] nearestBase;
    public double baseDist = -1;
    public boolean nearOwner;
    public String areaNote;
    /** The level's day time (ticks), -1 unknown. */
    public long dayTime = -1;
    public boolean night, thunder, underGround, ownerOnline;
    /**
     * 0.36.3: how far the bot stands below the surface - 0.39.z78 J6b EH review (rule 23): Jobs.belowSurface, the ONE reader
     * (the rock over the head, or the hole round the feet: a sky-open shaft counts; leaves not counted; 0 = on the surface).
     * The brain's exposure, the trip's under-ground key, the night work, the shelter and the ways read it. Not in the vector.
     */
    public int underDepth;
    /**
     * job-hold-sight (worlds run 4 w044: torch's hold ended at 07:41:09.917, oak_log woke 3 s later on a source the nearby
     * scan's renewal found without the bot moving): the moment (the board clock's ms) as of which the known sources were
     * read over what is loaded - the oldest answer in use of the nearby scan (NearbyLive, renewed after nearby.cacheMs) and
     * the last moment the chunk pass had no arrived chunk left to read (ChunkPass). A park made after it may still see a
     * new source while the bot stands (Goals.stillChanges). {@link Long#MAX_VALUE}: no live scan behind the sources (the
     * simulator, tests): what is known is all that was read. Not in the vector.
     */
    public long sightAtMs = Long.MAX_VALUE;

    /**
     * job-hold-sight send-back item 4 (pure, the live wiring's one rule): {@link #sightAtMs} from the nearby scan's moment
     * ({@code nearbyReadSince}) and the chunk pass's ({@code arrivalsReadAt}, {@link Long#MAX_VALUE} before its first tick):
     * the earlier of the two - the sources are read only as far as the older reading.
     */
    public static long sightAt(long nearbyReadSince, long arrivalsReadAt) { return Math.min(nearbyReadSince, arrivalsReadAt); }

    /**
     * job-hold-sight send-back item 4 (pure; NearbyLive.readSince's rule, JUnit: HoldSightTest): over the nearby scan's
     * answers, each {@code {at, askedAt}}, the oldest {@code at} among those asked within {@code freshMs}; {@code now}: none in
     * use. A renewal the budget deferred keeps its old {@code at} while it is asked again, so the moment stays back until
     * that set is read again.
     */
    public static long oldestInUse(long now, long freshMs, Iterable<long[]> answers) {
        long min = now;
        for (long[] a : answers) if (now - a[1] < freshMs) min = Math.min(min, a[0]);
        return min;
    }
    /** S0: the bot's block position (null unknown; OptionMemory's NO_PATH sweep). Not in the vector. */
    public int[] pos;
    /** AA_ROUND3 2: the camp and the base (the known places for the sequencer's sites), null unknown. */
    public int[] campPos, basePos;
    /** aa-costs (night): difficulty 0..3, block light at the feet. Not in the vector. */
    public int difficulty = 2, light;
    /** aa-night2 P0 2: a weapon with hit 4+ in the bag (a sword or an axe; Hostility.weaponHit); a zombie seen this run. Not in the vector. */
    public boolean armed, zombieSeen;

    /**
     * one-planner: a bag lookup by the game's tag (items by path or id; ItemWorth's tag data): how many the bag holds of
     * every item the game tags {@code tag}. The named counters above are filled by these, never by names.
     */
    public static int tagged(java.util.Map<String, Integer> bag, String tag) {
        if (bag == null) return 0;
        int n = 0;
        for (var e : bag.entrySet()) if (e.getValue() != null && e.getValue() > 0 && io.github.mojolowjo.entropybot.aa.brain.ItemWorth.hasTag(e.getKey(), tag)) n += e.getValue();
        return n;
    }

    /** one-planner: the bag holds the item (by path or id); false for a null id (no data loaded). */
    public static boolean has(java.util.Map<String, Integer> bag, String id) {
        if (bag == null || id == null) return false;
        // merge review 2026-11-25 send-back (finding 13): the bag's one key (Thing.path); another mod's item of the same path is another item
        return bag.getOrDefault(io.github.mojolowjo.entropybot.aa.brain.Thing.path(id), 0) > 0 || bag.getOrDefault(id, 0) > 0;
    }

    public boolean ownerOrderPending, menuOpen, parked, inWorld = true;
    /** Something not AA's runs (the owner's chain, a job, a gather...): its name, else null. */
    public String otherJob;
    /** The owner's base (or work) place a house fits (AaRuntime.houseFits; a home fact), else null; the food bar drains (not Peaceful). */
    public String basePlace;
    public boolean hungerDrains;

    public static final String[] NAMES = {
            "health", "food", "hurt", "danger", "air", "lavaFire", "freeSlots", "foodItems", "torches", "wood",
            "cobble", "coal", "iron", "wool", "pickTier", "pickPct", "bed", "table", "furnace", "baseChests", "base",
            "baseArea", "night", "thunder", "underGround", "nearOwner", "ownerOnline", "ownerOrder",
            "menu", "parked", "otherJob"};

    /** The inputs as a fixed vector, 0..1 (counts capped at 64, iron at 32). */
    public float[] vector() {
        return new float[]{
                health / Math.max(1, maxHealth), food / 20f, b(hurtRecently), danger / 2f, air / 300f,  // game fact: feature scaling to 0..1: food 20, air 300 ticks, 36 inventory slots, 32 ingots, tier 4, 100 percent, a stack of 64
                b(inLavaOrFire), freeSlots / 36f, cap(foodItems), cap(torches), cap(wood), cap(cobble), cap(coal),  // game fact: feature scaling to 0..1: food 20, air 300 ticks, 36 inventory slots, 32 ingots, tier 4, 100 percent, a stack of 64
                Math.min(32, ironIngots) / 32f, cap(wool), pickTier / 4f, pickPct / 100f, b(bedKnown || bedInBag),  // game fact: feature scaling to 0..1: food 20, air 300 ticks, 36 inventory slots, 32 ingots, tier 4, 100 percent, a stack of 64
                b(tableKnown), b(furnaceKnown), b(baseChests), b(baseKnown), b(nearestBase != null), b(night),
                b(thunder), b(underGround), b(nearOwner), b(ownerOnline), b(ownerOrderPending),
                b(menuOpen), b(parked), b(otherJob != null)};
    }

    private static float b(boolean v) { return v ? 1 : 0; }

    private static float cap(int n) { return Math.min(64, Math.max(0, n)) / 64f; }  // game fact: feature scaling to 0..1: food 20, air 300 ticks, 36 inventory slots, 32 ingots, tier 4, 100 percent, a stack of 64
}
