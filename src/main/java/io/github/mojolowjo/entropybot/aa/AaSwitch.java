package io.github.mojolowjo.entropybot.aa;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * live-facts (0.39.y3): AA's switch is the world's, not the bot's: {@code on}, {@code since}, {@code heldUntil},
 * live under {@link #KEY} in commands.json's world part ({@code worlds/<key>/commands-world.json},
 * WorldState.COMMANDS_WORLD_KEYS), so a new world starts with AA off. The bot-wide AA settings (fair, look, replan) stay in
 * commands.json's "aa". m0j 2026-12-16: the shelter latch and {@code aa only} / {@code aa needs} went with the old brain. Pure (JUnit: AaSwitchTest).
 * Loader notes: none (Gson only).
 */
public final class AaSwitch {
    private AaSwitch() {}

    /** The world key in commands.json (listed in WorldState.COMMANDS_WORLD_KEYS). */
    public static final String KEY = "aaSwitch";
    public static final String ON = "on", SINCE = "since", HELD = "heldUntil";
    /** Before 0.39.y3 these sat in the bot-wide "aa" object. */
    static final List<String> OLD_GLOBAL = List.of(ON, SINCE, HELD, "shelterBuilt");

    /** The switch object of the current world in {@code root} (commands.json's data), made when missing. */
    public static JsonObject of(JsonObject root) {
        if (!root.has(KEY) || !root.get(KEY).isJsonObject()) root.add(KEY, new JsonObject());
        return root.getAsJsonObject(KEY);
    }

    public static boolean on(JsonObject sw) { return sw.has(ON) && sw.get(ON).getAsBoolean(); }

    public static void turnOn(JsonObject sw, long now) {
        sw.addProperty(ON, true);
        sw.addProperty(SINCE, now);
        sw.remove(HELD);
    }

    public static void turnOff(JsonObject sw) { sw.addProperty(ON, false); }

    public static long heldUntil(JsonObject sw) { return sw.has(HELD) ? sw.get(HELD).getAsLong() : 0; }

    public static void hold(JsonObject sw, long until) { sw.addProperty(HELD, until); }

    /** The strip way's saved switch (off Baritone 0b, m0j 2026-12-22: gone); true = it was on, so its owner is told once. */
    public static boolean dropStrip(JsonObject sw) {
        var was = sw.remove("waysStrip");
        return was != null && was.isJsonPrimitive() && was.getAsBoolean();
    }

    /** Removes the old bot-wide switch keys from the "aa" settings object; the names removed (for the log line). */
    public static List<String> dropOldGlobal(JsonObject aa) {
        List<String> out = new ArrayList<>();
        for (String k : OLD_GLOBAL) if (aa.remove(k) != null) out.add(k);
        return out;
    }
}
