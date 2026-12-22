package io.github.mojolowjo.entropybot.commands;

/**
 * Off-baritone step 2: what the end of a walk means for the place it went to, for a step that chose that place itself (a
 * cave's passage or lip, an explore's target). "There is no way" and "not allowed" drop the place at once; anything else is
 * no fact about it: it is asked once more, and dropped when the second try from the same feet ends without a way too, or
 * when a second walk breaks down. A walk stopped from outside is never brought here ({@link GoalWalk#again}).
 *
 * Pure (JUnit: WalkTriesTest). Loader notes: none.
 */
final class WalkTries {
    enum Act { AGAIN, DROP }

    private int[] searchedFrom;
    private boolean broke;

    /** The place itself is out, whatever else is tried: every way seen and none leads there, or the guard refuses it. */
    static boolean overForGood(GoalWalk.Kind k) {
        return k == GoalWalk.Kind.NO_WAY || k == GoalWalk.Kind.NOT_ALLOWED || k == GoalWalk.Kind.WORLD_GONE;
    }

    /** The walk ended with {@code k} at {@code feet}. */
    Act ended(GoalWalk.Kind k, int[] feet) {
        if (overForGood(k)) return Act.DROP;
        boolean again;
        if (k == GoalWalk.Kind.NOT_KNOWN) {
            again = !java.util.Arrays.equals(searchedFrom, feet);
            searchedFrom = feet == null ? null : feet.clone();
        } else {
            again = !broke;
            broke = true;
        }
        return again ? Act.AGAIN : Act.DROP;
    }
}
