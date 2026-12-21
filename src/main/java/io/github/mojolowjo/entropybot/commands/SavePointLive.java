package io.github.mojolowjo.entropybot.commands;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.Quiet;
import io.github.mojolowjo.entropybot.aa.brain.Blueprint;
import io.github.mojolowjo.entropybot.aa.brain.GameClock;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;
import io.github.mojolowjo.entropybot.aa.moves.Step;
import io.github.mojolowjo.entropybot.save.SaveFiles;
import io.github.mojolowjo.entropybot.save.SaveHook;
import io.github.mojolowjo.entropybot.save.SaveRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Save points (plans/save-points.md sections 5 and 6): the game side of making one. Test games only: single player, and
 * {@code save.on} 1 or the owner's {@code aa save}. Asked by SaveRules, made at the end of a client tick before the brain
 * runs ({@code Core.onClientTick}). The server's thread is held between two of its ticks, so the world, the bag and the
 * brain are of one moment; then it saves its world and copies the files while the client waits.
 *
 * <p>A save is {@code <game dir>/entropybot/saves/<number>-<time>-<why>/}: {@code world/}, {@code bot/} (the bot's own
 * files), {@code state.json} (SaveMemory + the body), {@code info.json}, {@code log-tail.txt}, {@code shot.png}. It is
 * written under a temp name and renamed when whole. {@code saves/troubles.json}: the troubles so far and the saves they keep.
 *
 * <p>Loader notes: vanilla IntegratedServer (MinecraftServer#execute, #saveEverything, #getWorldPath), ServerPlayer
 * #saveWithoutId, Screenshot#takeScreenshot; NeoForge ModList (the jar's name and version).
 */
public final class SavePointLive implements SaveHook.Ear {
    public static final SavePointLive INSTANCE = new SavePointLive();
    private static final Logger LOG = LogUtils.getLogger();
    static final String SAVES = "saves", TMP = "tmp";
    private static final long TRY_MS = 2_000;            // structural: how long a good moment is waited for (design section 5)
    private static final long HOLD_MS = 1_000;           // structural: the server ends its tick within this, or the save is skipped
    private static final long WORK_S = 30;               // structural: a world save and copy that takes this long has failed
    private static final int LOG_TAIL = 64 * 1024;       // structural: bytes of the log kept with a save
    private static final long SAME_EVENT_MS = 1_000;     // structural: a walk's failure and its step's failure are one trouble

    /** The bot's files a save leaves out: other saves, logs, and what is read again from the jars. */
    static boolean skipBot(Path rel) {
        String n = rel.getName(0).toString();
        return n.equals(SAVES) || n.equals("logs") || n.equals("recorder") || n.equals(SaveLoadLive.FILE) || n.equals(SaveLoadLive.DONE)
                || rel.getFileName().toString().endsWith(".tmp");
    }

    private final ExecutorService late = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "entropybot-save-points");
        t.setDaemon(true);
        return t;
    });

    private SaveRules rules = new SaveRules();
    private boolean listening;
    private Path root, last;
    private String asked, notNow;
    private boolean keep, broken;
    private long askedAt, walkTroubleAt;

    /** Once per client tick, before the brain. */
    public void tick(Commands c) {
        if (broken) return;
        if (!listening && Tuning.get("save.on") < 1 && asked == null) return;
        try {
            Minecraft mc = Minecraft.getInstance();
            boolean on = Tuning.get("save.on") >= 1 && mc.hasSingleplayerServer() && mc.level != null;
            if (on != listening) {
                listening = on;
                SaveHook.ear(on ? this : null);
                if (on) open();
            }
            if (mc.level == null || mc.player == null || c.aaRuntime == null || !c.ready() || SaveLoadLive.INSTANCE.pending()) return;
            long now = System.currentTimeMillis();                 // wall clock: a save costs wall time
            if (asked == null && on) {
                asked = rules.due(now);
                askedAt = now;
                keep = false;
            }
            if (asked == null) return;
            notNow = badMoment(mc, c);
            if (notNow == null && make(mc, c, now)) {
                asked = null;
                return;
            }
            if (now - askedAt < TRY_MS) return;
            LOG.info("[entropybot] save points: \"{}\" skipped: {}", asked, notNow);
            asked = null;
            rules.skipped(now);
        } catch (Exception | LinkageError e) {
            asked = null;
            rules.skipped(System.currentTimeMillis());
            Quiet.warn("SavePointLive.tick: no save point made", e);
        }
    }

    private void open() {
        Path at = Core.INSTANCE.files() == null ? null : Core.INSTANCE.files().root().resolve(SAVES);
        if (at == null || at.equals(root)) return;
        root = at;
        rules = new SaveRules();
        last = null;
        if (!Files.isDirectory(at)) return;
        try (var ls = Files.list(at)) {                             // an earlier game's saves: never rolled away, the numbers go on
            for (Path p : ls.sorted().toList()) {
                String n = p.getFileName().toString();
                int dash = n.indexOf('-');
                if (dash > 0 && n.substring(0, dash).chars().allMatch(Character::isDigit))
                    rules.found(new SaveRules.Made(Integer.parseInt(n.substring(0, dash)), SaveRules.EARLIER, n), true);
            }
        } catch (IOException e) {
            Quiet.warn("SavePointLive.open: the saves folder is unreadable", e);
        }
    }

    /** Why this tick is no moment for a save, or null. */
    private static String badMoment(Minecraft mc, Commands c) {
        LocalPlayer p = mc.player;
        if (p.isDeadOrDying()) return "the bot is dead";
        if (mc.screen != null) return "a screen is open (" + mc.screen.getClass().getSimpleName() + ")";
        if (p.containerMenu != p.inventoryMenu) return "a container is open";
        if (!p.inventoryMenu.getCarried().isEmpty()) return "an item is on the cursor";
        if (!c.aaOn()) return "aa is off (a load waits for its brain)";
        if (c.aaRuntime.bb.in.otherJob != null || !c.vocab.queued.isEmpty()) return "a job outside the aa orders runs or waits (it is not saved)";
        if (!Blueprint.of(c.aaRuntime.bb).isEmpty()) return "an aa build is open (its plan is not saved)";
        return null;
    }

    private boolean make(Minecraft mc, Commands c, long now) throws Exception {
        if (root == null) open();
        IntegratedServer server = mc.getSingleplayerServer();
        ServerPlayer sp = server == null ? null : server.getPlayerList().getPlayer(mc.player.getUUID());
        if (sp == null) { notNow = "no single player server"; return false; }
        long t0 = System.nanoTime();
        CountDownLatch held = new CountDownLatch(1), go = new CountDownLatch(1), done = new CountDownLatch(1);
        AtomicBoolean work = new AtomicBoolean();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        AtomicReference<SaveFiles.Cost> cost = new AtomicReference<>();
        long[] saveNs = {0};
        int number = rules.next();
        String name = SaveRules.folder(number, new java.text.SimpleDateFormat("HHmmss").format(now), asked);
        Path tmp = root.resolve(TMP), dir = root.resolve(name), before = last;
        Path world = server.getWorldPath(LevelResource.ROOT).normalize(), bot = Core.INSTANCE.files().root();
        server.execute(() -> {
            held.countDown();
            try {
                if (!go.await(WORK_S, TimeUnit.SECONDS) || !work.get()) return;
                long t = System.nanoTime();
                if (!server.saveEverything(true, true, false)) throw new IOException("the game's own save said no");
                saveNs[0] = System.nanoTime() - t;
                cost.set(SaveFiles.copy(world, tmp.resolve("world"), before == null ? null : before.resolve("world"), r -> r.getFileName().toString().equals("session.lock"))
                        .plus(SaveFiles.copy(bot, tmp.resolve("bot"), before == null ? null : before.resolve("bot"), SavePointLive::skipBot)));
            } catch (Throwable e) {
                failed.set(e);
            } finally {
                done.countDown();
            }
        });
        try {
            if (!held.await(HOLD_MS, TimeUnit.MILLISECONDS)) { notNow = "the server did not end its tick within " + HOLD_MS + " ms"; return false; }
            var mine = mc.player.getInventory();
            for (int i = 0; i < mine.getContainerSize(); i++)
                if (!ItemStack.matches(mine.getItem(i), sp.getInventory().getItem(i))) { notNow = "the bag is not the server's yet (slot " + i + ")"; return false; }
            SaveFiles.delete(tmp);
            Files.createDirectories(tmp);
            JsonObject state = c.aaRuntime.saveMemory();
            state.add("body", body(mc.player));
            state.addProperty("player", sp.saveWithoutId(new CompoundTag()).toString());
            Files.writeString(tmp.resolve("state.json"), state.toString(), StandardCharsets.UTF_8);
            Core.INSTANCE.flushWorld();
            TrailRuntime.flushNow();
            io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.flushNow();
            work.set(true);
        } finally {
            go.countDown();
        }
        if (!done.await(WORK_S, TimeUnit.SECONDS)) {
            broken = true;                                        // the server may still be writing there: no second save on top of it
            throw new IOException("the world was not copied within " + WORK_S + " s: no more save points in this game");
        }
        if (failed.get() != null) throw new IOException("the world was not saved: " + failed.get(), failed.get());
        // the learned times are written on their own cadence: the copy gets them as they are now
        Files.writeString(fresh(tmp.resolve("bot").resolve("aa-stats.json")), c.aaRuntime.tree.brain.stats.toJson(), StandardCharsets.UTF_8);
        long ms = (System.nanoTime() - t0) / 1_000_000;            // structural: ns to ms
        SaveFiles.Cost k = cost.get();
        Files.writeString(tmp.resolve("info.json"), info(mc, server, c, number, now, ms, k).toString(), StandardCharsets.UTF_8);
        Path log = mc.gameDirectory.toPath().resolve("logs").resolve("latest.log");
        if (Files.exists(log)) Files.writeString(tmp.resolve("log-tail.txt"), SaveFiles.tail(log, LOG_TAIL), StandardCharsets.UTF_8);
        Files.move(tmp, dir);
        last = dir;
        shot(mc, dir.resolve("shot.png"));
        boolean kept = keep;
        for (SaveRules.Made old : rules.made(new SaveRules.Made(number, now, name), kept)) late.submit(() -> {
            try { SaveFiles.delete(root.resolve(old.folder())); } catch (IOException e) { Quiet.warn("SavePointLive: an old save point stays on disk", e); }
        });
        LOG.info("[entropybot] save point {}: {} ({} KB copied, {} files, {} linked; stopped the game {} ms, the world's own save {} ms){}", number, asked,
                k.bytes() / 1024, k.copied(), k.linked(), (System.nanoTime() - t0) / 1_000_000, saveNs[0] / 1_000_000, kept ? ", kept" : "");      // structural: units
        if (rules.took(ms)) LOG.info("[entropybot] save points: a save stopped the game {} ms: the timer goes to a minute", ms);
        return true;
    }

    /** A linked file is the save before's too: gone first, so a write makes a new one. */
    private static Path fresh(Path f) throws IOException {
        Files.deleteIfExists(f);
        return f;
    }

    private static JsonObject body(LocalPlayer p) {
        JsonObject o = new JsonObject();
        var v = p.getDeltaMovement();
        for (double d : new double[] {p.getX(), p.getY(), p.getZ()}) arr(o, "pos").add(d);
        for (double d : new double[] {v.x, v.y, v.z}) arr(o, "speed").add(d);
        o.addProperty("yaw", p.getYRot());
        o.addProperty("pitch", p.getXRot());
        o.addProperty("onGround", p.onGround());
        o.addProperty("sprint", p.isSprinting());
        o.addProperty("sneak", p.isShiftKeyDown());
        o.addProperty("fall", p.fallDistance);
        o.addProperty("slot", p.getInventory().selected);
        return o;
    }

    private static JsonArray arr(JsonObject o, String k) {
        if (!o.has(k)) o.add(k, new JsonArray());
        return o.getAsJsonArray(k);
    }

    /** The bag as item id -> count, for the check after a load. */
    static Map<String, Integer> bag(LocalPlayer p) {
        Map<String, Integer> out = new TreeMap<>();
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            ItemStack s = p.getInventory().getItem(i);
            if (!s.isEmpty()) out.merge(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), s.getCount(), Integer::sum);
        }
        return out;
    }

    private JsonObject info(Minecraft mc, IntegratedServer server, Commands c, int number, long now, long ms, SaveFiles.Cost k) {
        LocalPlayer p = mc.player;
        JsonObject o = new JsonObject();
        o.addProperty("number", number);
        o.addProperty("why", asked);
        o.addProperty("wallMs", now);
        o.addProperty("clock", GameClock.ms());
        o.addProperty("gameTime", mc.level.getGameTime());
        o.addProperty("world", Core.INSTANCE.worldKey());
        o.addProperty("worldFolder", server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString());
        o.addProperty("seed", server.getWorldData().worldGenOptions().seed());
        o.addProperty("dim", io.github.mojolowjo.entropybot.guard.Guard.dimOf(mc.level));
        o.addProperty("at", p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ());
        o.addProperty("health", p.getHealth());
        o.addProperty("food", p.getFoodData().getFoodLevel());
        JsonObject bag = new JsonObject();
        bag(p).forEach(bag::addProperty);
        o.add("bag", bag);
        JsonArray orders = new JsonArray();
        c.aaRuntime.tree.brain.stack().orders().forEach(orders::add);
        o.add("orders", orders);
        JsonArray plan = new JsonArray();
        for (Step s : c.stepRun.steps.steps()) plan.add(s.text());
        o.add("plan", plan);
        o.addProperty("planAt", c.stepRun.steps.index());
        o.addProperty("walk", io.github.mojolowjo.entropybot.nav.drive.DriveLive.INSTANCE.driving());
        o.addProperty("build", build());
        o.addProperty("minecraft", net.minecraft.SharedConstants.getCurrentVersion().getName());
        JsonObject mods = new JsonObject();
        for (var m : net.neoforged.fml.ModList.get().getMods()) mods.addProperty(m.getModId(), m.getVersion().toString());
        o.add("mods", mods);
        o.addProperty("bytesCopied", k.bytes());
        o.addProperty("ms", ms);
        return o;
    }

    private static String buildSaid;

    /** The bot's own jar: its version, name and the start of its sha1 (two builds of one version differ). */
    static String build() {
        if (buildSaid != null) return buildSaid;
        String v = Core.INSTANCE.version();
        try {
            Path jar = net.neoforged.fml.ModList.get().getModFileById(Core.MODID).getFile().getFilePath();
            byte[] sha = java.security.MessageDigest.getInstance("SHA-1").digest(Files.readAllBytes(jar));
            v += " " + jar.getFileName() + " " + java.util.HexFormat.of().formatHex(sha, 0, 4);      // structural: 8 letters name a build
        } catch (IOException | java.security.GeneralSecurityException | RuntimeException e) {
            v += " (jar unreadable: " + e + ")";
        }
        return buildSaid = v;
    }

    private void shot(Minecraft mc, Path to) {
        NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        late.submit(() -> {
            try (img) {
                img.writeToFile(to);
            } catch (IOException | RuntimeException e) {
                Quiet.warn("SavePointLive: no picture for a save point", e);
            }
        });
    }

    // ---- what the bot tells ----

    @Override public void stepStarts(String step, boolean walk) {
        rules.stepBegan(System.currentTimeMillis());
        if (walk) rules.ask("walk " + step);
    }

    @Override public void planChanged(String order) {
        rules.ask("plan changed");
        if (rules.planChanged(System.currentTimeMillis())) trouble("plan flips", "the plan changed again and again", order);
    }

    @Override public void trouble(String kind, String why, String order) {
        long now = System.currentTimeMillis();
        if (kind.equals("step") && now - walkTroubleAt < SAME_EVENT_MS) return;
        if (kind.equals("walk")) walkTroubleAt = now;
        Minecraft mc = Minecraft.getInstance();
        var aa = Core.INSTANCE.commands.aaRuntime;
        if (mc.player == null || aa == null) return;
        String of = order;
        if (of == null) {
            var d = aa.tree.brain.runningDesire();
            of = d == null ? null : d.id;
        }
        var p = mc.player;
        var t = rules.trouble(kind, why, of, new int[] {p.getBlockX(), p.getBlockY(), p.getBlockZ()}, now);
        LOG.info("[entropybot] save points: trouble {}", t.text());
        writeTroubles();
    }

    private void writeTroubles() {
        if (root == null) return;
        JsonArray a = new JsonArray();
        for (var t : rules.troubles()) {
            JsonObject o = new JsonObject();
            o.addProperty("name", t.name);
            o.addProperty("kind", t.kind);
            o.addProperty("order", t.order);
            o.addProperty("why", t.why);
            JsonArray at = new JsonArray();
            if (t.at != null) for (int v : t.at) at.add(v);
            o.add("at", at);
            o.addProperty("firstWallMs", t.firstAt);
            o.addProperty("times", t.times);
            JsonArray s = new JsonArray();
            for (int n : t.saves) for (var m : rules.made()) if (m.number() == n) s.add(m.folder());
            o.add("saves", s);
            a.add(o);
        }
        String text = new com.google.gson.GsonBuilder().setPrettyPrinting().create().toJson(a);
        Path f = root.resolve("troubles.json");
        late.submit(() -> {
            try {
                Files.createDirectories(f.getParent());
                Files.writeString(f, text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                Quiet.warn("SavePointLive: troubles.json not written", e);
            }
        });
    }

    // ---- the owner's words ----

    /** aa save [note]. */
    String byHand(String note) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.hasSingleplayerServer()) return "save points are for single player worlds only";
        String bad = badMoment(mc, Core.INSTANCE.commands);
        asked = note == null || note.isBlank() ? "by hand" : note.trim();
        askedAt = System.currentTimeMillis();
        keep = true;
        return "ok: save point " + rules.next() + " is made " + (bad == null ? "now" : "when " + bad + " no more (2 s at most)") + ", and kept";
    }

    /** aa saves. */
    String list() {
        List<SaveRules.Made> m = rules.made();
        StringBuilder b = new StringBuilder(m.size() + " save points" + (Tuning.get("save.on") < 1 ? " (save.on 0: only aa save makes one)" : ""));
        if (!m.isEmpty()) b.append(", last ").append(m.get(m.size() - 1).folder());
        for (var t : rules.troubles()) b.append("\n").append(t.text());
        return b.toString();
    }
}
