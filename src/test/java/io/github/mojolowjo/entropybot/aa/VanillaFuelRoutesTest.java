package io.github.mojolowjo.entropybot.aa;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.aa.NeedChain.Chain;
import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;
import io.github.mojolowjo.entropybot.aa.brain.TestData;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.net.JarURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * todo 3 on the game's OWN recipes, tags and burn times (read from the jars on the test classpath): the switch on is never
 * dearer than off and asks for no flower. Test code only: loader note, the jars' data folders (1.21.1 layout) and
 * NeoForge's furnace_fuels data map.
 */
class VanillaFuelRoutesTest {
    @AfterEach
    void clear() { TestData.clear(); Tuning.reset(); }

    private static final Map<String, JsonObject> FILES = new TreeMap<>();

    /** Every json under {@code root} in each jar that holds the {@code probe} file. */
    private static void read(String probe, String root) throws Exception {
        var urls = VanillaFuelRoutesTest.class.getClassLoader().getResources(probe);
        while (urls.hasMoreElements()) {
            if (!(urls.nextElement().openConnection() instanceof JarURLConnection jc)) continue;
            try (var jar = new java.util.zip.ZipFile(new java.io.File(jc.getJarFileURL().toURI()))) {
                for (var it = jar.entries(); it.hasMoreElements(); ) {
                    var e = it.nextElement();
                    if (!e.getName().startsWith(root) || !e.getName().endsWith(".json")) continue;
                    try (var in = new InputStreamReader(jar.getInputStream(e), StandardCharsets.UTF_8)) { FILES.put(e.getName(), JsonParser.parseReader(in).getAsJsonObject()); }
                }
            }
        }
    }

    private static Set<String> tag(String id) {
        Set<String> out = new TreeSet<>();
        String[] p = id.split(":");
        JsonObject o = FILES.get("data/" + p[0] + "/tags/item/" + p[1] + ".json");
        if (o == null) return out;
        for (JsonElement v : o.getAsJsonArray("values")) {
            String s = v.isJsonObject() ? v.getAsJsonObject().get("id").getAsString() : v.getAsString();
            if (s.startsWith("#")) out.addAll(tag(s.substring(1))); else out.add(TestData.id(s));
        }
        return out;
    }

    /** One slot: its words and items ({@code {"item"}}, {@code {"tag"}} or a list of them). */
    private static void slot(JsonElement e, List<List<String>> opts, List<String> needs) {
        List<String> items = new ArrayList<>(), words = new ArrayList<>();
        for (JsonElement one : e.isJsonArray() ? e.getAsJsonArray() : java.util.Collections.singletonList(e)) {
            JsonObject o = one.getAsJsonObject();
            if (o.has("tag")) { items.addAll(tag(o.get("tag").getAsString())); words.add("#" + o.get("tag").getAsString()); }
            else { items.add(o.get("item").getAsString()); words.add(o.get("item").getAsString()); }
        }
        opts.add(items);
        needs.add(String.join("|", words));
    }

