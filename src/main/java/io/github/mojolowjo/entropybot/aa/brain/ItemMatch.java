package io.github.mojolowjo.entropybot.aa.brain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Brain plan section 3 steps 1, 2 and 4 (m0j 2026-11-29, no model yet): which real item the owner's words name. The words
 * are matched against every item's id, display name and item tags. An exact hit (the id, the id's path, or the display
 * name, singular or plural, one item only) resolves at once; anything else is a ranked shortlist (the best
 * {@code words.shortlist}, kept for the words helper) and a short question naming the best {@code words.askMax}: never a
 * silent guess. Only items of the index can come out. Two items with one name (two mods) are one when the pack's
 * recipes take them alike ({@link #alikeInRecipes}, m0j 2026-11-29); else the owner says which.
 *
 * <p>Ranking is an order of plain facts, no weights: words found in the item's name or id, then words found anywhere
 * (a word start, one typo in a long word, the item's tags), then fewest name words the owner did not say, then the
 * material its tags name (c:ingots/iron for "iron"), vanilla before modded, shorter name, id.
 *
 * <p>Pure (JUnit: ItemMatchTest, ItemPhrasesTest on the Let's Create modpack's item dump). Loader notes: none; the adapter
 * (AaRuntime.catalog) reads ids and names from BuiltInRegistries.ITEM and the tags from Item.builtInRegistryHolder().tags().
 */
public final class ItemMatch {
    private ItemMatch() {}

    /** One item: its id ("ns:path"), display name (any case) and item tag ids ("ns:path"). */
    public record Item(String id, String name, Collection<String> tags) {}

    public enum Kind { EXACT, ASK, NONE }

    /**
     * {@code EXACT}: {@code id} is the item. {@code ASK}: {@code question} names the best few, {@code shortlist} holds the ranked
     * ids. {@code NONE}: nothing matches, {@code question} says so. {@code note}: why an exact answer stands for several items.
     */
    public record Result(Kind kind, String id, List<String> shortlist, String question, String note) {
        public Result(Kind kind, String id, List<String> shortlist, String question) { this(kind, id, shortlist, question, null); }
    }

    /** Filler words of a request, not part of an item's name (the owner's English, no item). */
    static final Set<String> FILLER = Set.of("a", "an", "the", "some", "any", "of", "me", "my", "please", "few", "couple", "bunch", "stack", "stacks", "piece", "pieces");

    /** The index: each item's words, read once. */
    public static final class Index {
        final List<Entry> entries = new ArrayList<>();
        /** Are these same-named items one item to the recipes? (null: no recipes known, so they are told apart). */
        final Predicate<List<String>> oneItem;

        public Index(Collection<Item> items) { this(items, null); }

        public Index(Collection<Item> items, Predicate<List<String>> oneItem) {
            this.oneItem = oneItem;
            for (Item it : items) {
                if (it == null || it.id() == null || !it.id().contains(":")) continue;
                String path = it.id().substring(it.id().indexOf(':') + 1);
                List<String> nameW = new ArrayList<>(words(it.name() == null ? path : it.name()));
                nameW.removeAll(FILLER);          // "Bar of Chocolate" is said "bar chocolate" too
                List<String> idW = words(path);
                Set<String> tagW = new LinkedHashSet<>(), leafW = new LinkedHashSet<>();
                if (it.tags() != null) for (String t : it.tags()) {
                    String tp = t.substring(t.indexOf(':') + 1);
                    tagW.addAll(words(tp));
                    if (tp.contains("/")) leafW.addAll(words(tp.substring(tp.lastIndexOf('/') + 1)));   // c:ingots/iron: made of iron
                }
                entries.add(new Entry(it.id(), it.name() == null ? path : it.name(), path, nameW, idW, tagW, leafW));
            }
        }

        public int size() { return entries.size(); }

        public boolean has(String id) {
            for (Entry e : entries) if (e.id.equals(id)) return true;
            return false;
        }
    }

    record Entry(String id, String name, String path, List<String> nameW, List<String> idW, Set<String> tagW, Set<String> leafW) {
        String nameKey() { return String.join(" ", nameW); }
        String idKey() { return String.join(" ", idW); }
        boolean vanilla() { return id.startsWith("minecraft:"); }
    }

    /** The owner's words matched against the index: exact, ask or none. */
    public static Result match(String words, Index ix) {
        return match(words, ix, Tuning.i("words.shortlist"), Tuning.i("words.askMax"));
    }

    public static Result match(String words, Index ix, int shortlistMax, int askMax) {
        String raw = words == null ? "" : words.trim().toLowerCase(Locale.ROOT);
        List<String> q = new ArrayList<>();
        for (String w : words(raw)) if (!FILLER.contains(w)) q.add(w);
        if (q.isEmpty()) return new Result(Kind.NONE, null, List.of(), "which item? say its name, e.g. aa want torch 16");
        String key = String.join(" ", q);

        // exact: a full id, else one item whose id path or display name is these words
        if (raw.contains(":")) for (Entry e : ix.entries) if (e.id.equals(raw.replaceAll("\\s+", "_"))) return exact(e);
        List<Entry> exact = new ArrayList<>();
        for (Entry e : ix.entries) if (e.nameKey().equals(key) || e.idKey().equals(key)) exact.add(e);
        if (exact.size() == 1) return exact(exact.get(0));
        if (exact.size() > 1) {         // two items with this name (two mods): which one is the owner's to say
            exact.sort(ORDER_TIE);
            List<String> ids = new ArrayList<>();
            for (Entry e : exact) ids.add(e.id);
            // m0j 2026-11-29: unless the pack's recipes take them all alike ("all copper ingots work no matter what mod")
            if (ix.oneItem != null && ix.oneItem.test(ids))
                return new Result(Kind.EXACT, ids.get(0), ids, null, "\"" + key + "\" is " + String.join(", ", ids)
                        + "; every recipe takes them alike, so I take " + Thing.shortId(ids.get(0)));
            return new Result(Kind.ASK, null, ids, "\"" + key + "\" is " + exact.size() + " items: " + names(exact, askMax, true) + ". Which one? " + HOW);
        }

        List<Scored> s = new ArrayList<>();
        for (Entry e : ix.entries) {
            Scored sc = score(q, e);
            if (sc.any > 0) s.add(sc);
        }
        if (s.isEmpty()) return new Result(Kind.NONE, null, List.of(), "I know no item called \"" + key + "\" (no id, name or tag matches)");
        s.sort(ORDER);
        List<String> ids = new ArrayList<>();
        List<Entry> top = new ArrayList<>();
        for (int i = 0; i < s.size() && i < shortlistMax; i++) {
            ids.add(s.get(i).e.id);
            top.add(s.get(i).e);
        }
        String more = s.size() > askMax ? " (" + (s.size() - Math.min(askMax, s.size())) + " more)" : "";
        return new Result(Kind.ASK, null, ids, "\"" + key + "\": did you mean " + names(top, askMax, false) + more + "? " + HOW);
    }

    /** How the owner answers a question. */
    public static final String HOW = "(aa pick <n>, or aa want <name>)";

    private static Result exact(Entry e) { return new Result(Kind.EXACT, e.id, List.of(e.id), null); }

    /**
     * {@code full}: words in the name or id; {@code any}: words found anywhere; {@code extra}: name words not said;
     * {@code made}: words that name what a tag says the item is made of (c:ingots/iron), so the material itself comes first.
     */
    record Scored(Entry e, int full, int any, int extra, int made) {}

    static Scored score(List<String> q, Entry e) {
        int full = 0, any = 0;
        for (String w : q) {
            if (e.nameW.contains(w) || e.idW.contains(w)) {
                full++;
                any++;
            } else if (loose(w, e.nameW) || loose(w, e.idW) || e.tagW.contains(w)) any++;
        }
        int extra = 0, made = 0;
        for (String n : e.nameW) if (!q.contains(n)) extra++;
        for (String w : q) if (e.leafW.contains(w)) made++;
        return new Scored(e, full, any, extra, made);
    }

    /**
     * The same-name check (m0j 2026-11-29): these items are one item to the recipes when some recipe slot takes them all
     * and no slot takes one of them without the others. {@code slots}: every recipe slot as the item ids it accepts.
     */
    public static boolean alikeInRecipes(List<String> ids, Iterable<? extends Collection<String>> slots) {
        boolean shared = false;
        for (Collection<String> slot : slots) {
            int in = 0;
            for (String id : ids) if (slot.contains(id)) in++;
            if (in == ids.size()) shared = true;
            else if (in > 0) return false;     // a slot tells them apart
        }
        return shared;
    }

    /** A word start (3 letters or more) or one typo in a word of 4 letters or more. */
    static boolean loose(String w, List<String> in) {
        for (String t : in) {
            if (w.length() >= 3 && t.startsWith(w)) return true;   // structural: a word start is 3 letters at least
            if (w.length() >= 4 && t.length() >= 4 && oneEdit(w, t)) return true;   // structural: one typo only in words of 4 letters or more
        }
        return false;
    }

    static final Comparator<Entry> ORDER_TIE = Comparator.comparing((Entry e) -> !e.vanilla()).thenComparingInt(e -> e.name.length()).thenComparing(Entry::id);
    static final Comparator<Scored> ORDER = Comparator.comparingInt((Scored s) -> -s.full).thenComparingInt(s -> -s.any)
            .thenComparingInt(Scored::extra).thenComparingInt(s -> -s.made).thenComparing(Scored::e, ORDER_TIE);

    private static String names(List<Entry> es, int max, boolean ids) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < es.size() && i < max; i++) {
            Entry e = es.get(i);
            String sid = Thing.shortId(e.id);
            out.add((i + 1) + ") " + (ids || !e.name.equalsIgnoreCase(sid.replace('_', ' ')) ? e.name + " (" + sid + ")" : e.name));
        }
        return String.join(", ", out);
    }

    /** Lower-case words split on anything not a letter or digit, each made singular. */
    static List<String> words(String s) {
        List<String> out = new ArrayList<>();
        for (String w : s.toLowerCase(Locale.ROOT).replace("'", "").split("[^a-z0-9]+")) if (!w.isEmpty()) out.add(singular(w));
        return out;
    }

    /**
     * One form for a word and its plural, the same on both sides (only equality and word starts matter, so the form need not
     * be a real word): the plural ending goes, then a word that ends like a plural stem gets its "e" back, so cookie and
     * cookies, berry and berries, torch and torches, pickaxe and pickaxes, potato and potatoes each meet.
     */
    static String singular(String w) {
        String s = w;
        if (s.length() > 4 && s.endsWith("sses")) s = s.substring(0, s.length() - 2);   // structural: glasses -> glass
        else if (s.length() > 3 && s.endsWith("s") && !s.endsWith("ss") && !s.endsWith("us")) s = s.substring(0, s.length() - 1);   // structural: the plural s
        int n = s.length();
        if (n > 2 && s.endsWith("y") && "aeiou".indexOf(s.charAt(n - 2)) < 0) return s.substring(0, n - 1) + "ie";   // structural: berry -> berrie, as berries
        if (n > 2 && (s.endsWith("ch") || s.endsWith("sh") || s.endsWith("x") || s.endsWith("to"))) return s + "e";   // structural: torch -> torche, as torches
        return s;
    }

    static boolean oneEdit(String a, String b) {
        if (a.equals(b)) return true;
        int la = a.length(), lb = b.length();
        if (Math.abs(la - lb) > 1) return false;
        int i = 0, j = 0, d = 0;
        while (i < la && j < lb) {
            if (a.charAt(i) == b.charAt(j)) { i++; j++; continue; }
            if (++d > 1) return false;
            if (la > lb) i++;
            else if (lb > la) j++;
            else if (i + 1 < la && j + 1 < lb && a.charAt(i) == b.charAt(j + 1) && a.charAt(i + 1) == b.charAt(j)) { i += 2; j += 2; }   // swapped letters
            else { i++; j++; }
        }
        return d + (la - i) + (lb - j) <= 1;
    }
}
