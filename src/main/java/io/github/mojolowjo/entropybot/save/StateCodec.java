package io.github.mojolowjo.entropybot.save;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Save points (plans/save-points.md): the bot's memory to JSON and back, by NAME, never by program object, so a save made by
 * one build loads in another. What of a class is saved is said in one place, {@link SaveParts}; this class only carries it out:
 * <ul>
 * <li>a class with labels: its SAVED fields; a record: all its components; plain values, enums, arrays, lists, sets, maps;</li>
 * <li>a class of {@link SaveParts#SHARED} (an order: several stores hold the same one) is written once under "objects" and
 * referred to by number, so it is one object again after a load;</li>
 * <li>a value whose class is not the declared one (a typed step) carries its class name, read back only inside this mod.</li>
 * </ul>
 * Reading: a final container is filled in place; a field the save lacks keeps its default and is listed ({@link #defaults});
 * a field this build lacks is skipped and listed ({@link #dropped}); a list or map entry that cannot be read is skipped and
 * listed ({@link #problems}). Nothing is lost without a word (rule 7).
 *
 * <p>Pure (JUnit: StateCodecTest, SavePartsTest). Loader notes: none (java reflection on the mod's own classes).
 */
public final class StateCodec {
    static final String PKG = "io.github.mojolowjo.entropybot.";
    private static final String REF = "#ref", TYPE = "#t";

    /** The value cannot be written or read; the message names the place. */
    public static final class Unreadable extends RuntimeException {
        public Unreadable(String m, Throwable cause) { super(m, cause); }
        public Unreadable(String m) { super(m); }
    }

    // ---- writing ----

    private final IdentityHashMap<Object, Integer> ids = new IdentityHashMap<>();
    private final JsonObject objects;
    // ---- reading ----
    private final Map<String, Object> made = new LinkedHashMap<>();
    public final List<String> defaults = new ArrayList<>(), dropped = new ArrayList<>(), problems = new ArrayList<>();

    /** A writer (an empty table) or a reader ({@code objects}: the save's table). */
    public StateCodec(JsonObject objects) { this.objects = objects; }

    public JsonObject objects() { return objects; }

    /** The saved fields of {@code o} (static ones too), as {@link SaveParts} labels them. */
    public JsonObject write(Object o) { return writeFields(o.getClass(), o); }

    /** The saved static fields of {@code c}. */
    public JsonObject writeStatics(Class<?> c) { return writeFields(c, null); }

    private JsonObject writeFields(Class<?> c, Object o) {
        JsonObject out = new JsonObject();
        for (Field f : SaveParts.saved(c)) {
            if (o == null && !Modifier.isStatic(f.getModifiers())) continue;
            try {
                f.setAccessible(true);
                out.add(f.getName(), value(f.get(o), f.getGenericType(), name(c) + "." + f.getName()));
            } catch (IllegalAccessException e) {
                throw new Unreadable(name(c) + "." + f.getName() + " cannot be read: " + e, e);
            }
        }
        return out;
    }

    static String name(Class<?> c) { return c.getName().startsWith(PKG) ? c.getName().substring(PKG.length()) : c.getName(); }

    /** One value as JSON; {@code declared}: the type a reader will know it by. */
    public JsonElement value(Object v, Type declared, String at) {
        if (v == null) return JsonNull.INSTANCE;
        if (v instanceof String s) return new JsonPrimitive(s);
        if (v instanceof Boolean b) return new JsonPrimitive(b);
        if (v instanceof Double || v instanceof Float) return new JsonPrimitive(v.toString());      // text: NaN and the infinities are no JSON numbers
        if (v instanceof Number n) return new JsonPrimitive(n);
        if (v instanceof Enum<?> e) return new JsonPrimitive(e.name());
        Class<?> c = v.getClass();
        if (c.isArray()) {
            JsonArray a = new JsonArray();
            for (int i = 0; i < Array.getLength(v); i++) a.add(value(Array.get(v, i), c.getComponentType(), at + "[" + i + "]"));
            return a;
        }
        if (v instanceof Map<?, ?> m) {
            JsonArray a = new JsonArray();                       // pairs: a key may be an order, not only text; the order is kept
            synchronized (v) {
                for (var e : m.entrySet()) {
                    JsonArray p = new JsonArray();
                    p.add(value(e.getKey(), arg(declared, 0), at + " key"));
                    p.add(value(e.getValue(), arg(declared, 1), at + "{" + brief(e.getKey()) + "}"));
                    a.add(p);
                }
            }
            return ordered(v) ? a : sorted(a);
        }
        if (v instanceof Collection<?> l) {
            JsonArray a = new JsonArray();
            synchronized (v) {
                int i = 0;
                for (Object x : l) a.add(value(x, arg(declared, 0), at + "[" + i++ + "]"));
            }
            return ordered(v) ? a : sorted(a);
        }
        if (SaveParts.SHARED.contains(c)) {
            Integer id = ids.get(v);
            if (id == null) {
                id = ids.size() + 1;
                ids.put(v, id);
                JsonObject body = writeFields(c, v);
                body.addProperty(TYPE, name(c));
                objects.add(String.valueOf(id), body);
            }
            JsonObject r = new JsonObject();
            r.addProperty(REF, id);
            return r;
        }
        JsonObject o;
        if (c.isRecord()) {
            o = new JsonObject();
            for (RecordComponent rc : c.getRecordComponents()) {
                try {
                    rc.getAccessor().setAccessible(true);
                    o.add(rc.getName(), value(rc.getAccessor().invoke(v), rc.getGenericType(), at + "." + rc.getName()));
                } catch (ReflectiveOperationException e) {
                    throw new Unreadable(at + "." + rc.getName() + " cannot be read: " + e, e);
                }
            }
        } else if (SaveParts.labelled(c)) {
            o = writeFields(c, v);
        } else throw new Unreadable(at + ": no way to save a " + name(c) + " (label it in SaveParts)");
        if (raw(declared) != c) o.addProperty(TYPE, name(c));
        return o;
    }

    /** False: a hash set or map, whose order is chance (Set.copyOf's differs from one start of Java to the next). */
    private static boolean ordered(Object v) {
        return v instanceof java.util.SequencedCollection<?> || v instanceof java.util.SequencedMap<?, ?> || v instanceof java.util.EnumMap<?, ?>
                || v instanceof Collection<?> && !(v instanceof Set<?>);
    }

    /** By their text, so the same memory is the same JSON in every game. */
    private static JsonArray sorted(JsonArray a) {
        List<JsonElement> l = new ArrayList<>(a.asList());
        l.sort(java.util.Comparator.comparing(JsonElement::toString));
        JsonArray out = new JsonArray();
        l.forEach(out::add);
        return out;
    }

    private static String brief(Object k) { String s = k instanceof String t ? t : k.getClass().getSimpleName(); return s.length() > 60 ? s.substring(0, 60) : s; }

    // ---- reading ----

    /** The saved fields put back into {@code o}. */
    public void read(JsonObject j, Object o) { readFields(j, o.getClass(), o, Set.of()); }

    /** The saved static fields of {@code c} put back. */
    public void readStatics(JsonObject j, Class<?> c) { readFields(j, c, null, Set.of()); }

    private void readFields(JsonObject j, Class<?> c, Object o, Set<String> done) {
        Set<String> known = new LinkedHashSet<>(done);
        for (Field f : SaveParts.saved(c)) {
            if (o == null && !Modifier.isStatic(f.getModifiers())) continue;
            if (!known.add(f.getName())) continue;
            String at = name(c) + "." + f.getName();
            if (j == null || !j.has(f.getName())) {
                if (!defaults.contains(at)) defaults.add(at);
                continue;
            }
            try {
                f.setAccessible(true);
                Object now = f.get(o);
                JsonElement e = j.get(f.getName());
                boolean fin = Modifier.isFinal(f.getModifiers());
                if (fin || now != null && inPlace(now)) {
                    if (e.isJsonNull() && !fin) { f.set(o, null); continue; }
                    fill(now, e, f.getGenericType(), at);
                } else f.set(o, make(e, f.getGenericType(), at));
            } catch (Unreadable | IllegalAccessException | IllegalArgumentException | IllegalStateException e) {
                problems.add(at + " stays at its default: " + e.getMessage());      // a step type or name this build lacks: the rest still loads
            }
        }
        if (j != null) for (String k : j.keySet())
            if (!known.contains(k) && !k.equals(TYPE)) {
                String at = name(c) + "." + k;
                if (!dropped.contains(at)) dropped.add(at);
            }
    }

    /** An object other code holds on to: filled, never swapped for another. */
    private static boolean inPlace(Object now) {
        return SaveParts.labelled(now.getClass()) && !SaveParts.SHARED.contains(now.getClass());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void fill(Object now, JsonElement e, Type t, String at) {
        if (now instanceof Map m) {
            m.clear();
            readMap(e, t, at, m);
        } else if (now instanceof Collection l) {
            l.clear();
            readList(e, t, at, l);
        } else if (now != null && SaveParts.labelled(now.getClass())) {
            readFields(e.getAsJsonObject(), now.getClass(), now, Set.of());
        } else throw new Unreadable(at + ": a final field that is no container cannot be put back");
    }

    private void readMap(JsonElement e, Type t, String at, Map<Object, Object> into) {
        for (JsonElement x : e.getAsJsonArray()) {
            try {
                JsonArray p = x.getAsJsonArray();
                into.put(make(p.get(0), arg(t, 0), at + " key"), make(p.get(1), arg(t, 1), at + "{" + p.get(0) + "}"));
            } catch (RuntimeException ex) {
                skipped(at, x, ex);
            }
        }
    }

    private void readList(JsonElement e, Type t, String at, Collection<Object> into) {
        for (JsonElement x : e.getAsJsonArray()) {
            try {
                into.add(make(x, arg(t, 0), at + "[]"));
            } catch (RuntimeException ex) {
                skipped(at, x, ex);
            }
        }
    }

    private void skipped(String at, JsonElement x, RuntimeException why) {
        String s = x.toString();
        problems.add(at + ": " + (s.length() > 120 ? s.substring(0, 120) + "..." : s) + " - " + why.getMessage());
    }

    /** A value of type {@code t} from its JSON. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Object make(JsonElement e, Type t, String at) {
        Class<?> c = raw(t);
        if (e == null || e.isJsonNull()) return c.isPrimitive() ? zero(c) : null;
        try {
            if (e.isJsonObject()) {
                JsonObject o = e.getAsJsonObject();
                if (o.has(REF)) return shared(o.get(REF).getAsString(), at);
                if (o.has(TYPE)) c = known(o.get(TYPE).getAsString(), at);
                return object(o, c, at);
            }
            if (c == Object.class) {                       // an untyped value: text, a truth value or a whole number
                JsonPrimitive p = e.getAsJsonPrimitive();
                return p.isBoolean() ? (Object) p.getAsBoolean() : p.isNumber() ? (Object) p.getAsLong() : p.getAsString();
            }
            if (c == String.class) return e.getAsString();
            if (c == boolean.class || c == Boolean.class) return e.getAsBoolean();
            if (c == int.class || c == Integer.class) return e.getAsInt();
            if (c == long.class || c == Long.class) return e.getAsLong();
            if (c == double.class || c == Double.class) return Double.valueOf(e.getAsString());
            if (c == float.class || c == Float.class) return Float.valueOf(e.getAsString());
            if (c.isEnum()) return Enum.valueOf((Class) c, e.getAsString());
            if (c.isArray()) {
                JsonArray a = e.getAsJsonArray();
                Object out = Array.newInstance(c.getComponentType(), a.size());
                for (int i = 0; i < a.size(); i++) Array.set(out, i, make(a.get(i), c.getComponentType(), at + "[" + i + "]"));
                return out;
            }
            if (Map.class.isAssignableFrom(c)) {
                Map<Object, Object> m = c == TreeMap.class || c == SortedMap.class || c == NavigableMap.class ? new TreeMap<>()
                        : java.util.EnumMap.class == c ? new java.util.EnumMap(raw(arg(t, 0))) : new LinkedHashMap<>();
                readMap(e, t, at, m);
                return m;
            }
            if (Collection.class.isAssignableFrom(c)) {
                Collection<Object> l = SortedSet.class.isAssignableFrom(c) ? new TreeSet<>() : Set.class.isAssignableFrom(c) ? new LinkedHashSet<>()
                        : c == ArrayDeque.class ? new ArrayDeque<>() : new ArrayList<>();
                readList(e, t, at, l);
                return l;
            }
        } catch (Unreadable u) {
            throw u;
        } catch (RuntimeException ex) {
            throw new Unreadable(at + ": not a " + name(c) + ": " + ex.getMessage(), ex);
        }
        throw new Unreadable(at + ": no way to read a " + name(c));
    }

    private static Class<?> known(String n, String at) {
        try {
            return Class.forName(PKG + n);                  // this mod's classes only: a save file never names another
        } catch (ClassNotFoundException e) {
            throw new Unreadable(at + ": this build has no " + n, e);
        }
    }

    private Object shared(String id, String at) {
        Object o = made.get(id);
        if (o != null) return o;
        JsonObject body = objects.getAsJsonObject(id);
        if (body == null) throw new Unreadable(at + ": the save names object " + id + " and does not hold it");
        Class<?> c = known(body.get(TYPE).getAsString(), at);
        List<String> args = SaveParts.made(c);
        o = construct(body, c, args, at);
        made.put(id, o);                                    // before its fields: two orders may name each other
        readFields(body, c, o, new LinkedHashSet<>(args));
        return o;
    }

    private Object object(JsonObject o, Class<?> c, String at) {
        if (c.isRecord()) {
            RecordComponent[] rc = c.getRecordComponents();
            Class<?>[] types = new Class<?>[rc.length];
            Object[] vals = new Object[rc.length];
            for (int i = 0; i < rc.length; i++) {
                types[i] = rc[i].getType();
                if (!o.has(rc[i].getName())) {
                    String d = name(c) + "." + rc[i].getName();
                    if (!defaults.contains(d)) defaults.add(d);
                }
                vals[i] = make(o.get(rc[i].getName()), rc[i].getGenericType(), at + "." + rc[i].getName());
            }
            for (String k : o.keySet()) {
                boolean has = k.equals(TYPE);
                for (RecordComponent r : rc) has |= r.getName().equals(k);
                if (!has && !dropped.contains(name(c) + "." + k)) dropped.add(name(c) + "." + k);
            }
            try {
                Constructor<?> k = c.getDeclaredConstructor(types);
                k.setAccessible(true);
                return k.newInstance(vals);
            } catch (ReflectiveOperationException e) {
                throw new Unreadable(at + ": a " + name(c) + " cannot be made: " + (e.getCause() == null ? e : e.getCause()), e);
            }
        }
        if (!SaveParts.labelled(c)) throw new Unreadable(at + ": no way to read a " + name(c));
        List<String> args = SaveParts.made(c);
        Object x = construct(o, c, args, at);
        readFields(o, c, x, new LinkedHashSet<>(args));
        return x;
    }

    private Object construct(JsonObject o, Class<?> c, List<String> args, String at) {
        try {
            Class<?>[] types = new Class<?>[args.size()];
            Object[] vals = new Object[args.size()];
            for (int i = 0; i < types.length; i++) {
                Field f = c.getDeclaredField(args.get(i));
                types[i] = f.getType();
                if (!o.has(f.getName())) throw new Unreadable(at + ": the save lacks " + name(c) + "." + f.getName() + ", which it cannot be made without");
                vals[i] = make(o.get(f.getName()), f.getGenericType(), at + "." + f.getName());
            }
            Constructor<?> k = c.getDeclaredConstructor(types);
            k.setAccessible(true);
            return k.newInstance(vals);
        } catch (ReflectiveOperationException e) {
            throw new Unreadable(at + ": a " + name(c) + " cannot be made: " + (e.getCause() == null ? e : e.getCause()), e);
        }
    }

    // ---- types ----

    static Class<?> raw(Type t) {
        if (t instanceof Class<?> c) return c;
        if (t instanceof ParameterizedType p) return (Class<?>) p.getRawType();
        if (t instanceof WildcardType w) return raw(w.getUpperBounds()[0]);
        return Object.class;
    }

    static Type arg(Type t, int i) {
        return t instanceof ParameterizedType p && p.getActualTypeArguments().length > i ? p.getActualTypeArguments()[i] : Object.class;
    }

    private static Object zero(Class<?> c) { return Array.get(Array.newInstance(c, 1), 0); }
}
