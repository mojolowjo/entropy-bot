package io.github.mojolowjo.entropybot.nav.drive;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.EnumMap;
import java.util.Map;

/**
 * Front door F1 (m0j 2026-11-28: "We should note every thing that fails from our nav"): every failed trip of our nav as
 * one JSON line for {@code <world>/nav/nav-failures.jsonl} (time, from, to, stage, reason, feet at the end, the ground
 * there), and the counts by stage for {@code aa nav status}. A trip stopped from outside is not a failure. Pure
 * (JUnit: NavFailuresTest). Loader notes: none (DriveLive writes the line).
 */
public final class NavFailures {
    private final Map<Trip.Stage, Integer> counts = new EnumMap<>(Trip.Stage.class);
    private int trips, arrived;

    /** Counts the ended trip; the JSON line to write when it is a failure of our nav, else null. */
    public String ended(Trip t, long wallMs, String ground) {
        if (t == null || t.running()) return null;
        if (t.stage() == Trip.Stage.STOPPED) return null;
        trips++;
        if (t.state() == Trip.State.ARRIVED) {
            arrived++;
            return null;
        }
        counts.merge(t.stage(), 1, Integer::sum);
        io.github.mojolowjo.entropybot.save.SaveHook.trouble("walk", Trip.text(t.stage()) + ": " + t.why(), null);
        JsonObject o = new JsonObject();
        o.addProperty("ms", wallMs);
        o.addProperty("trip", t.name());
        o.add("from", cell(t.from()));
        o.add("to", cell(t.to()));
        o.addProperty("near", t.near());
        o.addProperty("stage", Trip.text(t.stage()));
        o.addProperty("why", t.why());
        o.add("at", cell(t.at()));
        o.addProperty("ticks", t.ticks());
        o.addProperty("ground", ground == null ? "" : ground);
        return o.toString();
    }

    /** "trips 12, arrived 9, failed 3 (no route 2, move failed 1)". */
    public String status() {
        int failed = trips - arrived;
        StringBuilder b = new StringBuilder("trips ").append(trips).append(", arrived ").append(arrived).append(", failed ").append(failed);
        if (failed > 0) {
            b.append(" (");
            boolean first = true;
            for (var e : counts.entrySet()) {
                if (!first) b.append(", ");
                b.append(Trip.text(e.getKey())).append(' ').append(e.getValue());
                first = false;
            }
            b.append(')');
        }
        return b.toString();
    }

    public int failed() { return trips - arrived; }

    private static JsonArray cell(int[] c) {
        JsonArray a = new JsonArray();
        if (c != null) for (int v : c) a.add(v);
        return a;
    }
}
