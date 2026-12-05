package io.github.mojolowjo.entropybot.commands;

import com.google.gson.JsonObject;
import io.github.mojolowjo.entropybot.words.WordHelper;
import io.github.mojolowjo.entropybot.words.WordModel;
import io.github.mojolowjo.entropybot.words.WordOrders;
import io.github.mojolowjo.entropybot.words.WordRules;
import io.github.mojolowjo.entropybot.words.WordShortlist;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Words layer v5 in the game (m0j 2026-11-30): {@code /ebot p <words>} or {@code /ebot prompt <words>} (and a whispered
 * {@code p <words>}). The rules answer first (WordRules, no model); a line too loose for them goes to the tiny model
 * (WordHelper, started on first need). The answer becomes the exact raw lines (WordOrders), which are queued as if the
 * owner had typed them, so every gate of a raw command still applies; the bot says what it understood first. A question
 * back stays open for the next {@code /ebot p} line from the same player ({@code 1}, {@code the ingots}, {@code any}).
 *
 * <p>Adapter. Loader notes: the item pool is {@code BuiltInRegistries.ITEM} (ids and {@code Item.getDescription()}), the bag
 * is {@code LocalPlayer.getInventory()}; both vanilla, the same on Fabric.
 */
final class WordsRuntime {
    private static final Logger LOG = LoggerFactory.getLogger("entropybot");
    static final long ASK_OPEN_MS = 300_000; // structural: a question back stays open five minutes

    /** What the caller does with a result: say a line to the player, then queue the raw lines under their name. */
    interface Out { void say(String to, boolean local, String text); void run(String to, boolean local, boolean verified, String line); }

    private record Pending(String from, boolean local, boolean verified, String words, WordRules.Ctx ctx, JsonObject answer, String error) {}
    private record Open(String asked, List<String> opts, String prev, long at) {}

    private final WordRules rules = WordRules.load();
    private final WordHelper helper;
    private Map<String, String> items;
    private WordRules.Pool pool;
    private WordShortlist shortlist;
    private final Map<String, Open> open = new HashMap<>();
    /** The last order a player gave in words: its items, its words, when (a fix of it is taken within ASK_OPEN_MS). */
    private record Last(List<String> ids, String words, long at) {}
    private final Map<String, Last> lastOrder = new HashMap<>();
    private final ConcurrentLinkedQueue<Pending> done = new ConcurrentLinkedQueue<>();

    WordsRuntime(Path botDir) { helper = new WordHelper(botDir.resolve("words")); }

    /** One words line from a player: the rules' result at once, or "thinking" while the model answers (drain says it). */
    void line(String from, boolean local, boolean verified, String words, Out out) {
        String w = words == null ? "" : words.strip();
        if (w.isEmpty()) { out.say(from, local, "usage: /ebot p <what you want, in plain words>"); return; }
        if (!loadPool()) { out.say(from, local, "words: the item list is not loaded yet (join a world first)"); return; }
        String key = from.toLowerCase(java.util.Locale.ROOT);
        WordRules.Ctx ctx = ctx(key, w);
        JsonObject a = rules.parse(w, pool, ctx);
        if (a != null) {
            LOG.info("[entropybot] words: rules: {} -> {}", w, a);
            finish(from, local, verified, w, ctx, a, "rules", out);
            return;
        }
        List<String> ids = WordModel.ids(shortlist, w, ctx);
        if (!helper.running()) out.say(from, local, "words: thinking (starting the words helper, a few seconds the first time)");
        helper.ask(WordModel.request(ids, ctx, w)).whenComplete((ans, err) ->
                done.add(new Pending(from, local, verified, w, ctx, ans, err != null ? String.valueOf(err.getCause() != null ? err.getCause() : err)
                        : ans == null ? "the model gave no answer" : null)));
    }

    /** Each tick on the game thread: the model's answers that came back. */
    void drain(Out out) {
        Pending p;
        while ((p = done.poll()) != null) {
            try {
                if (p.error() != null) {
                    LOG.info("[entropybot] words: model failed for '{}': {}", p.words(), p.error());
                    out.say(p.from(), p.local(), "words: " + p.error() + " (the raw command still works: /ebot aa want <item> <n>)");
                    continue;
                }
                JsonObject a = rules.guard(p.answer(), p.ctx());
                LOG.info("[entropybot] words: model: {} -> {}", p.words(), a);
                finish(p.from(), p.local(), p.verified(), p.words(), p.ctx(), a, "model", out);
            } catch (RuntimeException e) {     // review 2026-12-05: a malformed answer must not leave the tick or drop the queue
                io.github.mojolowjo.entropybot.Quiet.warn("WordsRuntime.drain could not use the model's answer for '" + p.words() + "'", e);
                out.say(p.from(), p.local(), "words: I could not use the model's answer (" + e + "); the raw command still works");
            }
        }
    }

