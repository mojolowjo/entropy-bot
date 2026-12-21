package io.github.mojolowjo.entropybot.save;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Save points: where two states differ, by path ("brain.stack.orders[1]: "goal.coal" was "goal.iron""). A load writes the
 * memory out again and compares it with the save, so "it is back" is checked, not assumed.
 * Pure (JUnit: StateCodecTest). Loader notes: none.
 */
public final class StateDiff {
    private StateDiff() {}

    /** Every differing place; the top-level names in {@code skip} are not compared. */
    public static List<String> of(JsonObject was, JsonObject now, Set<String> skip) {
        List<String> out = new ArrayList<>();
        JsonObject a = was.deepCopy(), b = now.deepCopy();
        for (String s : skip) {
            a.remove(s);
            b.remove(s);
        }
        walk("", a, b, out);
        return out;
    }

    private static void walk(String at, JsonElement a, JsonElement b, List<String> out) {
        if (a == null || b == null) {
            out.add(at + (a == null ? ": new" : ": gone"));
        } else if (a instanceof JsonObject x && b instanceof JsonObject y) {
            Set<String> keys = new LinkedHashSet<>(x.keySet());
            keys.addAll(y.keySet());
            for (String k : keys) walk(at.isEmpty() ? k : at + "." + k, x.get(k), y.get(k), out);
        } else if (a instanceof JsonArray x && b instanceof JsonArray y) {
            if (x.size() != y.size()) out.add(at + ": " + y.size() + " entries, was " + x.size());
            else for (int i = 0; i < x.size(); i++) walk(at + "[" + i + "]", x.get(i), y.get(i), out);
        } else if (!a.equals(b)) out.add(at + ": " + cut(b) + " was " + cut(a));
    }

    private static String cut(JsonElement e) { String s = e.toString(); return s.length() > 80 ? s.substring(0, 80) + "..." : s; }
}
