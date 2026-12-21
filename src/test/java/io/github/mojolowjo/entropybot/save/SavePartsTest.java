package io.github.mojolowjo.entropybot.save;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** Save points: every changeable field of the classes that hold brain memory has a label, and every saved one can be written. */
class SavePartsTest {
    private static Class<?> cls(String name) throws ClassNotFoundException {
        return Class.forName(StateCodec.PKG + name, false, SavePartsTest.class.getClassLoader());
    }

    /** A new field in one of these classes fails here until it is put on a line of SaveParts. */
    @Test
    void everyChangeableField_hasALabel() throws Exception {
        List<String> missing = new ArrayList<>();
        for (String n : SaveParts.classes()) {
            if (SaveParts.partial(n)) continue;
            for (Field f : SaveParts.changeable(cls(n))) if (!SaveParts.labels(n).containsKey(f.getName())) missing.add(n + "." + f.getName());
        }
        assertEquals(List.of(), missing, "fields with no label in SaveParts (SAVED, REBUILT or DROPPED?)");
    }

    @Test
    void noLabel_isLeftForAFieldThatIsGone() throws Exception {
        List<String> gone = new ArrayList<>();
        for (String n : SaveParts.classes())
            for (String f : SaveParts.labels(n).keySet()) {
                try {
                    cls(n).getDeclaredField(f);
                } catch (NoSuchFieldException e) {
                    gone.add(n + "." + f);
                }
            }
        assertEquals(List.of(), gone);
    }

    /** From every saved field down: plain values, containers, records and labelled classes only. */
    @Test
    void everySavedField_canBeWrittenAndRead() throws Exception {
        Set<String> bad = new TreeSet<>();
        Set<Class<?>> seen = new HashSet<>();
        for (String n : SaveParts.classes()) for (Field f : SaveParts.saved(cls(n))) walk(f.getGenericType(), n + "." + f.getName(), seen, bad);
        assertEquals(Set.of(), bad);
    }

    private static void walk(Type t, String at, Set<Class<?>> seen, Set<String> bad) {
        if (t instanceof WildcardType w) { walk(w.getUpperBounds()[0], at, seen, bad); return; }
        if (t instanceof ParameterizedType p) {
            Class<?> r = (Class<?>) p.getRawType();
            if (Map.class.isAssignableFrom(r) || Collection.class.isAssignableFrom(r)) for (Type a : p.getActualTypeArguments()) walk(a, at, seen, bad);
            else bad.add(at + ": " + t);
            return;
        }
        Class<?> c = (Class<?>) t;
        if (c.isPrimitive() || c == String.class || Number.class.isAssignableFrom(c) || c == Boolean.class || c.isEnum()) return;
        if (c.isArray()) { walk(c.getComponentType(), at, seen, bad); return; }
        if (!seen.add(c)) return;
        if (c.isSealed()) { for (Class<?> s : c.getPermittedSubclasses()) walk(s, at + "=" + s.getSimpleName(), seen, bad); return; }
        if (c.isRecord()) { for (RecordComponent rc : c.getRecordComponents()) walk(rc.getGenericType(), at + "." + rc.getName(), seen, bad); return; }
        if (!SaveParts.labelled(c)) bad.add(at + ": " + c.getName());
    }

    /** Board facts that are no memory: wired at the start, read each tick, or the trail (its own file). */
    private static final Set<String> BOARD_REBUILT = Set.of("aa.techTree", "aa.brainStats", "judge.safeWay", "judge.backTo", "judge.clean", "surface.facts", "aa.oreDiscovery",
            "aa.blockAt", "aa.notReady", "aa.worldFacts.fluidAt", "food.facts", "iron.facts", "aa.needWorld", "aa.mainChest", "aa.costTerms", "aa.perSlabAt", "aa.planner",
            "aa.surfaceAt", "aa.tripRun", "aa.mainChestHold", "aa.failures", "judge.body", "judge.line", "judge.hurt", "aa.lootBook", "aa.herdsSeen", "aa.trails", "aa.builds");

    /** A new blackboard fact fails here until it is said whether a save point keeps it (SaveParts.BOARD) or not (above). */
    @Test
    void everyBoardFact_isKnown() throws Exception {
        var fact = java.util.regex.Pattern.compile("String \\w*FACT\\w* = \"([a-z]+\\.[A-Za-z.]+)\"");
        Set<String> unknown = new TreeSet<>();
        try (var files = java.nio.file.Files.walk(java.nio.file.Path.of("src/main/java"))) {
            for (var f : (Iterable<java.nio.file.Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                var m = fact.matcher(java.nio.file.Files.readString(f));
                while (m.find()) unknown.add(m.group(1));
            }
        }
        assertTrue(unknown.size() > 20, "the scan finds the facts: " + unknown);
        unknown.removeAll(SaveParts.BOARD);
        unknown.removeAll(SaveParts.BOARD_STORES);
        unknown.removeAll(BOARD_REBUILT);
        assertEquals(Set.of(), unknown);
    }
}
