package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.github.mojolowjo.entropybot.aa.brain.Brain;
import io.github.mojolowjo.entropybot.aa.brain.Costs;
import io.github.mojolowjo.entropybot.aa.core.Blackboard;
import io.github.mojolowjo.entropybot.aa.core.Node;
import io.github.mojolowjo.entropybot.aa.core.Status;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The dashboard's live AA tree (to-do vanilla "Dashboard: the live AA tree"): AA's state as JSON, generated from the running
 * tree itself (never a hand-drawn copy), so the panel follows any change to {@link AaTree#build}. Served by the fast
 * channel's {@code GET /aa} and built on the game thread.
 *
 * <ul>
 *   <li>{@code tree}: every node as {id, label, type, s (this tick's status or null), reason, kids} - the shape
 *       {@code aa tree} prints;</li>
 *   <li>{@code path}: the node ids from the root to the deepest RUNNING node this tick;</li>
 *   <li>{@code desires}: the task stack's desires at the last pick: score (above 0 = wanted), skip (parked / cooling
 *       / not wanted, with the reason), and the need's option ranking when it has a picker (m0j 2026-12-16: the old
 *       brain's rank, parts and interrupt notes are gone);</li>
 *   <li>{@code costs}, {@code held}, {@code switches} (the last N decision and outcome lines), {@code counts}.</li>
 * </ul>
 * Pure (Gson only): JUnit AaLiveTest. Loader notes: none.
 */
public final class AaLive {
    private AaLive() {}

    public static int switchesV() { return Tuning.i("aaLive.switches"); }
    public static int depthMax() { return Tuning.i("aaLive.depthMax"); }

    public static JsonObject json(AaTree tree, Blackboard bb, boolean on, int switches) {
        long now = bb.clock.now();
        Map<String, Status> st = bb.tracer.nodes();
        JsonObject o = new JsonObject();
        o.addProperty("t", now);
        o.addProperty("on", on);
        o.addProperty("driver", tree.driver());
        o.addProperty("danger", tree.dangerWhy());
        var rd = tree.brain.runningDesire();
        o.addProperty("running", rd == null ? null : rd.id);
        o.add("tree", node(tree.root, st, 0));
        JsonArray path = new JsonArray();
        Node n = tree.root;
        for (int d = 0; n != null && d < depthMax(); d++) {
            path.add(n.id);
            Node next = null;
            for (Node c : n.children()) if (st.get(c.id) == Status.RUNNING) { next = c; break; }
            n = next;
        }
        o.add("path", path);
        Brain b = tree.brain;
        List<Brain.Scored> sc = new ArrayList<>(b.lastScored());
        List<Need> rungs = Need.all(tree.brain);
        JsonArray ds = new JsonArray();
        for (Brain.Scored s : sc) {
            JsonObject d = new JsonObject();
            d.addProperty("id", s.d().id);
            d.addProperty("kind", s.d().kind.name());
            d.addProperty("node", s.d().node.id);
            d.addProperty("score", r1(s.score()));
            d.addProperty("skip", s.skip());
            d.addProperty("fails", b.streak(s.d().id));
            d.addProperty("running", s.d() == rd);
            for (Need r : rungs) {
                if (r != s.d().node) continue;
                if (r.picker() == null) {          // round 4A N: a need without a set shows its Ways rows line
                    JsonObject op = new JsonObject();
                    op.addProperty("why", r.options());
                    d.add("options", op);
                    continue;
                }
                Need.Picker p = r.picker();
                JsonObject op = new JsonObject();
                op.addProperty("why", p.why());
                op.addProperty("chosen", p.chosenId());
                double c = p.lastCostS();
                if (!Double.isNaN(c)) op.addProperty("costS", r1(c));
                JsonArray rows = new JsonArray();
                for (Need.Row row : p.rows()) {
                    JsonObject x = new JsonObject();
                    x.addProperty("text", row.label());
                    x.addProperty("command", row.command());
                    rows.add(x);
                }
                op.add("rows", rows);
                d.add("options", op);
            }
            ds.add(d);
        }
        o.add("desires", ds);
        JsonArray pk = new JsonArray();                 // the last picks, newest first: time (ms), desire, score, the option it ran
        List<Brain.Pick> ps = b.lastPicks();
        for (int i = ps.size() - 1; i >= 0; i--) {
            JsonObject p = new JsonObject();
            p.addProperty("t", ps.get(i).t());
            p.addProperty("desire", ps.get(i).desire());
            p.addProperty("score", r1(ps.get(i).score()));
            p.addProperty("option", ps.get(i).option());
            pk.add(p);
        }
        o.add("picks", pk);
        o.add("costs", strings(Costs.lines(bb)));
        o.add("held", strings(b.heldLines(now)));
        List<String> dec = bb.tracer.decisions();
        JsonArray sw = new JsonArray();
        for (int i = Math.max(0, dec.size() - Math.max(0, switches)); i < dec.size(); i++) {
            try {
                sw.add(JsonParser.parseString(dec.get(i)));
            } catch (RuntimeException e) {
                sw.add(dec.get(i));
            }
        }
        o.add("switches", sw);
        o.addProperty("lastSwitch", bb.tracer.lastSwitchText(now));
        var k = bb.tracer.counts;
        JsonObject counts = new JsonObject();
        counts.addProperty("switches", k.switches);
        counts.addProperty("pointless", k.pointless);
        counts.addProperty("preempts", k.preempts);
        counts.addProperty("fails", k.fails);
        counts.addProperty("ticks", k.ticks);
        counts.addProperty("picks", b.picks);
        counts.addProperty("stuck", b.stuck);
        o.add("counts", counts);
        return o;
    }

    static JsonObject node(Node n, Map<String, Status> st, int depth) {
        JsonObject j = new JsonObject();
        j.addProperty("id", n.id);
        j.addProperty("label", n.label);
        String type = n.getClass().getSimpleName();
        j.addProperty("type", type.isEmpty() ? n.getClass().getSuperclass().getSimpleName() : type);
        Status s = st.get(n.id);
        j.addProperty("s", s == null ? null : s.name());
        if (s == Status.FAILURE && n.reason() != null) j.addProperty("reason", n.reason());
        List<Node> kids = n.children();
        if (!kids.isEmpty() && depth < depthMax()) {
            JsonArray a = new JsonArray();
            for (Node c : kids) a.add(node(c, st, depth + 1));
            j.add("kids", a);
        }
        return j;
    }

    private static JsonElement strings(List<String> l) {
        JsonArray a = new JsonArray();
        for (String s : l) a.add(s);
        return a;
    }

    private static double r1(double v) { return Double.isFinite(v) ? Math.round(v * 10) / 10.0 : -1; }  // structural: rounded to one decimal for the text
}
