package io.github.mojolowjo.entropybot.clear;

import io.github.mojolowjo.entropybot.clear.DigMask.Leftover;
import io.github.mojolowjo.entropybot.clear.DigMask.Verdict;

import java.util.ArrayList;
import java.util.List;

/**
 * The end text of a dig: what it broke and, from the box as it is now ({@link DigMask#leftover}), what is left and why. "done:
 * ..." only when nothing that may be broken is left; water in the way is "blocked by water at x y z ..."; anything else is
 * "stopped: ... M left (...) - next: ...". Pure (JUnit: DigReportTest).
 */
public final class DigReport {
    private DigReport() {}

    /**
     * The end text. label: the job's label ("digging 0 83 -3 to 5 83 2"); broke: blocks of the box it broke; left: the
     * box now; why: what stopped it, or null when it went to its end; maskErrors: exceptions inside the mask.
     */
    public static String text(String label, int broke, Leftover left, String why, long maskErrors) {
        int unreach = left.unreachable(), water = left.count(Verdict.WATER), errs = left.count(Verdict.ERROR);
        String brokeText = "broke " + broke + (broke == 1 ? " block" : " blocks");
        List<String> parts = parts(left);
        if (water > 0 && left.liquid != null) {
            String kind = left.liquidKind == null ? "water" : left.liquidKind;
            return ClearEngine.BLOCKED_BY + kind + " at " + left.liquid.key() + " - " + brokeText + "; " + total(left) + " left ("
                    + String.join(", ", parts) + ")" + (why == null ? "" : "; " + why) + maskNote(maskErrors)
                    + " - next: say the same dig with water to seal it off first";
        }
        // 0.30.2 (trial 8 door cut): nothing breakable left is a finished job, whatever the builder's state (a pause or
        // a stall after the last block went is not a give-up)
        if (unreach == 0 && errs == 0) {
            return "done: " + label + " - " + brokeText + (parts.isEmpty() ? "" : " (left " + String.join(", ", parts) + ")") + maskNote(maskErrors);
        }
        StringBuilder sb = new StringBuilder("stopped: ").append(label);
        if (why != null) sb.append(" - gave up (").append(why).append(")");
        sb.append(" - ").append(brokeText).append("; ").append(total(left)).append(" left");
        if (!parts.isEmpty()) sb.append(" (").append(String.join(", ", parts)).append(")");
        sb.append(maskNote(maskErrors));
        sb.append(" - next: ").append(next(left));
        return sb.toString();
    }

    /** The end when the bag holds no tool that gets a drop from a block still to dig. */
    public static String noTool(String label, int broke, String block) {
        String t = DigWhy.pickaxeText(block);
        int i = t.indexOf(" - next: ");
        return "stopped: " + label + " - " + t.substring(0, i) + " (broke " + broke + (broke == 1 ? " block" : " blocks") + ")" + t.substring(i);
    }

    /** Every non-empty cell left in the box. */
    static int total(Leftover left) {
        int n = 0;
        for (int c : left.counts.values()) n += c;
        return n;
    }

    /** "3 unreachable, e.g. 1 2 3", "2 protected (chest...)", ... in a fixed order. */
    static List<String> parts(Leftover left) {
        List<String> out = new ArrayList<>();
        add(out, left, Verdict.DIG, "unreachable", true);
        add(out, left, Verdict.PROTECTED, "protected", true);
        add(out, left, Verdict.FENCED, "in a safe area or protect box", false);
        add(out, left, Verdict.WATER, "next to water/lava", true);
        add(out, left, Verdict.HAZARD, "hazards", false);
        add(out, left, Verdict.UNBREAKABLE, "unbreakable", false);
        add(out, left, Verdict.ORE, left.count(Verdict.ORE) == 1 ? "ore left in place for you" : "ores left in place for you", false);
        add(out, left, Verdict.ERROR, "mask errors", true);
        return out;
    }

    private static void add(List<String> out, Leftover left, Verdict v, String what, boolean example) {
        int n = left.count(v);
        if (n <= 0) return;
        String s = n + " " + what;
        List<Pos> ex = left.examples.get(v);
        if (example && ex != null && !ex.isEmpty()) s += ", e.g. " + ex.get(0).key();
        out.add(s);
    }

    static String maskNote(long maskErrors) {
        return maskErrors > 0 ? "; the mask failed " + maskErrors + (maskErrors == 1 ? " time" : " times") + " (those blocks were left alone, see the log)" : "";
    }

    static String next(Leftover left) {
        if (left.unreachable() > 0) return "dig the rest again from closer, or goto near " + left.examples.get(Verdict.DIG).get(0).key();
        if (left.count(Verdict.ERROR) > 0) return "check the log for [entropybot] dig";
        return "nothing more I may dig there";
    }
}
