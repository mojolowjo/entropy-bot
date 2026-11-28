package io.github.mojolowjo.entropybot;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.baritone.BaritoneHook;
import io.github.mojolowjo.entropybot.engine.EngineProcess;
import io.github.mojolowjo.entropybot.engine.Reflexes;
import io.github.mojolowjo.entropybot.events.EventRing;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.guard.MixinFlags;
import io.github.mojolowjo.entropybot.io.BotFiles;
import io.github.mojolowjo.entropybot.memory.Knowledge;
import io.github.mojolowjo.entropybot.poi.Pois;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.util.List;
import java.util.UUID;

/** Everything the mod runs, wired together; {@code BotAPI} is the static face of this. */
public final class Core {
    private static final Logger LOG = LogUtils.getLogger();
    public static final Core INSTANCE = new Core();
    public static final String MODID = "entropybot";

    public final EventRing events = new EventRing();
    public final Guard guard = Guard.INSTANCE;
    public final BaritoneHook baritone = new BaritoneHook();
    public final EngineProcess engine = new EngineProcess();
    public final Knowledge knowledge = new Knowledge();
    public final Pois pois = new Pois();
    /** B7d (D3): the listed ores and the explored chunks (ores.json, explored.json; moved over from memory.json once). */
    public final io.github.mojolowjo.entropybot.cave.MineNotes mineNotes = new io.github.mojolowjo.entropybot.cave.MineNotes();
    public final io.github.mojolowjo.entropybot.engine.Reconnect reconnect = new io.github.mojolowjo.entropybot.engine.Reconnect(events);
    public final Reflexes reflexes = new Reflexes(events, engine, knowledge);
    public final io.github.mojolowjo.entropybot.commands.Commands commands = new io.github.mojolowjo.entropybot.commands.Commands(this);
    public final String token = UUID.randomUUID().toString();
    private volatile BotFiles files;
    private long tick;
    private boolean ready, inWorld;
    /** B7b: the ground the bot has had loaded, painted into map tiles for the dashboard. */
    private io.github.mojolowjo.entropybot.map.TerrainMap terrain;

    /** 0.23.1: the terrain map (explore asks it which chunks are painted), or null. */
    public io.github.mojolowjo.entropybot.map.TerrainMap terrain() { return terrain; }
    private int errors;
    /** B7e (E5): the flight recorder; NONE until E5 installs its own in the ready block. Read by E1's debug verbs. */
    public volatile io.github.mojolowjo.entropybot.recorder.Recorder recorder = io.github.mojolowjo.entropybot.recorder.Recorder.NONE;

    private Core() {
        guard.attachEvents(events);
    }

    public String version() {
        return ModList.get().getModContainerById(MODID).map(c -> c.getModInfo().getVersion().toString()).orElse("unknown");
    }

    public BotFiles files() { return files; }

    private volatile String worldKey;

    /** 0.31.0 (c): the current world's key (folder under entropybot/worlds), or null before the first world. */
    public String worldKey() { return worldKey; }

    /** 0.31.0: the current world is the main server (the root's old world-bound keys belong to it). */
    public boolean isMainWorld() {
        BotFiles f = files;
        String k = worldKey;
        return f != null && k != null && k.equals(io.github.mojolowjo.entropybot.io.WorldState.mainKey(f.root()));
    }

    /**
     * 0.31.0 (c): the world's key from the game (vanilla: the integrated server's level folder, or the server address).
     * Loader API: none (vanilla Minecraft client classes only).
     */
    private static String keyOf(Minecraft mc) {
        try {
            if (mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null) {
                java.nio.file.Path p = mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
                return io.github.mojolowjo.entropybot.io.WorldState.key(false, p.getFileName() == null ? null : p.getFileName().toString(), null);
            }
            net.minecraft.client.multiplayer.ServerData sd = mc.getCurrentServer();
            return sd == null ? null : io.github.mojolowjo.entropybot.io.WorldState.key(true, null, sd.ip);
        } catch (RuntimeException e) {
            LOG.warn("[entropybot] world: couldn't tell which world this is: {}", e.toString());
            return null;
        }
    }

