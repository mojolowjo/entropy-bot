package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Words layer v5: one answer (from the rules or the model, the same JSON) becomes the exact bot lines it stands for, what
 * the bot says it is starting, or the question it asks back. Nothing runs here; the caller queues the lines as if the owner
 * had typed them, so the raw commands stay the one way in.
 *
 * <ul>
 * <li>{@code get} item n [d] -> {@code aa want <id> <n> [-d]}; {@code parts} -> {@code aa want parts <id> <n> [-d]}</li>
 * <li>{@code put} item [n] -> {@code aa deposit <id> <n>} (no n: what the bag holds); no item -> asks which (no
 * put-everything command yet)</li>
 * <li>{@code orders} -> each order's line; all plain gets -> one {@code aa want a n, b n} batch</li>
 * <li>{@code find} item -> {@code have <id>} (where my stored ones are); a structure -> {@code find <name>}</li>
 * <li>{@code stop} -> {@code aa cancel all}; {@code status} -> {@code aa goals}; {@code none} (chat) -> nothing</li>
 * <li>{@code ask} -> the question with its options numbered; the reply is the next {@code /ebot p} line</li>
 * </ul>
 * Place words ({@code at}, {@code from}) are said and not used: the bot has no place memory yet (brain stage 4), so it
 * uses the main chest and says so. An item the pack does not have is refused, never run.
 *
 * <p>Pure (JUnit: WordOrdersTest). Loader notes: none.
 */
public final class WordOrders {
    private WordOrders() {}

    /** {@code lines}: run in order; {@code say}: what the bot says; {@code ask}/{@code opts}: a question now open (else null). */
    public record Plan(List<String> lines, String say, String ask, List<String> opts, List<String> ids) {
        public Plan(List<String> lines, String say, String ask, List<String> opts) { this(lines, say, ask, opts, List.of()); }
        static Plan run(List<String> lines, String say, List<String> ids) { return new Plan(lines, say, null, List.of(), ids); }
        static Plan run(List<String> lines, String say) { return run(lines, say, List.of()); }
        static Plan question(String ask, List<String> opts) { return new Plan(List.of(), null, ask, opts); }
        static Plan none(String say) { return new Plan(List.of(), say, null, List.of()); }
    }

    /** The biggest amount one order may ask for (the model's schema maximum). */
    static final int MAX_N = 4096; // structural: WordModel's schema bound

    /**
     * @param known does the pack have this item id
     * @param inBag how many of the id the bag holds now (for a put with no amount)
     */
    public static Plan of(JsonObject a, Predicate<String> known, ToIntFunction<String> inBag) {
        try {
            return plan(a, known, inBag);
        } catch (RuntimeException e) {          // review 2026-12-05: a malformed answer ("n":"two", "orders":{}) is said, never thrown
            return Plan.none("I could not read that answer (" + e.getClass().getSimpleName() + ")");
        }
    }

    private static Plan plan(JsonObject a, Predicate<String> known, ToIntFunction<String> inBag) {
        if (a == null) return Plan.none("I didn't get that; try other words or the raw command (/ebot aa want <item> <n>)");
        if (a.has("ask")) {
            List<String> opts = new ArrayList<>();
            if (a.has("opts") && a.get("opts").isJsonArray()) for (JsonElement e : a.getAsJsonArray("opts")) if (known.test(e.getAsString())) opts.add(e.getAsString());
            return Plan.question(str(a, "ask"), opts);
        }
        if (a.has("orders")) {
            JsonArray os = a.getAsJsonArray("orders");
            if (os.isEmpty()) return Plan.none("I didn't get any order in that");
            List<String> lines = new ArrayList<>(), says = new ArrayList<>(), batch = new ArrayList<>(), ids = new ArrayList<>();
            boolean allGets = true;
            for (JsonElement e : os) {
                JsonObject o = e.getAsJsonObject();
                if (!"get".equals(str(o, "form")) || bool(o, "d")) allGets = false;
            }
            for (JsonElement e : os) {
                Plan p = one(e.getAsJsonObject(), known, inBag);
                if (p.ask() != null || p.lines().isEmpty()) return p;        // one bad order: nothing of the line runs
                lines.addAll(p.lines());
                ids.addAll(p.ids());
                says.add(p.say());
                if (allGets) batch.add(p.lines().get(0).substring(WANT.length()));
            }
            if (allGets) lines = List.of(WANT + String.join(", ", batch));
            return Plan.run(lines, String.join("; ", says), ids);
        }
        return one(a, known, inBag);
    }

    static final String WANT = "aa want ";

    private static Plan one(JsonObject a, Predicate<String> known, ToIntFunction<String> inBag) {
        String form = str(a, "form");
        if (form == null) return Plan.none("I didn't get that (no order in the answer)");
        String id = str(a, "item");
        if (id != null && !known.test(id)) return Plan.none("I don't know an item " + id + " in this pack");
        if (id != null && id.startsWith("structure:") && !form.equals("find")) return Plan.none("a " + id.substring(id.indexOf(':') + 1) + " is a place, not an item: /ebot p find a " + id.substring(id.indexOf(':') + 1));
        String place = place(a);
        int n = a.has("n") && a.get("n").isJsonPrimitive() ? Math.min(MAX_N, Math.max(1, a.get("n").getAsInt())) : 0;
        boolean d = bool(a, "d");
        switch (form) {
            case "get", "parts" -> {
                if (id == null) return Plan.none("I didn't get which item");
                if (n == 0) n = 1;
                String line = WANT + (form.equals("parts") ? "parts " : "") + id + " " + n + (d ? " -d" : "");
                String say = (form.equals("parts") ? "the parts for " : "") + n + " " + id + (d ? ", then into the main chest" : "") + (bool(a, "any") ? " (you said any)" : "") + place;
                return Plan.run(List.of(line), say, List.of(id));
            }
            case "put" -> {
                if (id == null) return Plan.question("Put away which items? (there's no put-everything command yet)", List.of());
                int k = n > 0 ? n : inBag.applyAsInt(id);
                if (k <= 0) return Plan.none("I have no " + id + " to put away");
                return Plan.run(List.of("aa deposit " + id + " " + Math.min(MAX_N, k)), "putting " + k + " " + id + " in the main chest" + place);
            }
            case "find" -> {
                if (id == null) return Plan.none("I didn't get what to find");
                if (id.startsWith("structure:")) { String s = id.substring(id.indexOf(':') + 1).replace('_', ' '); return Plan.run(List.of("find " + s), "looking for a " + s); }
                return Plan.run(List.of("have " + id), "where my " + id + " is" + place);
            }
            case "stop" -> { return Plan.run(List.of("aa cancel all"), "stopping every order"); }
            case "status" -> { return Plan.run(List.of("aa goals"), "my orders"); }
            case "none" -> { return Plan.none(null); }
            default -> { return Plan.none("I didn't get that (" + form + ")"); }
        }
    }

    /** The place words said back: there is no place memory yet. */
    private static String place(JsonObject a) {
        String at = str(a, "at"), from = str(a, "from");
        String w = at != null ? at : from;
        return w == null ? "" : " (I don't know places yet, so not \"" + w + "\": the main chest)";
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : null;
    }

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
    }
}
