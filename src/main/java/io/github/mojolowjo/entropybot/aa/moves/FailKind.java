package io.github.mojolowjo.entropybot.aa.moves;

import java.util.Locale;

/**
 * todo 7 (a) (m0j 2026-12-16: a failure carries where and why, so later code can blame the approach and not the target):
 * the reason class of a failed step, read from its fact's key and its end words. The route blacklist (todo 7 b) reads the
 * cells of a NO_ROUTE / BLOCKED failure; this class only names it. Words, not names: no item or block is matched here.
 * Pure (JUnit: FailedStepsTest). Loader notes: none.
 */
public enum FailKind {
    NO_ROUTE("no route"), BLOCKED("blocked"), MISSING_ITEM("missing item"), TOOL("tool"), TIMED_OUT("timed out"),
    WORLD_CHANGED("world changed"), OTHER("other");

    private final String words;

    FailKind(String words) { this.words = words; }

    public String words() { return words; }

    /** The class of a failure with the fact keyed {@code key} and the end words {@code reason} (either may be null). */
    public static FailKind of(String key, String reason) {
        String k = key == null ? "" : key;
        String t = reason == null ? "" : reason.toLowerCase(Locale.ROOT);
        if (k.startsWith("bag ") && k.contains(" tier")) return TOOL;     // StepNeeds.toolKey: "bag <kind> tier>=N"
        if (t.contains("no tool") || t.contains("tool gone") || t.contains("tool tier") || t.contains("broke its tool")) return TOOL;
        if (t.contains("timed out")) return TIMED_OUT;
        if (k.startsWith("bag ") || t.contains("missing ") || t.contains("not in the bag") || t.contains("not enough ")) return MISSING_ITEM;
        if (t.contains("no path") || t.contains("no route") || t.contains("couldn't get there") || t.contains("could not get there")
                || t.contains("unreachable") || t.contains("stopped short") || k.startsWith(FactChange.WALK_SHORT)) return NO_ROUTE;
        if (t.contains("refused") || t.contains("blocked") || t.contains("walled in") || t.contains("no progress") || t.contains("stuck")) return BLOCKED;
        if (t.contains("gone") || t.contains("changed") || t.contains("no longer") || t.contains("mined by") || t.contains("not there")) return WORLD_CHANGED;
        return OTHER;
    }
}