    /**
     * 0.31.0 (c): at a join. Points the files at entropybot/worlds/&lt;key&gt; (migrating the root's world files for the
     * first multiplayer server) and, when the key changed after the first world, reloads every world store. Never throws.
     */
    private boolean keyPending;
    private int keyWait;
    /** review 2: ticks a join waits for the world's key before it falls back to worlds/unknown (5 s). */
    static final int KEY_WAIT_TICKS = 100; // structural

    /** False while the key is not known yet (the caller tries again next tick). */
    private boolean enterWorld(Minecraft mc, BotFiles f, boolean first) {
        try {
            boolean mp = !mc.hasSingleplayerServer();
            String key = keyOf(mc);
            if (key == null && ++keyWait < KEY_WAIT_TICKS) {
                if (keyWait == 1) LOG.info("[entropybot] world: the world's key isn't known yet; waiting up to {} ticks", KEY_WAIT_TICKS);
                return false;
            }
            if (key == null) {
                key = "unknown";
                LOG.error("[entropybot] world: NO world key (singleplayer={}, server={}); world files go to worlds/unknown",
                        !mp, mc.getCurrentServer() == null ? "none" : "set");
            }
            if (!first && key.equals(worldKey)) {
                LOG.info("[entropybot] world: back in {} (same folder)", key);
                return true;
            }
            String old = worldKey;
            if (!first) flushWorld();
            if (!first) io.github.mojolowjo.entropybot.commands.PaperPlan.INSTANCE.reset("world change");
            for (String l : io.github.mojolowjo.entropybot.io.WorldState.enter(f.root(), key, mp)) LOG.info("[entropybot] world: {}", l);
            f.setWorld(f.root().resolve(io.github.mojolowjo.entropybot.io.WorldState.WORLDS).resolve(key));
            worldKey = key;
            BotFiles.writeAtomicAnywhere(f.root().resolve(io.github.mojolowjo.entropybot.io.WorldState.POINTER),
                    io.github.mojolowjo.entropybot.io.WorldState.pointerJson(key, mp));
            LOG.info("[entropybot] world: re-rooted the world files {} -> worlds/{}", old == null ? "(start)" : "worlds/" + old, key);
            if (!first) reloadWorld(f);
        } catch (Throwable t) {
            LOG.error("[entropybot] world: re-root FAILED ({}); world files stay in {}", t.toString(), f.worldRoot());
            events.push("job", "world files: re-root failed: " + t, null);
        }
        return true;
    }

    /** 0.31.0 (c): everything world-bound written to the old folder before it changes. */
    private void flushWorld() {
        knowledge.flush();
        pois.flushIfDue(Long.MAX_VALUE);
        mineNotes.flush();
        commands.flushWorld();
        io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.save(true);
        io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.save(true);
        if (terrain != null) terrain.flushAll();
    }

    /** 0.31.0 (c): every world store loaded again from the new folder. */
    private void reloadWorld(BotFiles f) {
        LOG.info("[entropybot] world: knowledge: {}", knowledge.load(f));
        LOG.info("[entropybot] world: points of interest: {}", pois.load(f));
        LOG.info("[entropybot] world: mine notes: {}", mineNotes.load(f, null));
        io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.load(f.worldRoot());
        io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.load(f.worldRoot());
        LOG.info("[entropybot] world: {}; {}", io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.fileNote(),
                io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.fileNote());
        terrain = new io.github.mojolowjo.entropybot.map.TerrainMap(f.worldRoot().resolve("map"));
        io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.worldChanged();
        // job-refusal-fact (review): the guard's refused-break counts belong to the old world; its unsaid counts are said here
        String unsaid = io.github.mojolowjo.entropybot.guard.RefusedBreaks.INSTANCE.clear();
        if (unsaid != null) LOG.info("[entropybot] world: before the change, {}", unsaid);
        LOG.info("[entropybot] world: commands: {}", commands.reloadWorld(f));
    }

