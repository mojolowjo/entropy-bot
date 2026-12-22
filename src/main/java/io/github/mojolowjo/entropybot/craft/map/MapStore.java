package io.github.mojolowjo.entropybot.craft.map;

import io.github.mojolowjo.entropybot.craft.RecipeData;
import io.github.mojolowjo.entropybot.craft.map.RecipeMap.Price;
import io.github.mojolowjo.entropybot.io.CacheFiles;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The recipe map on disk (brain plan 5b): a plain text file per fingerprint (todo 4, {@link #fileName}), keyed on a fingerprint of the recipe list and the raw costs.
 * The same server or modpack next time loads it at once; a changed list patches from it. Lines: a header, {@code fp},
 * then {@code raw}, {@code r} (a recipe), {@code p} (a price), {@code m} (a multiplying item); fields are tab-separated,
 * a recipe's cells are '|'-separated ('#': none) and a cell's alternatives ','-separated (item ids hold none of these). Doubles are
 * written with {@link Double#toString}, which reads back exactly. Dead ends are worked out again on load (linear).
 *
 * <p>Pure (JUnit: RecipeMapStoreTest). Loader notes: none, plain Java; the file lives in the mod's own folder.
 */
public final class MapStore {
    static final String HEADER = "entropybot-recipe-map 1";

    static final String PREFIX = "recipe-map-", SUFFIX = ".txt";
    /** The one file of before todo 4: read when it fits, never written or removed. */
    static final String OLD_FILE = "recipe-map.txt";

    private MapStore() {}

    /** The file of one fingerprint: its first 16 hex digits, nothing about the server (todo 4). */
    static String fileName(String fingerprint) {
        if (fingerprint.length() < CacheFiles.HEX) throw new IllegalArgumentException("a fingerprint of " + fingerprint.length() + " digits");
        return PREFIX + fingerprint.substring(0, CacheFiles.HEX) + SUFFIX;
    }

    /** One recipe as a canonical line (what the fingerprint and the patch diff compare). */
    static String line(RecipeData r) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.id()).append('\t').append(r.type()).append('\t').append(r.output()).append('\t').append(r.outCount())
                .append('\t').append(r.width()).append('\t').append(r.height()).append('\t').append(r.shapeless() ? 1 : 0).append('\t');
        if (r.cells().isEmpty()) sb.append('#');     // no cells at all (not one empty cell)
        for (int i = 0; i < r.cells().size(); i++) {
            if (i > 0) sb.append('|');
            sb.append(String.join(",", r.cells().get(i)));
        }
        return sb.toString();
    }

    static RecipeData parse(String line) {
        String[] f = line.split("\t", -1);
        if (f.length != 8) throw new IllegalArgumentException("a recipe line needs 8 fields, has " + f.length);
        List<List<String>> cells = new ArrayList<>();
        if (!"#".equals(f[7])) for (String c : f[7].split("\\|", -1)) cells.add(c.isEmpty() ? List.of() : Arrays.asList(c.split(",")));
        return new RecipeData(f[0], f[1], f[2], Integer.parseInt(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5]), "1".equals(f[6]), cells);
    }

    /** SHA-256 over the sorted recipe lines and the sorted raw costs (hex). Order-free: the manager's hash order does not matter. */
    public static String fingerprint(List<RecipeData> recipes, Map<String, Double> raw) {
        List<String> lines = new ArrayList<>(recipes.size());
        for (RecipeData r : recipes) lines.add(line(r));
        lines.sort(null);
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("no SHA-256 in this Java", e);
        }
        for (String l : lines) {
            md.update(l.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
        }
        for (var e : new TreeMap<>(raw).entrySet()) md.update(("raw\t" + e.getKey() + "\t" + e.getValue() + "\n").getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(md.digest());
    }

    public static String write(RecipeMap m) {
        StringBuilder sb = new StringBuilder(HEADER).append('\n');
        sb.append("fp\t").append(m.fingerprint).append('\n');
        for (var e : new TreeMap<>(m.raw).entrySet()) sb.append("raw\t").append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        for (RecipeData r : m.recipes) sb.append("r\t").append(line(r)).append('\n');
        for (var e : new TreeMap<>(m.prices).entrySet()) {
            Price p = e.getValue();
            sb.append("p\t").append(e.getKey()).append('\t').append(p.raw()).append('\t').append(p.steps()).append('\t')
                    .append(p.recipe() == null ? "-" : p.recipe()).append('\t').append(String.join(",", p.picks())).append('\n');
        }
        for (String s : new java.util.TreeSet<>(m.multiplying)) sb.append("m\t").append(s).append('\n');
        return sb.toString();
    }

    /** Reads a saved map; throws IllegalArgumentException (with the line) on anything off, so a bad file is said and rebuilt. */
    public static RecipeMap read(String text) {
        String[] lines = text.split("\n");
        if (lines.length < 2 || !HEADER.equals(lines[0])) throw new IllegalArgumentException("not a recipe map file (header)");
        String fp = null;
        Map<String, Double> raw = new HashMap<>();
        List<RecipeData> recipes = new ArrayList<>();
        Map<String, Price> prices = new HashMap<>();
        Set<String> mult = new HashSet<>();
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            if (l.isEmpty()) continue;
            int tab = l.indexOf('\t');
            if (tab < 0) throw new IllegalArgumentException("line " + (i + 1) + ": no fields");
            String kind = l.substring(0, tab), rest = l.substring(tab + 1);
            try {
                switch (kind) {
                    case "fp" -> fp = rest;
                    case "raw" -> {
                        String[] f = rest.split("\t");
                        raw.put(f[0], Double.parseDouble(f[1]));
                    }
                    case "r" -> recipes.add(parse(rest));
                    case "p" -> {
                        String[] f = rest.split("\t", -1);
                        prices.put(f[0], new Price(Double.parseDouble(f[1]), Double.parseDouble(f[2]), "-".equals(f[3]) ? null : f[3],
                                f[4].isEmpty() ? List.of() : Arrays.asList(f[4].split(","))));
                    }
                    case "m" -> mult.add(rest);
                    default -> throw new IllegalArgumentException("unknown kind " + kind);
                }
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("line " + (i + 1) + ": " + e.getMessage(), e);
            }
        }
        if (fp == null) throw new IllegalArgumentException("no fingerprint line");
        MapBuilder.Graph g = new MapBuilder.Graph(recipes);
        return new RecipeMap(fp, recipes, raw, prices, MapBuilder.deadEnds(g, prices, raw), mult);
    }
}
