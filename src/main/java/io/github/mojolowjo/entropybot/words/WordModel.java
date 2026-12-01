package io.github.mojolowjo.entropybot.words;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.List;

/**
 * Words layer v5: what is sent to the tiny model (SmolLM2-135M words v5) under llama.cpp's server, exactly as it was
 * trained and benched ({@code research/words-model/v5/bench5.py}): the prompt lines {@code items:} (the shortlist),
 * {@code prev:} and {@code asked:} on a reply or a fix, {@code msg:}, {@code json:}; and the JSON schema the server holds the
 * answer to, so every answer is one of the answer shapes and every item is one of the shortlist's ids (no invented item).
 *
 * <p>Pure (JUnit: WordModelTest). Loader notes: none (plain JSON over HTTP to 127.0.0.1, see WordHelper).
 */
public final class WordModel {
    private WordModel() {}

    static final int MAX_N = 4096, ASK_LEN = 80, PLACE_LEN = 48, MAX_OPTS = 3, MIN_ORDERS = 2, MAX_ORDERS = 4, PREDICT = 220; // structural: bench5.py's schema and answer length, the model's contract

    /**
     * The model's item list for a line; a reply or a fix ("actually make it 20") names its item in the last order, so the
     * last order's words go first. Tried 2026-11-30: the line's own best first then the last order's (fixed "spruce not oak"
     * on vanilla, but on Let's Create the modded names of "red", "copper one", "chest too" pushed the right item out: 8 wrong
     * actions on set 3 against 6), so not that.
     */
    public static List<String> ids(WordShortlist sl, String msg, WordRules.Ctx ctx) {
        return sl.of(ctx == null || ctx.prev() == null ? msg : ctx.prev() + " " + msg, ctx == null ? List.of() : ctx.opts());
    }

    public static String prompt(List<String> ids, WordRules.Ctx ctx, String msg) {
        StringBuilder b = new StringBuilder("items: ").append(String.join(" ", ids)).append('\n');
        if (ctx != null) {
            b.append("prev: ").append(ctx.prev()).append('\n');
            if (ctx.asked() != null && !ctx.asked().isEmpty())
                b.append("asked: ").append(ctx.asked()).append(" [").append(String.join(" ", ctx.opts())).append("]\n");
        }
        return b.append("msg: ").append(msg).append("\njson: ").toString();
    }

    /** The /completion request body: greedy, one line, the schema. */
    public static JsonObject request(List<String> ids, WordRules.Ctx ctx, String msg) {
        JsonObject r = new JsonObject();
        r.addProperty("prompt", prompt(ids, ctx, msg));
        r.addProperty("n_predict", PREDICT);
        r.addProperty("temperature", 0);
        r.addProperty("cache_prompt", true);
        JsonArray stop = new JsonArray();
        stop.add("\n");
        r.add("stop", stop);
        r.add("json_schema", schema(ids));
        return r;
    }

    public static JsonObject schema(List<String> ids) {
        JsonObject item = new JsonObject();
        item.addProperty("type", "string");
        JsonArray en = new JsonArray();
        for (String i : ids) en.add(i);
        item.add("enum", en);
        JsonObject n = obj("type", "integer");
        n.addProperty("minimum", 1);
        n.addProperty("maximum", MAX_N);
        JsonObject b = obj("type", "boolean");
        JsonObject pl = obj("type", "string");
        pl.addProperty("maxLength", PLACE_LEN);

        JsonObject gpP = new JsonObject();
        gpP.add("form", enumOf("get", "parts"));
        gpP.add("item", item);
        gpP.add("n", n);
        gpP.add("d", b);
        gpP.add("any", b);
        gpP.add("at", pl);
        gpP.add("from", pl);
        JsonObject gp = shape(gpP, "form", "item", "n");

        JsonObject opts = obj("type", "array");
        opts.add("items", item);
        opts.addProperty("minItems", 1);
        opts.addProperty("maxItems", MAX_OPTS);
        JsonObject askS = obj("type", "string");
        askS.addProperty("maxLength", ASK_LEN);
        JsonObject akP = new JsonObject();
        akP.add("ask", askS);
        akP.add("opts", opts);
        JsonObject ak = shape(akP, "ask");

        JsonObject findP = new JsonObject();
        findP.add("form", konst("find"));
        findP.add("item", item);
        findP.add("at", pl);
        JsonObject find = shape(findP, "form", "item");

        JsonObject plainP = new JsonObject();
        plainP.add("form", enumOf("stop", "status", "none"));
        JsonObject plain = shape(plainP, "form");

        JsonObject putP = new JsonObject();
        putP.add("form", konst("put"));
        putP.add("item", item);
        putP.add("n", n);
        putP.add("at", pl);
        JsonObject put = shape(putP, "form");

        JsonObject either = new JsonObject();
        JsonArray gpPut = new JsonArray();
        gpPut.add(gp);
        gpPut.add(put);
        either.add("anyOf", gpPut);
        JsonObject list = obj("type", "array");
        list.add("items", either);
        list.addProperty("minItems", MIN_ORDERS);
        list.addProperty("maxItems", MAX_ORDERS);
        JsonObject ordP = new JsonObject();
        ordP.add("orders", list);
        JsonObject orders = shape(ordP, "orders");

        JsonArray any = new JsonArray();
        if (ids.isEmpty()) {        // no word of the line names an item: an empty enum would let the model write "item": , (cloud run 2026-11-30)
            JsonObject akP0 = new JsonObject();
            akP0.add("ask", askS);
            any.add(plain);
            any.add(shape(akP0, "ask"));
        } else for (JsonObject s : List.of(gp, put, find, plain, ak, orders)) any.add(s);
        JsonObject s = new JsonObject();
        s.add("anyOf", any);
        return s;
    }

    private static JsonObject shape(JsonObject props, String... required) {
        JsonObject o = obj("type", "object");
        o.add("properties", props);
        JsonArray r = new JsonArray();
        for (String k : required) r.add(k);
        o.add("required", r);
        o.addProperty("additionalProperties", false);
        return o;
    }

    private static JsonObject obj(String k, String v) {
        JsonObject o = new JsonObject();
        o.addProperty(k, v);
        return o;
    }

    private static JsonObject enumOf(String... vs) {
        JsonObject o = new JsonObject();
        JsonArray a = new JsonArray();
        for (String v : vs) a.add(v);
        o.add("enum", a);
        return o;
    }

    private static JsonObject konst(String v) { return obj("const", v); }
}
