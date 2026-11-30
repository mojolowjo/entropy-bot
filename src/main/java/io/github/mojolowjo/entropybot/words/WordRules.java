package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Words layer v5, the rules part (m0j 2026-11-30: {@code /ebot p <words>}). A line of plain words becomes the same JSON
 * answer the tiny words model gives ({@code {"form":"get","item":"minecraft:coal","n":8}}, {@code {"orders":[...]}},
 * {@code {"form":"put"}}, ...), or {@code null}: the line is too loose for rules (a family name, a typo, a place it does not
 * know, a condition, a reply in words) and goes to the model. It answers only when every word is accounted for and the item
 * name is exact and unique, so it never guesses.
 *
 * <p>A line-for-line port of {@code research/words-model/v5/rules.py}; every word comes from the one shared list
 * {@code assets/entropybot/words/synonyms.json} (the same file the model's training data was written from). JUnit:
 * WordRulesTest replays 3,258 lines that rules.py answered (or passed on) and must give the same answer.
 *
 * <p>Pure. Loader notes: none (the item pool is handed in as id and display-name pairs; the adapter reads
 * BuiltInRegistries.ITEM).
 */
public final class WordRules {
    /** Where the shared list lives on the classpath. */
    public static final String SYNONYMS = "/assets/entropybot/words/synonyms.json";
    /** The model's default for a plural item with no amount ("get me torches"), as it was trained. */
    static final int PLURAL_DEFAULT = 8; // structural: the words model's trained default for "some"/a plural
    /** How many joins deep one line may split (4 orders at most, as the model's answer shape allows). */
    static final int SPLIT_DEPTH = 3; // structural: the answer shape's 4-order cap

    private static final Pattern WS = Pattern.compile("\\s+");
    private static final Pattern END_PUNCT = Pattern.compile("[!?.]+$");
    private static final Pattern LEAD_N = Pattern.compile("^(\\d{1,4})x? (.+)$");
    private static final Pattern LEAD_XN = Pattern.compile("^x(\\d{1,4}) (.+)$");
    private static final Pattern TAIL_N = Pattern.compile("^(.+?),? (?:x(\\d{1,4})|(\\d{1,4})x|(\\d{1,4}) of them|(\\d{1,4}))$");
    private static final Pattern PUT_AT = Pattern.compile("^(.+?) (?:in|into|to|at) (.+)$");
    private static final Pattern AWAY = Pattern.compile(" away$");
    private static final Pattern FROM_ANY = Pattern.compile(" (out of|from) ");
    private static final Pattern FROM = Pattern.compile("^(.+?) (?:out of|from) (.+)$");
    private static final Pattern TAKE = Pattern.compile("^(take|pull) (.+)$");
    private static final Pattern ID_SPLIT = Pattern.compile("[_:]");

    // the little grammar words each step drops (articles and owners, not items), as in rules.py
    private static final List<String> ITEM_DROP = List.of("the", "my", "your", "our", "of", "any", "more", "those", "these");
    private static final List<String> SMELT_DROP = List.of("the", "my", "some", "of");
    private static final List<String> OWNER_DROP = List.of("your", "my", "the");
    private static final List<String> PUT_DROP = List.of("all", "your", "my", "the");

    final List<String> verbs;
    final Map<String, String> verbOf = new HashMap<>();
    final List<String> filler, parts, amounts, depTails, bring, splitJoins;
    final Map<String, Integer> amount = new HashMap<>();
    final Set<String> generic, anyWords, everything, guardIgnore;
    final Map<String, String> nick = new LinkedHashMap<>(), smelt = new LinkedHashMap<>(), notSyn = new LinkedHashMap<>();
    final List<String> cond = new ArrayList<>(), fix = new ArrayList<>();
    final Map<String, String> whole = new HashMap<>();
    final Map<String, Integer> ordinal = new HashMap<>();
    final Set<String> shortStop;
    final Map<String, String> shortNick = new HashMap<>();

    /** The list from the mod's own jar. */
    public static WordRules load() {
        try (InputStream in = WordRules.class.getResourceAsStream(SYNONYMS)) {
            if (in == null) throw new IllegalStateException("words layer: " + SYNONYMS + " is missing from the jar");
            return new WordRules(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject());
        } catch (IOException e) {
            throw new IllegalStateException("words layer: could not read " + SYNONYMS, e);
        }
    }

    public WordRules(JsonObject syn) {
        JsonObject vs = syn.getAsJsonObject("verbs");
        List<String> all = new ArrayList<>();
        for (Map.Entry<String, JsonElement> e : vs.entrySet())
            for (String p : strings(e.getValue())) { all.add(p); verbOf.putIfAbsent(p, e.getKey()); }
        verbs = byLen(all);
        filler = byLen(strings(syn.get("filler")));
        parts = byLen(strings(syn.get("parts_words")));
        for (String k : List.of("amounts", "vague_amounts"))
            for (Map.Entry<String, JsonElement> e : syn.getAsJsonObject(k).entrySet())
                if (!e.getKey().startsWith("_")) amount.put(e.getKey(), e.getValue().getAsInt());
        amounts = byLen(amount.keySet());
        depTails = byLen(strings(syn.get("deposit_tails")));
        bring = byLen(strings(syn.get("bring_tails")));
        generic = new HashSet<>(strings(syn.get("generic_places")));
        for (Map.Entry<String, JsonElement> e : syn.getAsJsonObject("nicknames").entrySet()) nick.put(e.getKey(), e.getValue().getAsString());
        for (Map.Entry<String, JsonElement> e : syn.getAsJsonObject("smelt_results").entrySet()) smelt.put(e.getKey(), e.getValue().getAsString());
        for (Map.Entry<String, JsonElement> e : syn.getAsJsonObject("not_synonyms").entrySet())
            if (!e.getKey().startsWith("_")) notSyn.put(e.getKey(), e.getValue().getAsString());
        cond.addAll(strings(syn.get("condition_words")));
        fix.addAll(strings(syn.get("fix_words")));
        for (String v : List.of("stop", "status")) for (String p : strings(vs.get(v))) whole.put(p, v);
        for (String p : strings(syn.get("chat"))) whole.putIfAbsent(p, "none");
        JsonArray ords = syn.getAsJsonArray("ordinals");
        for (int j = 0; j < ords.size(); j++) for (String w : strings(ords.get(j))) ordinal.put(w, j);
        anyWords = new HashSet<>(strings(syn.get("any_words")));
        everything = new HashSet<>(strings(syn.get("everything_words")));
        splitJoins = strings(syn.get("split_joins"));
        guardIgnore = new HashSet<>(strings(syn.get("guard_ignore")));
        shortStop = new HashSet<>(strings(syn.get("shortlist_stop")));
        for (Map.Entry<String, JsonElement> e : syn.getAsJsonObject("shortlist_nick").entrySet()) shortNick.put(e.getKey(), e.getValue().getAsString());
    }

    /** The item pool's words, built once per pool: a name or id path (singular or plural) to the item ids it names. */
    public final class Pool {
        final Map<String, Set<String>> names = new HashMap<>();

        /** {@code items}: id ("ns:path") to display name. */
        public Pool(Map<String, String> items) {
            for (Map.Entry<String, String> it : items.entrySet()) {
                String id = it.getKey();
                if (id.startsWith("structure:") || id.contains("spawn_egg") || id.indexOf(':') < 0) continue;
                Set<String> ns = new LinkedHashSet<>();
                ns.add(it.getValue().toLowerCase(Locale.ROOT));
                ns.add(id.substring(id.indexOf(':') + 1).replace('_', ' '));
                for (String n : List.copyOf(ns)) {
                    String[] w = n.split(" ", -1);
                    String head = String.join(" ", java.util.Arrays.copyOf(w, w.length - 1));
                    for (String pl : plural(w[w.length - 1])) ns.add(w.length == 1 ? pl : head + " " + pl);
                }
                for (String n : ns) names.computeIfAbsent(n, k -> new LinkedHashSet<>()).add(id);
            }
            for (Map.Entry<String, String> e : notSyn.entrySet())
                names.put(e.getKey(), e.getValue().equals("ask") ? new HashSet<>() : new HashSet<>(Set.of(e.getValue())));
        }
    }

    /** The model's item shortlist over the same pool, with the list's own skip words. */
    public WordShortlist shortlist(Map<String, String> items) { return new WordShortlist(items, shortStop, shortNick); }

    /** A reply's context: the last order, the question the bot asked (null for a fix of the last order) and its options. */
    public record Ctx(String prev, String asked, List<String> opts) {}

    /** The answer for one line, or null: the model's. */
    public JsonObject parse(String msg, Pool pool, Ctx ctx) {
        String t = norm(msg);
        if (whole.containsKey(t)) return form(whole.get(t));
        String t2 = strip(t, filler);
        if (whole.containsKey(t2)) return form(whole.get(t2));
        if (ctx != null) return reply(t2, ctx);
        for (String c : cond) if (t2.startsWith(c + " ")) return null;
        for (String f : fix) if (t2.startsWith(rstrip(f, ",:") + " ")) return null;
        t = t2;
        boolean d = false;
        for (String tail : depTails) if (t.endsWith(" " + tail)) { d = true; t = strip2(t.substring(0, t.length() - tail.length() - 1), " ,"); break; }
        for (String tail : bring) if (t.endsWith(" " + tail)) { t = strip2(t.substring(0, t.length() - tail.length() - 1), " ,"); break; }
        String[] vr = verb(t);
        String verb = vr[0], rest = vr[1];
        if ("stop".equals(verb) || "status".equals(verb)) return rest.isEmpty() ? form(verb) : null;
        if ("locate".equals(verb)) {
            String id = item(rest, pool);
            if (id == null) return null;
            JsonObject a = form("find");
            a.addProperty("item", id);
            return a;
        }
        if ("deposit".equals(verb)) return put(rest, d, pool);
        if ("retrieve".equals(verb) || FROM_ANY.matcher(rest).find()) {
            Matcher m = FROM.matcher(rest);
            if (!m.matches() || !generic.contains(m.group(2))) return null;
            rest = m.group(1);
            verb = "fetch";
            if (rest.startsWith("take ") || rest.startsWith("pull ")) rest = rest.substring("take ".length());
        }
        if (verb == null && TAKE.matcher(t).matches()) return null;
        List<JsonObject> orders = split(rest, verb == null ? "fetch" : verb, pool, d, 0);
        if (orders == null) return null;
        if (orders.size() == 1) return orders.get(0);
        JsonObject a = new JsonObject();
        JsonArray arr = new JsonArray();
        for (JsonObject o : orders) arr.add(o);
        a.add("orders", arr);
        return a;
    }

    /** Does the line fix the last order ("actually ...", "no, ...", "make it ...")? Then the model gets the last order too. */
    public boolean isFix(String msg) {
        String t = strip(norm(msg), filler);
        for (String f : fix) if (t.startsWith(rstrip(f, ",:") + " ")) return true;
        return false;
    }

    /** After the model, on a reply: an item outside the offered options must carry the word they share, else ask again. */
    public JsonObject guard(JsonObject answer, Ctx ctx) {
        if (ctx == null || ctx.asked() == null || ctx.asked().isEmpty() || ctx.opts() == null || ctx.opts().size() < 2 || answer == null
                || !answer.has("item") || ctx.opts().contains(answer.get("item").getAsString())) return answer;
        Set<String> common = null;
        for (String o : ctx.opts()) {
            Set<String> w = new HashSet<>(List.of(ID_SPLIT.split(o, -1)));
            if (common == null) common = w; else common.retainAll(w);
        }
        common.removeAll(guardIgnore);
        Set<String> mine = new HashSet<>(List.of(ID_SPLIT.split(answer.get("item").getAsString(), -1)));
        mine.retainAll(common);
        if (!common.isEmpty() && mine.isEmpty()) {
            JsonObject a = new JsonObject();
            a.addProperty("ask", ctx.asked());
            JsonArray o = new JsonArray();
            for (String s : ctx.opts()) o.add(s);
            a.add("opts", o);
            return a;
        }
        return answer;
    }

    private JsonObject reply(String t2, Ctx ctx) {
        List<String> o = ctx.opts() == null ? List.of() : ctx.opts();
        if (ctx.asked() == null || ctx.asked().isEmpty() || o.size() < 2) return null;
        Integer j = ordinal.get(t2);
        boolean any = anyWords.contains(t2);
        if (j == null && !any) return null;
        if (j != null && j >= o.size()) return null;
        String[] vr = verb(strip(norm(ctx.prev() == null ? "" : ctx.prev()), filler));
        String pr = vr[1], form = "get";
        for (String p : parts) if (pr.startsWith(p + " ")) { form = "parts"; pr = pr.substring(p.length() + 1); break; }
        Integer n = (Integer) amount(pr)[0];
        JsonObject a = form(form);
        a.addProperty("item", o.get(j == null ? 0 : j));
        a.addProperty("n", n == null || n == 0 ? 1 : n);
        if (any) a.addProperty("any", true);
        return a;
    }

    private JsonObject put(String rest, boolean d, Pool pool) {
        if (d) return null;
        rest = AWAY.matcher(rest).replaceFirst("");
        Matcher m = PUT_AT.matcher(rest);
        if (m.matches()) {
            if (!generic.contains(m.group(2))) return null;
            rest = m.group(1);
        }
        if (everything.contains(strip(rest, OWNER_DROP)) || everything.contains(rest)) return form("put");
        Object[] nr = amount(strip(rest, PUT_DROP));
        String id = item((String) nr[1], pool);
        if (id == null) return null;
        JsonObject a = form("put");
        a.addProperty("item", id);
        if (nr[0] != null) a.addProperty("n", (Integer) nr[0]);
        return a;
    }

    private List<JsonObject> split(String text, String verb, Pool pool, boolean d, int depth) {
        JsonObject a = one(text, verb, pool, d);
        if (a != null) return new ArrayList<>(List.of(a));
        if (depth > SPLIT_DEPTH) return null;
        for (String j : splitJoins) {
            String[] ps = text.split(Pattern.quote(j), -1);
            for (int k = 1; k < ps.length; k++) {
                String left = String.join(j, java.util.Arrays.copyOfRange(ps, 0, k));
                String right = String.join(j, java.util.Arrays.copyOfRange(ps, k, ps.length));
                JsonObject la = one(left, verb, pool, d);
                if (la == null) continue;
                String[] rv = verb(right);
                List<JsonObject> rest = split(rv[1], rv[0] == null ? verb : rv[0], pool, d, depth + 1);
                if (rest != null) { rest.add(0, la); return rest; }
            }
        }
        return null;
    }

    private JsonObject one(String text, String verb, Pool pool, boolean d) {
        String form = "get";
        for (String p : parts) if (text.startsWith(p + " ")) { form = "parts"; text = text.substring(p.length() + 1); break; }
        Object[] nr = amount(text);
        Integer n = (Integer) nr[0];
        String rest = (String) nr[1], id;
        if ("smelt".equals(verb) && form.equals("get")) {
            String r = strip(rest, SMELT_DROP);
            id = smelt.get(r);
            if (id == null) for (Map.Entry<String, String> e : smelt.entrySet()) if (plural(e.getKey()).contains(r)) { id = e.getValue(); break; }
        } else id = item(rest, pool);
        if (id == null) return null;
        JsonObject a = form(form);
        a.addProperty("item", id);
        a.addProperty("n", n != null ? n : form.equals("get") && rest.endsWith("s") ? PLURAL_DEFAULT : 1);
        if (d) a.addProperty("d", true);
        return a;
    }

    private String item(String text, Pool pool) {
        String t = strip(text, ITEM_DROP);
        for (Map.Entry<String, String> e : nick.entrySet())
            t = Pattern.compile("\\b" + Pattern.quote(e.getKey()) + "\\b").matcher(t).replaceAll(Matcher.quoteReplacement(e.getValue()));
        Set<String> ids = pool.names.get(t);
        return ids != null && ids.size() == 1 ? ids.iterator().next() : null;
    }

    /** Leading amount words or number, or a trailing ", 20" / "x20" / "20 of them": {n or null, the rest}. */
    Object[] amount(String text) {
        Matcher m = LEAD_N.matcher(text);
        if (!m.matches()) m = LEAD_XN.matcher(text);
        if (m.matches()) return new Object[]{Integer.parseInt(m.group(1)), m.group(2)};
        Integer n = null;
        String t = text;
        for (String a : amounts) if (t.startsWith(a + " ")) { n = amount.get(a); t = t.substring(a.length() + 1); break; }
        m = TAIL_N.matcher(t);
        if (n == null && m.matches()) {
            for (int g = 2; g <= m.groupCount(); g++) if (m.group(g) != null && !m.group(g).isEmpty()) return new Object[]{Integer.parseInt(m.group(g)), m.group(1)};
        }
        return new Object[]{n, t};
    }

    private String[] verb(String t) {
        for (String v : verbs) if (t.equals(v) || t.startsWith(v + " ")) return new String[]{verbOf.get(v), t.substring(v.length()).strip()};
        return new String[]{null, t};
    }

    private static JsonObject form(String f) {
        JsonObject a = new JsonObject();
        a.addProperty("form", f);
        return a;
    }

    static String norm(String s) {
        s = s.toLowerCase(Locale.ROOT).replace('’', '\'');
        s = END_PUNCT.matcher(s.strip()).replaceAll("");
        return strip2(WS.matcher(s).replaceAll(" "), " ,");
    }

    static String strip(String s, List<String> words) {
        s = " " + s + " ";
        for (String w : words) s = s.replace(" " + w + " ", " ");
        return WS.matcher(s).replaceAll(" ").strip();
    }

    /** Python's str.strip(chars). */
    static String strip2(String s, String chars) {
        int a = 0, b = s.length();
        while (a < b && chars.indexOf(s.charAt(a)) >= 0) a++;
        while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(a, b);
    }

    private static String rstrip(String s, String chars) {
        int b = s.length();
        while (b > 0 && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(0, b);
    }

    static List<String> plural(String w) {
        if (w.endsWith("s")) return List.of(w);
        return w.endsWith("sh") || w.endsWith("ch") || w.endsWith("x") ? List.of(w + "s", w + "es") : List.of(w + "s");
    }

    /** Longest first, so "grab me" is tried before "grab"; ties alphabetical (rules.py's order there does not matter). */
    private static List<String> byLen(Collection<String> xs) {
        List<String> out = new ArrayList<>(new LinkedHashSet<>(xs));
        out.sort(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()));
        return out;
    }

    private static List<String> strings(JsonElement e) {
        List<String> out = new ArrayList<>();
        for (JsonElement x : e.getAsJsonArray()) out.add(x.getAsString());
        return out;
    }
}
