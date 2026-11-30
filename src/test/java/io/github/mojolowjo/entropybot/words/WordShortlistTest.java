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
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The model's shortlist is pool_fast.py's (the lists it was trained on): its top 30 for 508 lines on the Let's Create dump. */
class WordShortlistTest {
    @Test
    void sameTop30AsPoolFast() throws IOException {
        Map<String, String> items = new LinkedHashMap<>();
        for (String line : Files.readAllLines(Path.of("src/test/resources/words/lets-create-items.tsv"), StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] f = line.split("\t", -1);
            items.put(f[0], f[1]);
        }
        WordShortlist s = WordRules.load().shortlist(items);
        List<String> bad = new ArrayList<>();
        int n = 0;
        for (String line : Files.readAllLines(Path.of("src/test/resources/words/v5/shortlist-golden.jsonl"), StandardCharsets.UTF_8)) {
            JsonObject g = JsonParser.parseString(line).getAsJsonObject();
            List<String> want = new ArrayList<>();
            for (JsonElement e : g.getAsJsonArray("ids")) want.add(e.getAsString());
            List<String> got = s.of(g.get("msg").getAsString(), List.of());
            n++;
            if (!want.equals(got)) bad.add(g.get("msg").getAsString() + "\n  py   " + want + "\n  java " + got);
        }
        assertTrue(bad.isEmpty(), bad.size() + " of " + n + " differ:\n" + String.join("\n", bad.subList(0, Math.min(10, bad.size()))));
    }

    @Test
    void difflibRatio() {
        assertEquals(2.0 * 5 / 11, WordShortlist.ratio("coper", "copper"), 1e-12);
        assertEquals(1.0, WordShortlist.ratio("iron", "iron"), 1e-12);
    }
}