    /** C2: writes entropybot/stock.json (see {@link io.github.mojolowjo.entropybot.storage.Stock}) on change, at most every 5 s. */
    private final io.github.mojolowjo.entropybot.storage.Stock.Writer stockWriter = new io.github.mojolowjo.entropybot.storage.Stock.Writer(5000);
    private int stockErrors;

    private void writeStock() {
        try {
            if (files == null) return;
            net.minecraft.client.player.LocalPlayer p = Minecraft.getInstance().player;
            if (p == null) return;
            String inv = null;
            java.nio.file.Path f = files.root().resolve("owner-inv.json");
            if (java.nio.file.Files.exists(f)) inv = java.nio.file.Files.readString(f, java.nio.charset.StandardCharsets.UTF_8);
            io.github.mojolowjo.entropybot.storage.Stock s = io.github.mojolowjo.entropybot.storage.Stock.build(
                    io.github.mojolowjo.entropybot.gui.Gui.inventory(p), knowledge.chests(), knowledge.places(), knowledge.rs(), inv, System.currentTimeMillis());
            String json = stockWriter.due(s, System.currentTimeMillis());
            if (json == null) return;
            String r = files.writeJson("stock.json", json);
            if (!r.startsWith("ok")) {
                stockWriter.failed();
                if (stockErrors++ < 5) LOG.warn("[entropybot] stock.json: {}", r);
            }
        } catch (java.io.IOException | RuntimeException e) {
            if (stockErrors++ < 5) LOG.warn("[entropybot] stock.json: {}", e.toString());
        }
    }

    public long tick() { return tick; }