    private void finish(String from, boolean local, boolean verified, String words, WordRules.Ctx ctx, JsonObject a, String by, Out out) {
        String key = from.toLowerCase(java.util.Locale.ROOT);
        WordOrders.Plan plan = WordOrders.of(a, items::containsKey, this::inBag);
        if (by.equals("model") && a != null && "none".equals(a.has("form") ? a.get("form").getAsString() : null))
            plan = new WordOrders.Plan(List.of(), "I took that as chat, nothing to do (say it another way if it was an order)", null, List.of());
        if (plan.ask() != null) {
            open.put(key, new Open(plan.ask(), plan.opts(), ctx != null && ctx.asked() != null ? ctx.prev() : words, System.currentTimeMillis()));
            StringBuilder b = new StringBuilder(plan.ask());
            for (int i = 0; i < plan.opts().size(); i++) b.append(i == 0 ? " " : ", ").append(i + 1).append(") ").append(plan.opts().get(i));
            out.say(from, local, b + (plan.opts().isEmpty() ? "" : " - answer /ebot p <n|words|any>"));
            return;
        }
        open.remove(key);
        if (plan.lines().isEmpty()) { if (plan.say() != null) out.say(from, local, "words: " + plan.say()); return; }
        // a fix of the last order ("actually make it copper"): the old order's items are cancelled first when they changed
        Last last = lastOrder.get(key);
        List<String> lines = new ArrayList<>();
        if (ctx != null && (ctx.asked() == null || ctx.asked().isEmpty()) && last != null)
            for (String id : last.ids()) if (!plan.ids().contains(id)) lines.add("aa cancel " + id);
        lines.addAll(plan.lines());
        lastOrder.put(key, new Last(plan.ids(), words, System.currentTimeMillis()));
        out.say(from, local, "words (" + by + "): " + plan.say() + " -> " + String.join(" | ", lines));
        for (String l : lines) out.run(from, local, verified, l);
    }

    /** The reply context: an open question, else the last order for a fix ("actually ..."), else none. */
    private WordRules.Ctx ctx(String key, String w) {
        Open o = open.get(key);
        if (o != null && System.currentTimeMillis() - o.at() < ASK_OPEN_MS) return new WordRules.Ctx(o.prev(), o.asked(), o.opts());
        open.remove(key);
        Last last = lastOrder.get(key);
        if (last != null && System.currentTimeMillis() - last.at() >= ASK_OPEN_MS) { lastOrder.remove(key); last = null; }
        return last != null && rules.isFix(w) ? new WordRules.Ctx(last.words(), null, List.of()) : null;
    }


    private boolean loadPool() {
        if (pool != null) return true;
        Map<String, String> m = new LinkedHashMap<>();
        try {
            for (var item : BuiltInRegistries.ITEM) {
                String id = BuiltInRegistries.ITEM.getKey(item).toString();
                if (id.equals("minecraft:air")) continue;
                m.put(id, item.getDescription().getString());
            }
        } catch (RuntimeException e) {
            io.github.mojolowjo.entropybot.Quiet.warn("WordsRuntime.loadPool could not read the item registry", e);
            return false;
        }
        // the places find walks to ("find a village"): the model names them structure:<kind>, WordOrders makes that find <kind>
        for (String k : Commands.POI_KINDS) {
            StringBuilder t = new StringBuilder();
            for (String w : k.split(" ")) if (!w.isEmpty()) t.append(t.length() == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            m.putIfAbsent("structure:" + k.replace(' ', '_'), t + " (structure)");
        }
        if (m.isEmpty()) return false;
        items = m;
        pool = rules.new Pool(m);
        shortlist = rules.shortlist(m);
        LOG.info("[entropybot] words: item list loaded ({} items)", m.size());
        return true;
    }

    private int inBag(String id) {
        var p = Minecraft.getInstance().player;
        if (p == null) return 0;
        int n = 0;
        for (ItemStack s : p.getInventory().items) if (!s.isEmpty() && BuiltInRegistries.ITEM.getKey(s.getItem()).toString().equals(id)) n += s.getCount();
        return n;
    }

    void stop() { helper.stop(); }
}
