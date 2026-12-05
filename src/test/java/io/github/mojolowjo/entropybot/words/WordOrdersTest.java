package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WordOrdersTest {
    static final Set<String> PACK = Set.of("structure:village", "minecraft:coal", "minecraft:furnace", "minecraft:torch", "create:zinc_ingot", "create:raw_zinc");

    static WordOrders.Plan of(String json) {
        JsonObject a = JsonParser.parseString(json).getAsJsonObject();
        return WordOrders.of(a, PACK::contains, id -> id.equals("minecraft:torch") ? 12 : 0);
    }

    @Test
    void getAndParts() {
        assertEquals(List.of("aa want minecraft:coal 8"), of("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":8}").lines());
        assertEquals(List.of("aa want minecraft:coal 8 -d"), of("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":8,\"d\":true}").lines());
        assertEquals(List.of("aa want parts minecraft:furnace 1"), of("{\"form\":\"parts\",\"item\":\"minecraft:furnace\",\"n\":1}").lines());
    }

    @Test
    void ordersBatchWhenAllPlainGets() {
        assertEquals(List.of("aa want minecraft:coal 10, minecraft:furnace 1"),
                of("{\"orders\":[{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":10},{\"form\":\"get\",\"item\":\"minecraft:furnace\",\"n\":1}]}").lines());
        assertEquals(List.of("aa want parts minecraft:furnace 1", "aa deposit minecraft:torch 12"),
                of("{\"orders\":[{\"form\":\"parts\",\"item\":\"minecraft:furnace\",\"n\":1},{\"form\":\"put\",\"item\":\"minecraft:torch\"}]}").lines());
    }

    @Test
    void putFindStopStatusChat() {
        assertEquals(List.of("aa deposit minecraft:torch 12"), of("{\"form\":\"put\",\"item\":\"minecraft:torch\"}").lines());
        assertEquals(List.of("aa deposit minecraft:torch 5"), of("{\"form\":\"put\",\"item\":\"minecraft:torch\",\"n\":5}").lines());
        assertTrue(of("{\"form\":\"put\",\"item\":\"minecraft:coal\"}").lines().isEmpty(), "none in the bag: nothing runs");
        assertTrue(of("{\"form\":\"put\"}").ask() != null, "put everything has no command yet: it asks");
        assertEquals(List.of("have minecraft:coal"), of("{\"form\":\"find\",\"item\":\"minecraft:coal\"}").lines());
        assertEquals(List.of("find village"), of("{\"form\":\"find\",\"item\":\"structure:village\"}").lines());
        assertEquals(List.of("aa cancel all"), of("{\"form\":\"stop\"}").lines());
        assertEquals(List.of("aa goals"), of("{\"form\":\"status\"}").lines());
        assertTrue(of("{\"form\":\"none\"}").lines().isEmpty());
        assertNull(of("{\"form\":\"none\"}").say());
    }

    @Test
    void placeWordsAreSaidNotUsed() {
        var p = of("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":3,\"d\":true,\"at\":\"ore chest\"}");
        assertEquals(List.of("aa want minecraft:coal 3 -d"), p.lines());
        assertTrue(p.say().contains("ore chest") && p.say().contains("main chest"), p.say());
    }

    @Test
    void askAndUnknownItems() {
        var p = of("{\"ask\":\"Which zinc?\",\"opts\":[\"create:raw_zinc\",\"create:zinc_ingot\",\"mod:gone\"]}");
        assertEquals("Which zinc?", p.ask());
        assertEquals(List.of("create:raw_zinc", "create:zinc_ingot"), p.opts(), "an option the pack lacks is dropped");
        assertTrue(of("{\"form\":\"get\",\"item\":\"mod:gone\",\"n\":1}").lines().isEmpty(), "never runs an item the pack lacks");
        assertTrue(of("{\"orders\":[{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":1},{\"form\":\"get\",\"item\":\"mod:gone\",\"n\":1}]}").lines().isEmpty(),
                "one bad order: nothing of the line runs");
    }

    @Test
    void reviewFixes() {
        assertTrue(of("{\"orders\":[]}").lines().isEmpty(), "no orders: nothing runs (was \"aa want \")");
        assertTrue(of("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":\"two\"}").lines().isEmpty(), "a bad n is said, not thrown");
        assertTrue(of("{\"orders\":{}}").lines().isEmpty());
        assertTrue(of("{\"form\":\"find\",\"item\":\"structure:x; aa cancel all\"}").lines().isEmpty(), "a place the pack lacks never runs");
        assertEquals(List.of("aa want minecraft:coal 4096"), of("{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":1000000}").lines());
        assertEquals(List.of("minecraft:coal", "minecraft:furnace"),
                of("{\"orders\":[{\"form\":\"get\",\"item\":\"minecraft:coal\",\"n\":10},{\"form\":\"get\",\"item\":\"minecraft:furnace\",\"n\":1}]}").ids());
    }
}
