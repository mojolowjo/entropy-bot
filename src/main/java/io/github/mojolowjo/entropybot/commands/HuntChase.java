package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.HashSet;
import java.util.Set;

/**
 * Off-baritone 2g: the hunt's walk to an animal that moves (step 7: the fight's too). The way is searched again only when the animal is another one or
 * stands more than steps.huntAgain blocks from where the last search went (it was asked twice a second); a walk that arrived
 * and still leaves it out of reach goes once more, right beside it; an animal no walk comes near is left out for this step
 * and the next one is taken.
 *
 * Pure (JUnit: HuntChaseTest). Loader notes: none.
 */
public final class HuntChase {
    public enum Act { ASK, GO_ON, SKIP }

    private int of = -1;
    private int[] to;
    private boolean closer;
    private String last;
    private final Set<Integer> out = new HashSet<>();

    /** The animal {@code id} stands at {@code at}, out of reach. {@code going}: the walk goes on; {@code end}: why it ended, null when it arrived. */
    public Act next(int id, int[] at, boolean going, String end) {
        boolean other = id != of;
        if (other || Math.sqrt(Jobs.distSq(to, at)) > Tuning.get("steps.huntAgain")) {
            of = id;
            to = at.clone();
            closer = false;
            return Act.ASK;
        }
        if (going) return Act.GO_ON;
        if (end == null && !closer) {
            closer = true;
            return Act.ASK;
        }
        out.add(id);
        last = end == null ? "stood beside it and it was out of reach" : end;
        of = -1;
        return Act.SKIP;
    }

    /** How near the walk just asked for goes. */
    public int near() { return closer ? 1 : (int) Tuning.get("steps.walkNear"); }   // structural: beside it

    /** No animal is walked to any more; true: one was. */
    public boolean stop() {
        boolean was = of != -1;
        of = -1;
        return was;
    }

    boolean of(int id) { return id == of; }

    boolean out(int id) { return out.contains(id); }

    /** " (2 left out, the last: no way (...))", or nothing. */
    public String words() { return out.isEmpty() ? "" : " (" + out.size() + " left out, the last: " + last + ")"; }
}
