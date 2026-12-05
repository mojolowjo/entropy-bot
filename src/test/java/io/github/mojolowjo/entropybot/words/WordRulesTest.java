package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Java rules layer gives what rules.py gave: rules-golden.jsonl holds the three phrase sets (102 + 80 + 76) and 3,000
 * lines from the v5 training generator, each with rules.py's answer (or null: the model's), on the Let's Create item dump.
 */
class WordRulesTest {
    static final WordRules R = WordRules.load();
    static final WordRules.Pool POOL = pool();

    static WordRules.Pool pool() {
        Map<String, String> items = new LinkedHashMap<>();
        try {
            for (String line : Files.readAllLines(Path.of("src/test/resources/words/lets-create-items.tsv"), StandardCharsets.UTF_8)) {
                if (line.startsWith("#") || line.isBlank()) continue;
                String[] f = line.split("\t", -1);
                items.put(f[0], f[1]);
            }
        } catch (IOException e) { throw new IllegalStateException(e); }
        return R.new Pool(items);
    }

    static WordRules.Ctx ctx(JsonElement c) {
        if (c == null || c.isJsonNull()) return null;
        JsonObject o = c.getAsJsonObject();
        List<String> opts = new ArrayList<>();
        if (o.has("opts") && !o.get("opts").isJsonNull()) for (JsonElement e : o.getAsJsonArray("opts")) opts.add(e.getAsString());
        return new WordRules.Ctx(o.get("prev").getAsString(), o.has("asked") && !o.get("asked").isJsonNull() ? o.get("asked").getAsString() : null, opts);
    }

    @Test
    void sameAnswersAsRulesPy() throws IOException {
        List<String> bad = new ArrayList<>();
        int n = 0, answered = 0;
        for (String line : Files.readAllLines(Path.of("src/test/resources/words/v5/rules-golden.jsonl"), StandardCharsets.UTF_8)) {
            JsonObject g = JsonParser.parseString(line).getAsJsonObject();
            JsonElement want = g.get("out");
            JsonObject got = R.parse(g.get("msg").getAsString(), POOL, ctx(g.get("ctx")));
            n++;
            if (got != null) answered++;
            boolean same = want.isJsonNull() ? got == null : want.equals(got);
            if (!same) bad.add(g.get("msg").getAsString() + " | ctx " + g.get("ctx") + " | py " + want + " | java " + got);
        }
        assertTrue(bad.isEmpty(), bad.size() + " of " + n + " differ:\n" + String.join("\n", bad.subList(0, Math.min(40, bad.size()))));
        assertEquals(1444, answered, "rules.py answered 1444 of the golden lines");
    }

    @Test
    void examples() {
        assertEquals(JsonParser.parseString("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":8}"), R.parse("grab me some coal", POOL, null));
        assertNull(R.parse("I need 20 copper", POOL, null), "a family name is the model's");
        assertEquals(JsonParser.parseString("{\"form\":\"stop\"}"), R.parse("stop", POOL, null));
    }

    @Test
    void guardAsksAgainForTheWrongMetal() {
        var c = new WordRules.Ctx("i need zinc", "Which zinc?", List.of("create:raw_zinc", "create:zinc_ingot"));
        JsonObject wrong = JsonParser.parseString("{\"form\":\"get\",\"item\":\"minecraft:raw_copper\",\"n\":1}").getAsJsonObject();
        assertEquals("Which zinc?", R.guard(wrong, c).get("ask").getAsString());
    }
}
