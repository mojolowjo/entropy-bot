package io.github.mojolowjo.entropybot.commands;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import io.github.mojolowjo.entropybot.Quiet;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.Core;
import io.github.mojolowjo.entropybot.camp.JunkRules;
import io.github.mojolowjo.entropybot.camp.LightGrid;
import io.github.mojolowjo.entropybot.guard.Guard;
import io.github.mojolowjo.entropybot.guard.GuardCore;
import io.github.mojolowjo.entropybot.gui.Gui;
import io.github.mojolowjo.entropybot.gui.McMenu;
import io.github.mojolowjo.entropybot.storage.StorageRules;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * C4 + C5 (0.20.1, branch comp-c4): the game side of {@code house}, {@code light} and {@code junk} (the list AA's bag
 * options read; no timer drops anything by itself). The rules are pure in
 * {@code camp.*} (JUnit); this class reads the world and the bag and starts chains or Seq jobs made of steps that
 * already exist (chop, craft, place, dig, gather, deposit, get), so every step reports on its own and a failed one
 * says what is missing.
 *
 * <p>Loader notes (docs/PLANNING.md): block lookups use vanilla {@code ClientLevel.getBlockState / getFluidState}; the
 * junk drop is a THROW click in the player's own inventory menu ({@link McMenu}, vanilla {@code MultiPlayerGameMode});
 * nothing here is NeoForge-specific, so a Fabric port only swaps the event wiring in Commands.
 */
final class CampCommands {
    private static final Logger LOG = LogUtils.getLogger();
    private final Commands c;

    CampCommands(Commands c) { this.c = c; }

    private JsonObject brain() { return c.brainData(); }

