package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The whole words path with the real model, as the mod runs it (rules, else the Java shortlist + llama-server through
 * WordHelper, then guard), over the three phrase sets. Off unless WORDS_DIR (llama-server + the .gguf), WORDS_CASES (the
 * cases, from the phrase files) and WORDS_OUT are set; the answers are scored by the phrase sets' own checkers in Python.
 */
@EnabledIfEnvironmentVariable(named = "WORDS_DIR", matches = ".+")
class WordsLiveModelTest {
    static String title(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split("_")) b.append(b.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return b.toString();
    }

    @Test
    void runPhraseSets() throws Exception {
        Map<String, String> items = new LinkedHashMap<>();
        for (String line : Files.readAllLines(Path.of(System.getenv().getOrDefault("WORDS_POOL", "src/test/resources/words/lets-create-items.tsv")), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] f = line.split("\t", -1);
            items.put(f[0], f[1]);
        }
        // the game's structures, as the runtime adds them from the world's structure registry (pool_fast.py's list)
        for (String st : "village mineshaft desert_pyramid jungle_temple stronghold ocean_monument woodland_mansion shipwreck ruined_portal pillager_outpost ancient_city trail_ruins".split(" "))
            items.putIfAbsent("structure:" + st, title(st) + " (structure)");
        WordRules r = WordRules.load();
        WordRules.Pool pool = r.new Pool(items);
        WordShortlist sl = r.shortlist(items);
        WordHelper h = new WordHelper(Path.of(System.getenv("WORDS_DIR")));
        List<String> out = new ArrayList<>();
        int failed = 0;
        try {
            for (String line : Files.readAllLines(Path.of(System.getenv("WORDS_CASES")), StandardCharsets.UTF_8)) {
                JsonObject c = JsonParser.parseString(line).getAsJsonObject();
                WordRules.Ctx ctx = WordRulesTest.ctx(c.get("ctx"));
                String msg = c.get("msg").getAsString();
                long t = System.nanoTime();
                JsonObject a = r.parse(msg, pool, ctx);
                String by = "rules";
                if (a == null) {
                    by = "model";
                    try {
                        a = r.guard(h.ask(WordModel.request(WordModel.ids(sl, msg, ctx), ctx, msg)).get(), ctx);
                    } catch (Exception e) {
                        failed++;
                        a = null;
                        by = "error: " + e.getMessage();
                    }
                }
                JsonObject o = new JsonObject();
                o.add("set", c.get("set"));
                o.add("i", c.get("i"));
                o.addProperty("by", by);
                o.add("out", a);
                o.addProperty("sec", (System.nanoTime() - t) / 1e9);
                out.add(o.toString());
            }
        } finally {
            h.stop();
        }
        Files.write(Path.of(System.getenv("WORDS_OUT")), out, StandardCharsets.UTF_8);
        assertTrue(failed == 0, failed + " model calls failed");
    }
}
