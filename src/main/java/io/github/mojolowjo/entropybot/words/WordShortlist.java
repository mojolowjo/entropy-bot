package io.github.mojolowjo.entropybot.words;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words layer v5: the item ids the tiny model may choose from for one line (its prompt's "items:" line, and the JSON
 * schema's only allowed item values, so it can never name an item the pack does not have). A port of the shortlist the
 * model was trained on ({@code research/words-model/pool_fast.py}: every word of the line against every item's id and
 * name, exact 1, a shared start 0.8, a near spelling by difflib's ratio), so the model sees lists like the ones it learned
 * from. Not ItemMatch's shortlist on purpose: a different ranking would be a list the model never saw.
 *
 * <p>The words it skips and its four nicknames are the model's training contract, kept in synonyms.json
 * ({@code shortlist_stop}, {@code shortlist_nick}). Pure (JUnit: WordShortlistTest, against pool_fast.py's top 30 on the
 * Let's Create item dump). Loader notes: none.
 */
public final class WordShortlist {
    /** How many ids the model is shown, as trained. */
    public static final int K = 30; // structural: the training data's list length
    private static final double EXACT = 1.0, START = 0.8, NEAR_MIN = 0.84, NEAR_WEIGHT = 0.8, PER_WORD = 0.01; // structural: pool_fast.py's scores, the model's training contract
    private static final int START_MIN = 4, NEAR_LEN = 3; // structural: pool_fast.py's word lengths
    private static final Pattern WORD = Pattern.compile("[a-z]+");

    private final Set<String> stop;
    private final Map<String, String> nick;
    private final List<String[]> pool = new ArrayList<>();
    private final List<Set<String>> itemWords = new ArrayList<>();

    /** {@code items}: id to display name, in a fixed order (ties keep it). */
    public WordShortlist(Map<String, String> items, Set<String> stop, Map<String, String> nick) {
        this.stop = stop;
        this.nick = nick;
        for (Map.Entry<String, String> e : items.entrySet()) {
            if (e.getKey().indexOf(':') < 0) continue;
            pool.add(new String[]{e.getKey(), e.getValue()});
            itemWords.add(new LinkedHashSet<>(words((e.getKey().substring(e.getKey().indexOf(':') + 1) + " " + e.getValue()).toLowerCase(Locale.ROOT))));
        }
    }

    /** The best {@link #K} ids for the line (only ids with a score above 0), best first, then {@code must} ids not in it. */
    public List<String> of(String line, List<String> must) {
        List<String> pt = toks(line);
        List<Integer> idx = new ArrayList<>();
        double[] sc = new double[pool.size()];
        for (int i = 0; i < pool.size(); i++) { sc[i] = score(pt, itemWords.get(i)); idx.add(i); }
        idx.sort(Comparator.comparingDouble(i -> -sc[i]));
        List<String> out = new ArrayList<>();
        for (int i : idx) { if (sc[i] <= 0 || out.size() >= K) break; out.add(pool.get(i)[0]); }
        if (must != null) for (String m : must) if (!out.contains(m)) {
            if (out.size() >= K) out = new ArrayList<>(out.subList(0, K - 1));
            out.add(m);
        }
        return out;
    }

    List<String> toks(String s) {
        List<String> out = new ArrayList<>();
        for (String w : words(s.toLowerCase(Locale.ROOT))) {
            if (stop.contains(w)) continue;
            w = nick.getOrDefault(w, w);
            if (w.length() > 3 && w.endsWith("es") && w.length() > 2 && !w.endsWith("ses")) out.add(w.substring(0, w.length() - 2));
            if (w.length() > 3 && w.endsWith("s")) w = w.substring(0, w.length() - 1);
            out.add(w);
        }
        return out;
    }

    static double score(List<String> ptoks, Set<String> itoks) {
        double sc = 0;
        for (String p : ptoks) {
            double best = 0;
            for (String t : itoks) {
                if (p.equals(t)) { best = EXACT; break; }
                if (p.length() >= START_MIN && (t.startsWith(p) || p.startsWith(t) && t.length() >= START_MIN)) best = Math.max(best, START);
                else if (t.charAt(0) == p.charAt(0) && Math.abs(t.length() - p.length()) <= NEAR_LEN) {
                    double r = ratio(p, t);
                    if (r >= NEAR_MIN) best = Math.max(best, r * NEAR_WEIGHT);
                }
            }
            sc += best;
        }
        return sc - PER_WORD * itoks.size();
    }

    private static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(s);
        while (m.find()) out.add(m.group());
        return out;
    }

    /** Python's difflib.SequenceMatcher(None, a, b).ratio() for short words (no junk, no auto-junk under 200 letters). */
    static double ratio(String a, String b) {
        int total = a.length() + b.length();
        return total == 0 ? 1.0 : 2.0 * matches(a, 0, a.length(), b, 0, b.length()) / total;
    }

    private static int matches(String a, int alo, int ahi, String b, int blo, int bhi) {
        if (alo >= ahi || blo >= bhi) return 0;
        int besti = alo, bestj = blo, bestsize = 0;
        Map<Integer, Integer> j2len = new HashMap<>();
        for (int i = alo; i < ahi; i++) {
            Map<Integer, Integer> next = new HashMap<>();
            for (int j = blo; j < bhi; j++) {
                if (a.charAt(i) != b.charAt(j)) continue;
                int k = j2len.getOrDefault(j - 1, 0) + 1;
                next.put(j, k);
                if (k > bestsize) { besti = i - k + 1; bestj = j - k + 1; bestsize = k; }
            }
            j2len = next;
        }
        if (bestsize == 0) return 0;
        return bestsize + matches(a, alo, besti, b, blo, bestj) + matches(a, besti + bestsize, ahi, b, bestj + bestsize, bhi);
    }
}
