package io.github.mojolowjo.entropybot.commands;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.GameClock;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.save.StateDiff;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Save points (plans/save-points.md section 7): a game started on a save point. The script put the save's world and bot
 * files in place and wrote {@code <game dir>/entropybot/load.json} ({@code save}: the save's folder, {@code mode}). From the
 * server's first tick the world is frozen (the game's own /tick freeze), the body is held at the saved spot (a freeze does
 * not cover players) and cannot be hurt, and the brain waits at {@link #gate}. When the chunks and the bot's facts are there
 * it all goes back at once: vitals, body, clock, memory; then the world runs. The memory is written out again and compared
 * with the save, so a wrong load says so. A load that fails leaves the brain waiting and the world still.
 *
 * <p>Loader notes: NeoForge ServerStartedEvent; vanilla ServerTickRateManager#setFrozen, FoodData#readAdditionalSaveData,
 * ServerGamePacketListenerImpl#resetPosition, MobEffectInstance#load.
 */
public final class SaveLoadLive {
    public static final SaveLoadLive INSTANCE = new SaveLoadLive();
    private static final Logger LOG = LogUtils.getLogger();
    static final String FILE = "load.json", DONE = "load-done.json";
    private static final long BEFORE_MS = 600_000;       // structural: until the let-go the clock runs 10 min behind the saved time, so it never goes back
    private static final int GIVE_UP_TICKS = 3 * 60 * 20;     // structural: 3 minutes (design section 7)
    private static final int CHUNKS = 3;                 // structural: chunks round the bot that must be there (the view may be wider)
    private static final int SETTLE_TICKS = 40;          // structural: 2 s with nothing missing
    private static final int FIRST_PLAN_TICKS = 20 * 120;     // structural: the first plan after the load is looked for this long

    private enum At { UNREAD, NONE, WAITING, FAILED, LOADED }

    private volatile At at = At.UNREAD;
    private JsonObject state, info;
    private Path file, save;
    private String missing = "the world";
    private int ticks, ready, planTicks = -1;

    /** A save is being loaded, or its load failed: the brain waits, and no save point is made. */
    public boolean pending() { return look() == At.WAITING || at == At.FAILED; }

    private synchronized At look() {
        if (at != At.UNREAD) return at;
        file = Minecraft.getInstance().gameDirectory.toPath().resolve(Core.MODID).resolve(FILE);
        if (!Files.exists(file)) return at = At.NONE;
        try {
            JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            String mode = o.has("mode") ? o.get("mode").getAsString() : "decide";
            if (!mode.equals("decide")) throw new IOException("mode \"" + mode + "\" is not built (only \"decide\")");
            save = Path.of(o.get("save").getAsString());
            state = JsonParser.parseString(Files.readString(save.resolve("state.json"), StandardCharsets.UTF_8)).getAsJsonObject();
            info = JsonParser.parseString(Files.readString(save.resolve("info.json"), StandardCharsets.UTF_8)).getAsJsonObject();
            GameClock.restore(state.get("clock").getAsLong() - BEFORE_MS);
            at = At.WAITING;
            LOG.info("[entropybot] save points: loading {} (made by {}, running {}), mode {}", save.getFileName(), info.get("build").getAsString(), SavePointLive.build(), mode);
        } catch (IOException | RuntimeException e) {
            failed("load.json or the save it names cannot be read: " + e);
        }
        return at;
    }

    /** NeoForge ServerStartedEvent: the world stands still before its first tick. */
    public void serverStarted(MinecraftServer server) {
        if (!pending()) return;
        server.tickRateManager().setFrozen(true);
        LOG.info("[entropybot] save points: the world is frozen until the save is back");
    }

    /** Once per client tick: the body is held, the wait is counted. */
    public void tick() {
        try {
            if (planTicks >= 0) firstPlan();
            if (!pending()) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.player == null || mc.level == null || state == null) return;
            if (ticks++ == 0 && mc.getSingleplayerServer() != null) {
                var id = mc.player.getUUID();
                var server = mc.getSingleplayerServer();
                server.execute(() -> { var sp = server.getPlayerList().getPlayer(id); if (sp != null) sp.setInvulnerable(true); });
            }
            hold(mc.player);
            if (at == At.WAITING && ticks > GIVE_UP_TICKS) failed("not ready after 3 minutes, still missing: " + missing);
        } catch (RuntimeException e) {
            failed("the wait broke: " + e);
        }
    }

    private void hold(LocalPlayer p) {
        JsonArray c = state.getAsJsonObject("body").getAsJsonArray("pos");
        p.setNoGravity(true);
        p.setDeltaMovement(0, 0, 0);
        p.setPos(c.get(0).getAsDouble(), c.get(1).getAsDouble(), c.get(2).getAsDouble());
        p.fallDistance = 0;
    }

    /** From the brain's tick, its facts read and nothing decided yet. True: not this tick. */
    boolean gate(AaRuntime aa) {
        if (!pending()) return false;
        if (at == At.FAILED) return true;
        missing = missing(aa);
        ready = missing == null ? ready + 5 : 0;         // game fact: the brain ticks every 5 client ticks
        if (ready < SETTLE_TICKS) return true;
        try {
            letGo(aa);
        } catch (Exception e) {
            failed(String.valueOf(e.getMessage() == null ? e : e.getMessage()));
            LOG.warn("[entropybot] save points: the load stopped", e);
        }
        return true;                                     // the facts of this tick were read under the waiting clock
    }

    private static String missing(AaRuntime aa) {
        Minecraft mc = Minecraft.getInstance();
        int cx = mc.player.chunkPosition().x, cz = mc.player.chunkPosition().z;
        for (int x = cx - CHUNKS; x <= cx + CHUNKS; x++)
            for (int z = cz - CHUNKS; z <= cz + CHUNKS; z++)
                if (!mc.level.hasChunk(x, z)) return "chunk " + x + " " + z;
        int unread = io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.arrivalsPending();
        if (unread > 0) return unread + " chunks not read yet";
        if (!Core.INSTANCE.baritone.hooked()) return "Baritone";
        return aa.notReadyToLoad();
    }

    private void letGo(AaRuntime aa) throws Exception {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        var server = mc.getSingleplayerServer();
        if (server == null) throw new IOException("a save point loads into a single player world only");
        // ---- the memory first: when it cannot be read nothing else has changed ----
        SaveMemory.Loaded l = aa.loadMemory(state);
        List<String> diff = StateDiff.of(state, aa.saveMemory(), Set.of("clock", "body", "player"));
        JsonObject b = state.getAsJsonObject("body");
        JsonArray pos = b.getAsJsonArray("pos"), v = b.getAsJsonArray("speed");
        double x = pos.get(0).getAsDouble(), y = pos.get(1).getAsDouble(), z = pos.get(2).getAsDouble();
        CompoundTag was = parse(state.get("player").getAsString());
        var id = p.getUUID();
        server.submit(() -> vitals(server.getPlayerList().getPlayer(id), was, x, y, z, b.get("yaw").getAsFloat(), b.get("pitch").getAsFloat()))
                .get(10, TimeUnit.SECONDS);              // structural: the server ticks 20 times a second
        // ---- the body, on the client: the game does not send a joining player its speed ----
        p.setNoGravity(was.getBoolean("NoGravity"));
        p.absMoveTo(x, y, z, b.get("yaw").getAsFloat(), b.get("pitch").getAsFloat());      // put there, as the server's was: no move, no look
        p.setYHeadRot(b.get("yaw").getAsFloat());
        p.setDeltaMovement(v.get(0).getAsDouble(), v.get(1).getAsDouble(), v.get(2).getAsDouble());
        p.setOnGround(b.get("onGround").getAsBoolean());
        p.setSprinting(b.get("sprint").getAsBoolean());
        p.fallDistance = b.get("fall").getAsFloat();
        p.getInventory().selected = b.get("slot").getAsInt();
        server.execute(() -> server.tickRateManager().setFrozen(false));
        at = At.LOADED;
        planTicks = 0;
        LOG.info("[entropybot] loaded save point {} (made by {}, running {}), mode decide: {} order(s) back, {} field(s) at their default {}, {} dropped {}{}{}",
                info.get("number").getAsInt(), info.get("build").getAsString(), SavePointLive.build(), l.orders(), l.defaults().size(), l.defaults(), l.dropped().size(), l.dropped(),
                l.problems().isEmpty() ? "" : "; could not read: " + l.problems(), l.notes().isEmpty() ? "" : "; " + l.notes());
        LOG.info("[entropybot] save points: load check: memory {}; bag {}; at {} {} {} (saved {}); orders {} (saved {}); clock {} (saved {})",
                diff.isEmpty() ? "the same as saved" : diff.size() + " place(s) differ: " + diff.subList(0, Math.min(12, diff.size())),       // structural: a log line's length
                bagDiff(p), p.getBlockX(), p.getBlockY(), p.getBlockZ(), info.get("at").getAsString(), aa.tree.brain.stack().orders(), info.get("orders"),
                GameClock.ms(), state.get("clock").getAsLong());
        Files.writeString(file.resolveSibling(DONE), Files.readString(file, StandardCharsets.UTF_8), StandardCharsets.UTF_8);
        Files.delete(file);                              // the next start of this game is a plain one
    }

    private static CompoundTag parse(String snbt) throws IOException {
        try {
            return TagParser.parseTag(snbt);
        } catch (CommandSyntaxException e) {
            throw new IOException("the saved player cannot be read: " + e.getMessage(), e);
        }
    }

    /** Server thread: what ran on while the bot waited goes back to the saved player's. */
    private static void vitals(ServerPlayer sp, CompoundTag was, double x, double y, double z, float yaw, float pitch) {
        if (sp == null) throw new IllegalStateException("the player is not on the server");
        sp.setInvulnerable(was.getBoolean("Invulnerable"));
        sp.removeAllEffects();
        if (was.contains("active_effects", Tag.TAG_LIST)) {
            ListTag fx = was.getList("active_effects", Tag.TAG_COMPOUND);
            for (int i = 0; i < fx.size(); i++) {
                MobEffectInstance e = MobEffectInstance.load(fx.getCompound(i));
                if (e != null) sp.addEffect(e);
            }
        }
        sp.setHealth(was.getFloat("Health"));
        sp.getFoodData().readAdditionalSaveData(was);
        sp.setAirSupply(was.getShort("Air"));
        sp.setRemainingFireTicks(was.getShort("Fire"));
        sp.fallDistance = was.getFloat("FallDistance");
        sp.absMoveTo(x, y, z, yaw, pitch);
        sp.connection.resetPosition();
    }

    private String bagDiff(LocalPlayer p) {
        Map<String, Integer> saved = new TreeMap<>();
        for (var e : info.getAsJsonObject("bag").entrySet()) saved.put(e.getKey(), e.getValue().getAsInt());
        Map<String, Integer> now = SavePointLive.bag(p);
        return saved.equals(now) ? "the same (" + now.size() + " kinds)" : now + " was " + saved;
    }

    /** The first plan of the new build, beside what the original ran at the save. */
    private void firstPlan() {
        var c = Core.INSTANCE.commands;
        if (c.stepRun.running()) {
            planTicks = -1;
            LOG.info("[entropybot] save points: first plan after the load: {}; at the save, step {} of: {}", c.stepRun.steps.steps().stream().map(Step::text).toList(),
                    info.get("planAt").getAsInt() + 1, info.get("plan"));
        } else if (++planTicks > FIRST_PLAN_TICKS) {
            planTicks = -1;
            LOG.info("[entropybot] save points: no plan ran within 2 minutes of the load; at the save, step {} of: {}", info.get("planAt").getAsInt() + 1, info.get("plan"));
        }
    }

    private void failed(String why) {
        at = At.FAILED;
        LOG.error("[entropybot] save points: LOAD FAILED: {}. The bot stands still in a frozen world.", why);
        try {
            if (file != null && Files.exists(file)) Files.move(file, file.resolveSibling("load-failed.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            Quiet.warn("SaveLoadLive: load.json could not be put aside", e);
        }
    }
}
