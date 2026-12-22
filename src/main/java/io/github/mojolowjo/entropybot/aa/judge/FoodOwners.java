package io.github.mojolowjo.entropybot.aa.judge;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

/**
 * Judgment step 8 (stress-test finding D1, m0j 2026-12-16 decision 5: "only take from areas marked as mine"): an animal
 * in a pen is someone's. Fence, wall or gate blocks ({@code judge.penScan} blocks out at the animal's feet and head) on
 * {@code judge.penSides} of its four sides or more = penned; a penned animal is taken only inside an area m0j marked as
 * his own (base or work). Named animals and babies were already left alone. The bot's own farm (marked when it planted
 * it) and the main storage are m0j's already.
 *
 * <p>Pure (JUnit: FoodOwnersTest). Loader notes: none (the adapter reads the fence tags around the animal and the
 * guard's area boxes at its cell).
 */
public final class FoodOwners {
    private FoodOwners() {}

    public static int penScan() { return Tuning.i("judge.penScan"); }
    public static int penSides() { return Tuning.i("judge.penSides"); }

    /** Fenced on this many of its four sides (north, south, east, west) within the scan: a pen. */
    public static boolean penned(int fencedSides) { return fencedSides >= penSides(); }

    /**
     * Null when the animal may be taken, else why not. {@code areasHere}: the area meanings at its cell ("base,work", ""
     * none).
     */
    public static String refuse(int fencedSides, String areasHere) {
        if (!penned(fencedSides)) return null;
        String a = areasHere == null ? "" : areasHere;
        for (String w : a.split(",")) if (w.equals("base") || w.equals("work")) return null;
        return "in a pen outside your areas";
    }
}