    /** Once per client tick, from the mod's event listener. Never lets an exception out. */
    public void onClientTick() {
        try {
            tick++;
            io.github.mojolowjo.entropybot.aa.brain.GameClock.tick();     // test tooling: the game-play clock (clock.gameTicks)
            io.github.mojolowjo.entropybot.baritone.ClockSettings.tick();     // test tooling: Baritone's answer waits at a raised client rate
            events.setTick(tick);
            guard.core.tick(tick);
            io.github.mojolowjo.entropybot.commands.LoadProbe.lap("guard");     // job-tick3: the guard+commands section's laps
            Minecraft mc = Minecraft.getInstance();
            reconnect.tick(tick);                         // B6: also outside a world
            io.github.mojolowjo.entropybot.commands.LoadProbe.lap("reconnect");
            commands.tick(tick);                          // B7a: state.json says "not in a world" too
            boolean lp = io.github.mojolowjo.entropybot.commands.LoadProbe.active;    // 0.39.z56 item 3: the slow tick's sections (a field read when off)
            if (lp) io.github.mojolowjo.entropybot.commands.LoadProbe.mark(0);
            if (mc.level == null) {
                if (inWorld && terrain != null) terrain.flushAll();
                if (inWorld && ready) mineNotes.flush();      // S1: the miner's notes are written when leaving the world
                if (inWorld) io.github.mojolowjo.entropybot.engine.WatchCamera.INSTANCE.leftWorld();     // camera v1/v2: the old view and cap back
                if (inWorld) io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.leftWorld();   // camera v2: known air saved
                if (inWorld) io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.leftWorld();  // watch seen: seen faces saved
                if (inWorld) io.github.mojolowjo.entropybot.watchview.SkyScanner.INSTANCE.leftWorld();   // 0.17.1: the surface scan forgotten
                if (inWorld) io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.leftWorld();         // 0.28.0: summaries written, all stale
                if (inWorld) io.github.mojolowjo.entropybot.surface.SurfaceExport.INSTANCE.leftWorld();   // 0.19.3: the surface export's files wiped
                if (inWorld) io.github.mojolowjo.entropybot.aa.moves.JobHands.leftWorld();      // backbone step 3 review 4
                if (inWorld) io.github.mojolowjo.entropybot.commands.PaperPlan.INSTANCE.reset("left the world");     // review 3         // 0.23.3: edge penalties saved
                inWorld = false;
                return;
            }
            boolean joined = !inWorld;
            inWorld = true;
            if (joined) { keyPending = true; keyWait = 0; }
            if (keyPending && ready) {                                   // 0.31.0 (c): another world: re-root and reload
                if (!enterWorld(mc, files, false)) return;               // review 2: the key isn't known yet, next tick
                keyPending = false;
            }
            if (!ready) {
                files = new BotFiles(mc.gameDirectory.toPath().resolve(MODID));
                if (!enterWorld(mc, files, true)) return;
                keyPending = false;
                LOG.info("[entropybot] knowledge: {}", knowledge.load(files));
                LOG.info("[entropybot] points of interest: {}", pois.load(files));
                LOG.info("[entropybot] mine notes: {}", mineNotes.load(files, new BotFiles(mc.gameDirectory.toPath().resolve("kubejs/bridge"))));
                // S1: and when the game quits from inside a world (no tick runs after that)
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try { mineNotes.flush(); } catch (Throwable caught) { Quiet.warn("Core.onClientTick failed, carrying on with the fallback", caught); }
                    try { io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.save(true); } catch (Throwable caught) { Quiet.warn("Core.onClientTick failed, carrying on with the fallback", caught); }
                    try { io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.save(true); } catch (Throwable caught) { Quiet.warn("Core.onClientTick failed, carrying on with the fallback", caught); }
                }, "entropybot-mine-notes"));
                io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.load(files.worldRoot());
                LOG.info("[entropybot] watch tunnel: {}", io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.fileNote());
                io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.load(files.worldRoot());
                LOG.info("[entropybot] watch seen: {}", io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.fileNote());
                LOG.info("[entropybot] commands: {}", commands.init(mc, files));
                terrain = new io.github.mojolowjo.entropybot.map.TerrainMap(files.worldRoot().resolve("map"));
                recorder = new io.github.mojolowjo.entropybot.recorder.FlightRecorder(files.root().resolve("recorder"), events);   // B7e E5
                ready = true;
                LOG.info("[entropybot] {} ready: guard {}; mixins: click={} place={} astar={} watch={} camerapos={} restorehook={} (target present={}); folder {}",
                        version(), guard.core.mode().name().toLowerCase(),
                        MixinFlags.clickApplied, MixinFlags.placeApplied, MixinFlags.astarApplied, MixinFlags.watchApplied, MixinFlags.cameraPosApplied,
                        MixinFlags.restoreApplied, MixinFlags.astarTargetPresent, files.root());
                LOG.info("[entropybot] rules: {} (the cost hook is installed once Baritone is hooked; see its own line, check, fence rules)",
                        io.github.mojolowjo.entropybot.guard.PolicyRuntime.LIVE ? "phase 1 (travel live)" : "phase 0 (shadow mode)");
                events.push("job", "mod ready " + version(), null);
            }
            if (!baritone.hooked() && tick % 20 == 0) baritone.tryHook(events, engine);
            if (baritone.hooked() && !advisorInstalled) {                               // mining plan phase 1: the cost hook, once
                advisorInstalled = true;
                io.github.mojolowjo.entropybot.baritone.CostAdvisorHook.install();
            }
            boolean ownerDrives = io.github.mojolowjo.entropybot.screen.DriveRuntime.INSTANCE.on();     // 0.39.z24: I drive pauses reflexes and window care
            boolean navDrives = io.github.mojolowjo.entropybot.nav.drive.DriveLive.INSTANCE.driving();   // steering plan (m0j 2026-11-27): reflexes off while aa nav go drives
            if (navDrives != navDroveLast) {
                if (io.github.mojolowjo.entropybot.engine.Reflexes.on())       // job-noreflex: with reflexes.on 0 they stay off, so no "back on"
                    LOG.info("[entropybot] reflexes {} (aa nav go {})", navDrives ? "OFF" : "back on", navDrives ? "drives" : "ended");
                navDroveLast = navDrives;
            }
            if (!ownerDrives && !navDrives) try (var ds = io.github.mojolowjo.entropybot.aa.door.Door.scope(io.github.mojolowjo.entropybot.aa.door.Driver.REFLEX)) { reflexes.tick(tick); }     // AA_CLEANUP 2
            if (lp) io.github.mojolowjo.entropybot.commands.LoadProbe.mark(1);
            io.github.mojolowjo.entropybot.commands.TrailRuntime.tick(tick);   // D4: the trail home is recorded from the feet; never throws
            io.github.mojolowjo.entropybot.commands.WalkProbe.tick(tick);      // 0.39.z54 B: one probe line a tick while a walk step runs (debug.walkProbe 1); never throws
            io.github.mojolowjo.entropybot.commands.StepProbe.tick(tick);      // 0.39.z56 item 1: phase / still lines while any step runs (debug.stepProbe 1); never throws
            io.github.mojolowjo.entropybot.commands.ToolProbe.tick(tick);      // 0.39.z77 hotbar: the tool in hand per break stage (debug.toolProbe 1); never throws
            knowledge.flushIfDue(tick);
            if (tick % 20 == 0) writeStock();                                  // C2: stock.json for the dashboard
            // package H: what the caps dropped, in the log
            String pruned = knowledge.takePruneNote();
            if (pruned != null) LOG.info("[entropybot] knowledge: {}", pruned);
            if (lp) io.github.mojolowjo.entropybot.commands.LoadProbe.mark(2);
            io.github.mojolowjo.entropybot.sense.ChunkPass.INSTANCE.tick(tick);      // 0.28.0: the one chunk pass (POIs, map, ore index; never throws)
            if (lp) io.github.mojolowjo.entropybot.commands.LoadProbe.mark(3);
            try { recorder.tick(tick); } catch (RuntimeException e) { if (errors++ <= 5) LOG.warn("[entropybot] recorder: {}", e.toString()); }
            if (lp) io.github.mojolowjo.entropybot.commands.LoadProbe.mark(4);
            if (terrain != null) {
                terrain.tick(tick);
                if (tick % 12000 == 0) LOG.info("[entropybot] {}", terrain.status());
            }
            pois.flushIfDue(tick);
            mineNotes.flushIfDue(tick);
            pruned = mineNotes.takePruneNote();
            if (pruned != null) LOG.info("[entropybot] mine notes: {}", pruned);
            pruned = mineNotes.takeWriteError();
            if (pruned != null) LOG.warn("[entropybot] mine notes: couldn't write {}", pruned);
            if (baritone.hooked() && tick % 20 == 0) {
                List<String> turned = baritone.enforceSettings();
                if (!turned.isEmpty()) {
                    LOG.warn("[entropybot] Baritone settings drifted, turned off again: {}", turned);
                    events.push("job", "settings turned off again: " + String.join(", ", turned), null);
                }
            }
            io.github.mojolowjo.entropybot.baritone.SafetyNet.INSTANCE.tick(tick);
            io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.tick(mc, guard.core);     // mining plan: the rule snapshot (never throws)
            try { io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.setCurrentJob(commands.jobs.running() ? commands.jobs.job.id : -1); } catch (Throwable caught) { Quiet.warn("Core.onClientTick failed, carrying on with the fallback", caught); }
            if (tick % 100 == 50) io.github.mojolowjo.entropybot.commands.Clearing.fallWatch(commands.jobs.running());     // 0.31.1 review 1
            if (!ownerDrives) io.github.mojolowjo.entropybot.engine.WindowCare.INSTANCE.tick(tick,commands.jobs.running(), reflexes.hold());
            io.github.mojolowjo.entropybot.engine.WatchCamera.INSTANCE.tick();
            io.github.mojolowjo.entropybot.watchview.TunnelView.INSTANCE.tick(tick);      // camera v2: known air (never throws)
            io.github.mojolowjo.entropybot.watchview.SeenSampler.INSTANCE.tick(tick);     // watch seen: the visible-faces sampler (never throws)
            io.github.mojolowjo.entropybot.watchview.SkyScanner.INSTANCE.tick(tick);      // 0.17.1: the tunnel view's surface scan (never throws)
            io.github.mojolowjo.entropybot.surface.SurfaceExport.INSTANCE.tick();      // 0.19.3: the surface export for the dashboard (never throws)
            if (tick % 10 == 4) io.github.mojolowjo.entropybot.commands.PaperPlan.INSTANCE.tick();        // 0.32.3: plan go ends -> settings back
        } catch (Throwable t) {
            errors++;
            if (errors <= 5 || errors % 1200 == 0) LOG.error("[entropybot] tick error #{}: {}", errors, t.toString());
        }
    }

    private boolean advisorInstalled;
    private boolean navDroveLast;                                                // steering plan: the reflexes-off line once per change

    public JsonArray features() {
        JsonArray a = new JsonArray();
        String hook = io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.hook();
        if (!"none".equals(hook)) a.add("policy:" + hook);
        a.add("files");
        if (baritone.hooked()) a.add("events");
        a.add("guard:" + guard.core.mode().name().toLowerCase());
        if (MixinFlags.clickApplied) a.add("guard:click");
        if (MixinFlags.watchApplied) a.add("camera:watch");
        if (MixinFlags.cameraPosApplied) a.add("camera:tunnel");
        if (MixinFlags.placeApplied) a.add("guard:place");
        if (MixinFlags.astarApplied) a.add("guard:astar");
        if (MixinFlags.farmlandApplied) a.add("baritone:farmland");
        if (MixinFlags.restoreApplied) a.add("restore");
        if (ready) a.add("reflexes");
        if (ready) a.add("knowledge");
        if (ready) a.add("poi");
        if (ready) a.add("cave");
        a.add("reconnect");
        if (ready) a.add("safetynet");
        if (ready && recorder.enabled()) a.add("recorder");
        if (commands.ready()) a.add("commands");
        if (commands.ready()) a.add("jobs:walk");
        if (commands.ready()) a.add("jobs:storage");
        if (commands.ready()) a.add("hotbar");        // package B: the layout keeper
        if (commands.ready()) a.add("furnaces");
        if (commands.ready()) a.add("mystical");     // package E: infuse, upgrade, crystal batching     // package D: remembered furnace jobs, smelt mode, the planner fixes
        if (commands.fastRunning()) a.add("fast");          // package G: the 127.0.0.1 fast channel is up
        if (terrain != null) a.add("terrain");
        if (baritone.engineRegistered() && !engine.disabled()) a.add("engine");
        if (baritone.hooked()) a.add("settings:fixed");
        try { if (baritone.hooked() && io.github.mojolowjo.entropybot.commands.BuilderDig.checkLine().equals("builder: ok")) a.add("builder"); } catch (Throwable caught) { Quiet.warn("Core.features failed, carrying on with the fallback", caught); }
        return a;
    }

    public JsonObject guardStatus() {
        JsonObject o = guard.core.status(MixinFlags.astarApplied, MixinFlags.clickApplied && MixinFlags.placeApplied);
        o.addProperty("costHook", io.github.mojolowjo.entropybot.guard.PolicyRuntime.INSTANCE.hook());
        o.addProperty("baritoneHooked", baritone.hooked());
        if (baritone.lastError() != null) o.addProperty("baritoneError", baritone.lastError());
        return o;
    }
}