    static TestData game() throws Exception {
        if (FILES.isEmpty()) {
            read("data/minecraft/recipe/red_banner.json", "data/minecraft/recipe/");
            read("data/minecraft/recipe/red_banner.json", "data/minecraft/tags/item/");
            read("data/neoforge/data_maps/item/furnace_fuels.json", "data/neoforge/data_maps/item/");
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(FILES.containsKey("data/minecraft/recipe/red_banner.json")
                && FILES.containsKey("data/neoforge/data_maps/item/furnace_fuels.json"), "the game's data is not on the test classpath");
        TestData d = TestData.planner().noRecipes();
        for (String f : FILES.keySet()) if (f.startsWith("data/minecraft/tags/item/")) {
            String t = "minecraft:" + f.substring("data/minecraft/tags/item/".length(), f.length() - 5);
            for (String i : tag(t)) d.tag(i, t);
        }
        int n = 0;
        for (var e : FILES.entrySet()) {
            if (!e.getKey().startsWith("data/minecraft/recipe/")) continue;
            JsonObject o = e.getValue();
            String type = o.get("type").getAsString();
            List<List<String>> opts = new ArrayList<>();
            List<String> needs = new ArrayList<>();
            String kind = ItemWorth.CRAFT;
            switch (type) {
                case "minecraft:crafting_shaped" -> {
                    for (JsonElement row : o.getAsJsonArray("pattern")) for (char ch : row.getAsString().toCharArray())
                        if (ch != ' ') slot(o.getAsJsonObject("key").get(String.valueOf(ch)), opts, needs);
                }
                case "minecraft:crafting_shapeless" -> { for (JsonElement i : o.getAsJsonArray("ingredients")) slot(i, opts, needs); }
                case "minecraft:smelting" -> { kind = ItemWorth.SMELT; slot(o.get("ingredient"), opts, needs); }
                default -> { continue; }
            }
            JsonObject res = o.getAsJsonObject("result");
            String out = res.get("id").getAsString();
            List<String> first = new ArrayList<>();
            for (List<String> s : opts) first.add(s.get(0));
            d.recipes.computeIfAbsent(out, k -> new ArrayList<>()).add(new ItemWorth.Recipe(res.has("count") ? res.get("count").getAsInt() : 1, first, opts, kind, needs));
            if (opts.size() > 4) d.tableItems.add(out);
            n++;
        }
        assertTrue(n > 800, "the game's recipes: " + n);
        d.fuels.clear();
        JsonObject ff = FILES.get("data/neoforge/data_maps/item/furnace_fuels.json");
        for (var e : ff.getAsJsonObject("values").entrySet()) {
            int t = e.getValue().getAsJsonObject().get("burn_time").getAsInt();
            for (String i : e.getKey().startsWith("#") ? tag(e.getKey().substring(1)) : Set.of(e.getKey())) d.fuel(i, t);
        }
        for (String i : tag("minecraft:non_flammable_wood")) d.fuels.remove(i);
        return d.install();
    }

    record Case(String name, String item, int n, Map<String, Integer> bag, Map<String, List<NeedChain.Spot>> seen) {}

    static List<Case> cases() {
        var tree = Map.of("minecraft:oak_log", List.of(ScenariosTest.tree(10, 40)));
        List<Case> l = new ArrayList<>();
        for (int n : new int[]{1, 3, 8, 16, 24, 64}) {
            for (var bag : List.<Map<String, Integer>>of(Map.of(), Map.of("minecraft:oak_planks", 3), Map.of("minecraft:oak_log", 2, "minecraft:stick", 2),
                    Map.of("minecraft:white_wool", 5, "minecraft:oak_planks", 1), Map.of("minecraft:coal", 1), Map.of("minecraft:oak_log", 2, "minecraft:birch_log", 2), Map.of("minecraft:oak_log", 1, "minecraft:birch_log", 1, "minecraft:spruce_planks", 2),
                    Map.of("minecraft:birch_planks", 5, "minecraft:oak_planks", 5))) {
                Map<String, Integer> b = new TreeMap<>(bag);
                b.put("minecraft:raw_iron", n);
                l.add(new Case(n + " ingots, bag " + bag, "iron_ingot", n, b, tree));
                l.add(new Case(n + " ingots, nothing seen, bag " + bag, "iron_ingot", n, b, Map.of()));
            }
        }
        return l;
    }

    @Test
    void theGamesOwnRecipes_neverDearerAndNoFlowerAsked() throws Exception {
        game();
        StringBuilder sb = new StringBuilder();
        List<String> bad = new ArrayList<>();
        for (Case k : cases()) {
            Set<String> on = new HashSet<>(), off = new HashSet<>();
            Chain a = run(k, 1, on), b = run(k, 0, off);
            sb.append(String.format(java.util.Locale.ROOT, "%-70s on %.1f s, %d asked | off %.1f s, %d asked%n   on:  %s%n   off: %s%n", k.name(), a.seconds(), on.size(), b.seconds(), off.size(), cut(a.why()), cut(b.why())));
            if (!a.ok() || a.explore() && !b.explore()) bad.add(k.name() + ": no way with the routes left out: " + a.why());
            else if (!b.explore() && a.seconds() > b.seconds() + 1e-6) bad.add(k.name() + ": " + a.seconds() + " s on, " + b.seconds() + " s off\n on: " + a.why() + "\n off: " + b.why());
            if (on.stream().anyMatch(x -> x.contains("tulip") || x.contains("poppy") || x.contains("daisy"))) bad.add(k.name() + ": a flower asked: " + on);
        }
        System.out.println(sb);
        assertTrue(bad.isEmpty(), String.join("\n", bad));
    }

    private static String cut(String s) { return s.length() > 330 ? s.substring(0, 330) : s; }

    private static Chain run(Case k, int prune, Set<String> asked) {
        Tuning.set("planner.pruneNeverCheaper", prune);
        return NeedChain.resolve(k.item(), k.n(), FuelRoutesTest.asking(k.bag(), k.seen(), asked));
    }
}