    /** A block whose id contains the word inside the area box's walls (x1+1..x2-1, y1+1..y2-1, z1+1..z2-1). */
    static boolean insideHas(ClientLevel lv, int[] b, String word) {
        int x1 = Math.min(b[0], b[3]) + 1, x2 = Math.max(b[0], b[3]) - 1, y1 = Math.min(b[1], b[4]) + 1, y2 = Math.max(b[1], b[4]) - 1;
        int z1 = Math.min(b[2], b[5]) + 1, z2 = Math.max(b[2], b[5]) - 1;
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int x = x1; x <= x2; x++) for (int y = y1; y <= y2; y++) for (int z = z1; z <= z2; z++) {
            m.set(x, y, z);
            // 0.30.2: Visual Workbench's table is visualworkbench:minecraft/crafting_table: match the id's last part
            if (lv.isLoaded(m) && io.github.mojolowjo.entropybot.camp.StationBlocks.isStation(
                    net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(lv.getBlockState(m).getBlock()).toString(), word)) return true;
        }
        return false;
    }

    /** A block whose id contains the word within campCommands.near blocks (a few levels up and down). */
    static boolean near(ClientLevel lv, int[] c, String word) {
        int r = Tuning.i("campCommands.near");
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -r; dx <= r; dx++) for (int dy = -3; dy <= 3; dy++) for (int dz = -r; dz <= r; dz++) {
            m.set(c[0] + dx, c[1] + dy, c[2] + dz);
            String id = lv.getBlockState(m).getBlock().getDescriptionId();
            if (id.endsWith("." + word) || id.endsWith("_" + word) && !id.contains("ender_chest")) return true;
        }
        return false;
    }

    /** The cell can take a block: air (or grass), no fluid, a solid full block under it. */
    static boolean placeable(ClientLevel lv, BlockPos b) {
        BlockState st = lv.getBlockState(b);
        return st.canBeReplaced() && lv.getFluidState(b).isEmpty() && lv.getBlockState(b.below()).isCollisionShapeFullBlock(lv, b.below())
                && lv.getFluidState(b.below()).isEmpty();
    }

    /** Free cells 2 away from the bot (feet level), on the side away from dir, nearest the bot's back first. */
    static List<int[]> freeRing(ClientLevel lv, int[] f, int[] dir) {
        // 0.24.3: rings 1-3 (a 3x3 pit has only ring 1), air above each, dir's side last (FreeSpots)
        return io.github.mojolowjo.entropybot.camp.FreeSpots.find(f, dir, c -> placeable(lv, new BlockPos(c[0], c[1], c[2])),
                c -> lv.getBlockState(new BlockPos(c[0], c[1] + 1, c[2])).canBeReplaced());
    }

    /** 0.24.3: leaves or a plant (not a block entity, not a built block) on solid ground: clearing it makes a free spot. */
    static boolean clearable(ClientLevel lv, int[] c) {
        BlockPos b = new BlockPos(c[0], c[1], c[2]);
        BlockState st = lv.getBlockState(b);
        if (st.isAir() || st.hasBlockEntity() || !lv.getFluidState(b).isEmpty()) return false;
        String id = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
        boolean soft = id.endsWith("_leaves") || id.contains("bush") || id.contains("fern") || id.contains("grass") && !id.equals("grass_block")
                || id.contains("flower") || id.contains("sapling") || id.contains("vine") || st.canBeReplaced();
        return soft && lv.getBlockState(b.below()).isCollisionShapeFullBlock(lv, b.below())
                && lv.getBlockState(b.above()).getCollisionShape(lv, b.above()).isEmpty() | lv.getBlockState(b.above()).getBlock().getDescriptionId().endsWith("_leaves");
    }

    /** 0.24.3: the nearest spot within 16 blocks with 3 free cells around it (a walkable cell on solid ground), or null. */
    static int[] flatSpotNear(ClientLevel lv, int[] f, int[] dir) {
        int[] best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -16; dx <= 16; dx += 2) for (int dz = -16; dz <= 16; dz += 2) for (int dy = -3; dy <= 3; dy++) {
            int[] c = {f[0] + dx, f[1] + dy, f[2] + dz};
            BlockPos b = new BlockPos(c[0], c[1], c[2]);
            if (!placeable(lv, b) || !lv.getBlockState(b.above()).canBeReplaced()) continue;
            double d = dx * dx + dz * dz + dy * dy;
            if (d >= bestD || freeRing(lv, c, dir).size() < 3) continue;
            best = c;
            bestD = d;
        }
        return best;
    }

    // ---------------------------------------------------------------- light

    Chains.Reply light(LocalPlayer p, String rest, String from, boolean internal, String raw, JobRequests.Listener l) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lv = mc.level;
        int[] me = Jobs.here(p);
        int[] box = LightGrid.parse(rest, new int[]{me[0], me[2]});
        if (box == null) return Chains.Reply.now(LightGrid.USAGE);
        String dim = Guard.dimOf(lv);
        List<int[]> spots = new ArrayList<>();
        int water = 0, air = 0, refused = 0, lit = 0;
        for (int[] s : LightGrid.spots(box[0], box[1], box[2], box[3])) {
            if (!c.workAllowed(dim, s[0], s[1])) {
                refused++;
                continue;
            }
            int[] g = ground(lv, s[0], me[1], s[1]);
            if (g == null) {
                air++;
                continue;
            }
            if (g[1] == Integer.MIN_VALUE) {
                water++;
                continue;
            }
            if (lv.getBlockState(new BlockPos(g[0], g[1], g[2])).getBlock().getDescriptionId().contains("torch")) {
                lit++;
                continue;
            }
            spots.add(g);
        }
        List<String> why = new ArrayList<>();
        if (water > 0) why.add(water + " water");
        if (air > 0) why.add(air + " no ground");
        if (refused > 0) why.add(refused + " refused by a keep-out / no-break area");
        if (lit > 0) why.add(lit + " lit already");
        int skipped = water + air + refused + lit;
        if (spots.isEmpty()) return Chains.Reply.now("ok: " + LightGrid.report(0, skipped, String.join(", ", why)));
        Map<String, Integer> bag = Gui.inventory(p);
        int have = bag.getOrDefault("minecraft:torch", 0);
        // 0.23.1: short of torches (in a chain too: camp here): fetch them, else craft them from coal/charcoal, else from logs
        // (charcoal at a furnace near me, the craft planner smelts it), else light with what I have and say what's missing
        List<Seq.Step> before = new ArrayList<>();
        String supplyNote = null;
        if (have < spots.size()) {
            if (c.jobs.running() && !c.jobs.walking()) return Chains.Reply.now("busy: " + c.jobs.job.status + " (pm \"stop\" first)");
            int stored = 0, fuel = bag.getOrDefault("minecraft:coal", 0) + bag.getOrDefault("minecraft:charcoal", 0), logs = 0;
            for (Map.Entry<String, Integer> e : bag.entrySet()) if (Gui.isLogItem(e.getKey())) logs += e.getValue();
            List<Crafting.Source> src = c.crafting.storageSources(p);
            for (Crafting.Source s : src) {
                stored += s.items().getOrDefault("minecraft:torch", 0);
                fuel += s.items().getOrDefault("minecraft:coal", 0) + s.items().getOrDefault("minecraft:charcoal", 0);
                for (Map.Entry<String, Integer> e : s.items().entrySet()) if (Gui.isLogItem(e.getKey())) logs += e.getValue();
            }
            LightGrid.Supply sup = LightGrid.supply(have, spots.size(), stored, fuel, logs, near(lv, me, "furnace"));
            LOG.info("[entropybot] light: {} torches for {} spots: {} ({} stored, {} coal/charcoal, {} logs)", have, spots.size(), sup.source(), stored, fuel, logs);
            switch (sup.source()) {
                case FETCH -> {
                    Map<String, Integer> need = new LinkedHashMap<>();
                    need.put("minecraft:torch", sup.count());
                    before.addAll(Crafting.takeTrips(src, need).steps());
                }
                case CRAFT -> {
                    Crafting.Prepared pr = c.crafting.prepareCraft(p, "minecraft:torch " + sup.count(), null);
                    if (pr.err() != null) {
                        supplyNote = "couldn't make torches (" + pr.err().replaceFirst("^error: ", "") + ")";
                    } else {
                        for (Seq.Step a : pr.steps()) a.direct = false;
                        before.addAll(pr.steps());
                        have += sup.count();
                    }
                }
                case PARTIAL -> supplyNote = sup.text();
                case NONE -> { return Chains.Reply.now(sup.text()); }
                default -> { }
            }
            if (sup.source() == LightGrid.Source.FETCH) have += sup.count();
        }
        if (have < spots.size()) {
            why.add((spots.size() - have) + " no torches left" + (supplyNote != null ? ": " + supplyNote : ""));
            skipped += spots.size() - have;
            spots = spots.subList(0, have);
        }
        if (spots.isEmpty()) return Chains.Reply.now(Hints.next("error: I have no torches" + (supplyNote != null ? " - " + supplyNote : ""), "craft torch 16 (coal or charcoal + sticks), then light " + rest.trim()));
        if (c.jobs.running() && !c.jobs.walking()) return Chains.Reply.now("busy: " + c.jobs.job.status + " (pm \"stop\" first)");
        c.jobs.replaceWalk();
        // nearest first, then each next one nearest the last (a short walk)
        List<int[]> order = new ArrayList<>();
        int[] at = me;
        List<int[]> left = new ArrayList<>(spots);
        while (!left.isEmpty()) {
            int bi = 0;
            for (int i = 1; i < left.size(); i++) if (Jobs.distSq(left.get(i), at) < Jobs.distSq(left.get(bi), at)) bi = i;
            at = left.remove(bi);
            order.add(at);
        }
        List<Seq.Step> steps = new ArrayList<>(before);
        for (int[] s : order) steps.add(Clearing.placeStep(s, "minecraft:torch", true));
        Seq.Step note = new Seq.Step("lightnote");
        note.items = new LinkedHashMap<>();
        note.n = skipped;
        note.why = String.join(", ", why);
        note.text = encode(order);
        steps.add(note);
        String r = c.jobs.startSeq(new Seq(c.jobs, c.storage, "lighting " + order.size() + " spots", steps, "fail"), "fail");
        return new Chains.Reply(r, c.jobs.attach("pm", from, raw, r, l));
    }

    /** The cell above the ground at x z near y (the top solid block in y+6 .. y-10 with air above); null: none; y MIN_VALUE: water. */
    static int[] ground(ClientLevel lv, int x, int y, int z) {
        for (int yy = y + 6; yy >= y - 10; yy--) {
            BlockPos b = new BlockPos(x, yy, z);
            if (!lv.getFluidState(b).isEmpty()) return new int[]{x, Integer.MIN_VALUE, z};
            BlockState below = lv.getBlockState(b.below());
            if (lv.getBlockState(b).getBlock().getDescriptionId().contains("torch")) return new int[]{x, yy, z};     // lit already (the caller says so)
            // 0.23.1: the cell above a torch is air over a non-full block: that spot is lit, not "no ground" (live: 22 of 25)
            if (below.getBlock().getDescriptionId().contains("torch")) return new int[]{x, yy - 1, z};
            if (lv.getBlockState(b).canBeReplaced() && !below.isAir()) {
                if (!lv.getFluidState(b.below()).isEmpty()) return new int[]{x, Integer.MIN_VALUE, z};
                if (below.isCollisionShapeFullBlock(lv, b.below())) return new int[]{x, yy, z};
                return null;
            }
        }
        return null;
    }

    static String encode(List<int[]> ps) {
        StringBuilder sb = new StringBuilder();
        for (int[] q : ps) sb.append(q[0]).append(',').append(q[1]).append(',').append(q[2]).append(';');
        return sb.toString();
    }

    /** The light job's last step: counts the torches that stand at the spots now, the end line in the note. */
    static String lightNote(Seq s, Seq.Step st) {
        ClientLevel lv = Minecraft.getInstance().level;
        int placed = 0, missed = 0;
        for (String q : st.text.split(";")) {
            if (q.isEmpty()) continue;
            String[] v = q.split(",");
            BlockPos b = new BlockPos(Integer.parseInt(v[0]), Integer.parseInt(v[1]), Integer.parseInt(v[2]));
            if (lv.getBlockState(b).getBlock().getDescriptionId().contains("torch")) placed++;
            else missed++;
        }
        String why = st.why == null ? "" : st.why;
        if (missed > 0) why = (why.isEmpty() ? "" : why + ", ") + missed + " couldn't be placed (nowhere to stand within reach, or the guard refused)";
        s.note = LightGrid.report(placed, (st.n == null ? 0 : st.n) + missed, why);
        return "next";
    }

    // ---------------------------------------------------------------- junk

    Set<String> junkList() {
        JsonObject b = brain();
        if (!b.has("junk") || !b.get("junk").isJsonArray()) return new LinkedHashSet<>();
        Set<String> out = new LinkedHashSet<>();
        for (JsonElement e : b.getAsJsonArray("junk")) out.add(e.getAsString());
        return out;
    }

    String junkMode() {
        JsonObject b = brain();
        return b.has("junkMode") ? b.get("junkMode").getAsString() : "drop";
    }

    private void saveJunk(Set<String> s) {
        JsonArray a = new JsonArray();
        s.forEach(a::add);
        brain().add("junk", a);
        c.saved();
    }

    String junk(String rest) {
        List<String> w = Texts.words(rest == null ? "" : rest.toLowerCase());
        if (w.isEmpty() || w.get(0).equals("list")) return JunkRules.listText(junkList(), junkMode());
        String op = w.get(0);
        List<String> ids = w.subList(1, w.size());
        switch (op) {
            case "add" -> {
                if (ids.isEmpty()) return JunkRules.USAGE;
                List<String> refused = new ArrayList<>();
                saveJunk(JunkRules.add(junkList(), ids, refused));
                return (refused.isEmpty() ? "ok: " : "ok (never junk, left out: " + String.join(", ", refused) + "): ") + JunkRules.listText(junkList(), junkMode());
            }
            case "remove" -> {
                if (ids.isEmpty()) return JunkRules.USAGE;
                saveJunk(JunkRules.remove(junkList(), ids));
                return "ok: " + JunkRules.listText(junkList(), junkMode());
            }
            case "default" -> {
                saveJunk(new LinkedHashSet<>());
                return "ok: " + JunkRules.listText(junkList(), junkMode());
            }
            case "mode" -> {
                if (ids.size() != 1 || !ids.get(0).matches("^(drop|chest)$")) return JunkRules.USAGE;
                brain().addProperty("junkMode", ids.get(0));
                c.saved();
                String warn = ids.get(0).equals("chest") && !Core.INSTANCE.knowledge.places().containsKey("junk")
                        ? " - no chest is marked junk yet: next: mark junk (standing at it), then scan base" : "";
                return "ok: " + JunkRules.listText(junkList(), junkMode()) + warn;
            }
            default -> { return JunkRules.USAGE; }
        }
    }


    /** Junk mode chest: the junk items of a deposit go to the chest marked "junk" (its pos), or null. */
    int[] junkChest() {
        if (!"chest".equals(junkMode())) return null;
        JsonObject pl = Core.INSTANCE.knowledge.places().get("junk");
        return pl == null ? null : Jobs.pos(pl);
    }
}

