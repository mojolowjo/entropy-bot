package io.github.mojolowjo.entropybot.aa.brain;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Brain plan 3 / 5 (m0j 2026-11-29: test on a small popular modpack): the phrase file {@code words/phrases.tsv} against the
 * item list of the Let's Create modpack (Modrinth, MC 1.21.1 NeoForge, 34 mods: Create and add-ons, Farmer's Delight; plus
 * vanilla and NeoForge's tags), read from the jars by {@code words/dump_items.py}. Every phrase gets the answer it names;
 * whatever comes out is an item of the list.
 */
class ItemPhrasesTest {
    static ItemMatch.Index index;
    static Set<String> ids = new HashSet<>();

    static ItemMatch.Index index() throws Exception {
        if (index != null) return index;
        List<ItemMatch.Item> items = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of("src/test/resources/words/lets-create-items.tsv"))) {
            if (l.startsWith("#") || l.isBlank()) continue;
            String[] p = l.split("\t", -1);
            items.add(new ItemMatch.Item(p[0], p[1], p.length > 2 && !p[2].isEmpty() ? List.of(p[2].split(",")) : List.of()));
            ids.add(p[0]);
        }
        index = new ItemMatch.Index(items);
        return index;
    }

    @Test
    void everyPhraseGetsItsAnswer() throws Exception {
        ItemMatch.Index ix = index();
        assertTrue(ix.size() > 2000, "the dump holds the pack's items: " + ix.size());
        List<String> wrong = new ArrayList<>();
        int n = 0;
        for (String l : Files.readAllLines(Path.of("src/test/resources/words/phrases.tsv"))) {
            if (l.startsWith("#") || l.isBlank()) continue;
            n++;
            String[] p = l.split("\t");
            String phrase = p[0], want = p[1].trim();
            ItemMatch.Result r = ItemMatch.match(phrase, ix, 30, 5);
            for (String id : r.shortlist()) if (!ids.contains(id)) wrong.add(phrase + ": " + id + " is no item of the pack");
            if (r.kind() == ItemMatch.Kind.EXACT && !ids.contains(r.id())) wrong.add(phrase + ": " + r.id() + " is no item of the pack");
            String got = r.kind() + " " + (r.kind() == ItemMatch.Kind.EXACT ? r.id() : r.question());
            if (want.startsWith("=")) {
                if (r.kind() != ItemMatch.Kind.EXACT || !r.id().equals(want.substring(1).trim())) wrong.add(phrase + ": want " + want + ", got " + got);
            } else if (want.startsWith("?")) {
                if (r.kind() != ItemMatch.Kind.ASK) wrong.add(phrase + ": want an ask, got " + got);
                else {
                    List<String> first = r.shortlist().subList(0, Math.min(5, r.shortlist().size()));
                    String need = want.substring(1).trim();
                    if (!need.isEmpty()) for (String id : need.split(","))
                        if (!first.contains(id)) wrong.add(phrase + ": want " + id + " among the first 5, got " + first);
                    if (!r.question().contains("aa pick")) wrong.add(phrase + ": the question says how to answer: " + r.question());
                }
            } else if (want.equals("!")) {
                if (r.kind() != ItemMatch.Kind.NONE) wrong.add(phrase + ": want none, got " + got);
            } else wrong.add("bad line: " + l);
        }
        assertTrue(n >= 100, "about 100 phrases: " + n);
        assertTrue(wrong.isEmpty(), wrong.size() + " of " + n + " phrases wrong:\n" + String.join("\n", wrong));
    }
}
