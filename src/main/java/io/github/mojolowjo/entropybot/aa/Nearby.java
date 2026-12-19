package io.github.mojolowjo.entropybot.aa;

import io.github.mojolowjo.entropybot.aa.NeedChain.Spot;
import io.github.mojolowjo.entropybot.aa.brain.ItemWorth;
import io.github.mojolowjo.entropybot.aa.brain.LootBook;
import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * simple-tools (0.39.w1): the one answer to "what is nearby". Baritone is asked first, through the same cached world scan its
 * mine process uses ({@code IWorldScanner.scanChunkRadius}); AA's own sightings are only the fallback when that scan finds
 * nothing. {@link NeedChain} reads this fact and no other.
 * <ul>
 * <li>{@link #log}: the nearest log block (any block the game tags as logs) that has leaves (any block tagged leaves) within
 *     {@code nearby.leafReach} blocks above or beside it, i.e. a tree and not a stack of logs in a build.</li>
 * <li>{@link #nearest}: live-facts (0.39.y3): the nearest of any block set (NeedChain's source of any item: {@link #sourceBlocks}
 *     from the game's loot data plus the item's own block); a block tagged logs only as a tree (the {@link #log} rule), an ore
 *     cell only under the fair-play rule ({@link Scan#fairOk}), the policy allowing; legit sources (0.39.z40): a block counts
 *     only with an exposed face ({@link #exposed}); a buried one is skipped and counted ({@link Source#buried}).</li>
 * </ul>
 * Note: Baritone's {@code scanChunkRadius} (FasterWorldScanner) reads the client's loaded chunk sections, not its cache;
 * exposure is read from the same loaded chunks ({@link Scan#open}).
 * Pure (JUnit: NearbyTest, NeedLiveFactsTest); the live {@link Scan} is {@code commands.NearbyLive}. Loader notes: Baritone API only.
 */
public final class Nearby {
    private Nearby() {}

    /** What Baritone's scan and the level answer. Lists need not be sorted. */
    public interface Scan {
        /** Log blocks (tagged logs) within {@code radius}, as {x, y, z}. */
        List<int[]> logs(int radius);
        /** Blocks of any of the ids within {@code radius}, as {x, y, z}. */
        List<int[]> find(Set<String> blocks, int radius);
        /** The game tags the block as logs. */
        boolean isLog(String block);
        /** S26: the game tags the block as an ore (c:ores): its spot is a cluster, mined whole. */
        default boolean isOre(String block) { return io.github.mojolowjo.entropybot.aa.brain.ItemWorth.hasTag(block, "c:ores"); }
        /** The fair-play rule at the cell: an ore cell counts only when seen (aa fair on); any other cell: true. */
        boolean fairOk(int x, int y, int z);
        /** A block tagged leaves within {@code reach} blocks beside or above the cell. */
        boolean leavesNear(int x, int y, int z, int reach);
        /** The policy lets me work at the cell. */
        boolean allowed(int x, int y, int z);
        /** The block id at the cell. */
        String blockAt(int x, int y, int z);
        /**
         * legit sources (0.39.z40): the cell lets sight through: it holds no collision (air, water, lava, a torch, grass:
         * Baritone's MineProcess.isNextToAir test, isTransparent, widened to every non-solid block as the owner ruled);
         * null: its chunk is not loaded. No default: a scan states it.
         */
        Boolean open(int x, int y, int z);
        /**
         * job-sight: the cell is air for the mine's sight (air, cave air, or a passable block with no fluid); null: not
         * loaded. Default: {@link #open} (a test scan states one answer for both).
         */
        default Boolean seeThrough(int x, int y, int z) { return open(x, y, z); }
        /** job-sight: the reason the sightings store marked the cell covered (Baritone's mine saw none there); null: not marked. */
        default String coveredMark(int x, int y, int z) { return null; }
        /**
         * jbf-1: the cell holds a fluid (the block state's fluid: water, lava, a mod's fluid, a waterlogged block); null: not
         * loaded or not known. Merge review 2026-11-23 (rule 4): no default by block ids - a scan that has the block states
         * says it (NearbyLive); one that has none answers not known, which is never "no fluid" said as a fact.
         */
        default Boolean fluidAt(int x, int y, int z) { return null; }
        /**
         * Review of w058-2 (rule 23 (2)): why the cut's hand would leave this log block out (the owner's logs kind:
         * ChopSet.leftOut, the hand's own test); null: it may be cut. The live scan (NearbyLive) states the owner's kind;
         * a scan that knows no kind leaves nothing out.
         */
        default String cutLeftOut(String block) { return null; }
        /** The most logs one chop takes as one tree (Baritone's chopComponentMax); unknown: no cap. */
        default int treeCap() { return Integer.MAX_VALUE; }  // structural: no cap known
        /** station-memory: the stations I placed myself (the ledger), any distance, loaded or not, as {x, y, z} with their block. */
        default List<Mine> own() {
            // the restore ledger's "built: station" entries through the OwnStations.placed hook (RestoreLive.load sets it;
            // unset: OwnStations logs it once per world)
            List<Mine> out = new ArrayList<>();
            for (var m : io.github.mojolowjo.entropybot.clear.OwnStations.placed()) out.add(new Mine(m.x(), m.y(), m.z(), m.block()));
            return out;
        }
        /**
         * station-stale (0.39.z18, rule 15): a station of mine in a loaded chunk holds another block now: its ledger record
         * goes (the OwnStations.forget hook) and the line is logged. Returns the line.
         */
        default String forgetOwn(Mine m, String now) {
            String line = forgotLine(m, now);
            String r = io.github.mojolowjo.entropybot.clear.OwnStations.forget(m.x(), m.y(), m.z(), "the block there is " + now + " now");
            io.github.mojolowjo.entropybot.Quiet.line(line + " (" + r + ")");
            return line;
        }
        /**
         * STRUCTURE_BLOCKS (RULES 16): may the station at the cell be used ({@code BreakPolicy.stationUse} over the owner's
         * areas): refused = no option (a wild one), allowed with the use-stations rule = ranked first. The live scan
         * (NearbyLive) states the guard's policy and its dimension. No default that allows (0.39.z26 fix 4): a scan with no
         * policy refuses every station with the reason "no policy"; a scan never decides the rule itself.
         */
        default io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict stationUse(int x, int y, int z, boolean mine) { return stationUse(x, y, z, mine, false); }
        /** Run HQ: the same with {@code ownerMain} - the owner's marked main (aa deposit x y z, aa station main) is his own say on the block. */
        default io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict stationUse(int x, int y, int z, boolean mine, boolean ownerMain) {
            io.github.mojolowjo.entropybot.guard.Policy p = stationPolicy();
            if (p == null) return new io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict(false, Double.POSITIVE_INFINITY, "no policy", false,
                    io.github.mojolowjo.entropybot.guard.BreakPolicy.Kind.STATION.word, io.github.mojolowjo.entropybot.guard.BreakPolicy.Kind.STATION);
            return io.github.mojolowjo.entropybot.guard.BreakPolicy.stationUse(p, stationDim(), x, y, z, mine, ownerMain);
        }
        /**
         * 0.39.z60 item 2 (runs Q 02:29:32 and R 03:35:34: "collect 4 torch" - Baritone's mine on the world's wall_torch /
         * torch blocks 54 m away, 237 s, "Unable to find any path"; the scan's {@link #allowed} asks the keep-out / no-break
         * boxes only, so a placed torch - a structure block by StructureTable: crafted, never placed by world gen - counted as
         * a source): may the block at the cell be BROKEN as a source - RULES 16, {@code BreakPolicy.structure} over the cell's
         * structure fact (the one authority, as the click and the path cost ask it). Null: this scan does not ask (a test
         * fake: every block counts, as before); a refusal (BreakPolicy.STRUCTURE_OUTSIDE, not loaded yet) is no source.
         */
        default io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict sourceBreak(int x, int y, int z) { return null; }
        /** The owner's areas the station rule reads (the guard's policy); null: none known, every station refused. */
        default io.github.mojolowjo.entropybot.guard.Policy stationPolicy() { return null; }
        /** The dimension the scan looks in (the policy's areas are per dimension). */
        default String stationDim() { return null; }
        /** main-stations (0.39.z35): the owner's mains of this world (MainStations.current). */
        default MainStations mains() { return MainStations.now(); }
    }

    /**
     * One station lookup's answer (0.39.z26 fix 11: per lookup, returned to the caller, never a global last state): the
     * usable stations by price, the skipped ones ("x y z: why") and the price notes ("x y z: use-stations -30 s").
     */
    public record Lookup(List<Spot> spots, List<String> skipped, List<String> priced) {
        public Lookup { spots = List.copyOf(spots); skipped = List.copyOf(skipped); priced = List.copyOf(priced); }

        /** The lookup's notes: "stations skipped: ...", "stations priced: ...". */
        public List<String> notes() {
            List<String> out = new ArrayList<>();
            if (!skipped.isEmpty()) out.add("stations skipped: " + String.join("; ", skipped));
            if (!priced.isEmpty()) out.add("stations priced: " + String.join("; ", priced));
            return out;
        }
    }

    /** " | stations skipped: ... | stations priced: ..." of a lookup's notes, or "". */
    public static String notesLine(List<String> notes) {
        return notes == null || notes.isEmpty() ? "" : " | " + String.join(" | ", notes);
    }

    /** station-stale: "stations: forgot my crafting_table at x y z: the block there is &lt;id&gt; now". */
    public static String forgotLine(Mine m, String now) {
        return "stations: forgot my " + m.block().replaceFirst("^minecraft:", "") + " at " + m.x() + " " + m.y() + " " + m.z()
                + ": the block there is " + now + " now";
    }

    /** station-stale: how many of my stations of the set sit in unloaded chunks (kept, not verified). */
    public static int unverified(Scan s, Set<String> blocks) {
        int n = 0;
        if (s == null) return 0;
        for (Mine m : s.own()) if (m != null && m.block() != null && (blocks == null || blocks.contains(m.block())) && s.blockAt(m.x(), m.y(), m.z()) == null) n++;
        return n;
    }

    /**
     * station-note (0.39.z15): the line of one station lookup: "stations: N of mine, M scanned within R, nearest &lt;block&gt;
     * &lt;dist&gt; m at x y z", or "stations: none known". {@code spots} is {@link #stations}' answer; a spot is "mine" when
     * {@code own} has its cell with a block of the set.
     */
    public static String stationsLine(List<Spot> spots, List<Mine> own, Set<String> blocks, int scanR) {
        if (spots == null || spots.isEmpty()) return "stations: none known";
        Set<String> mine = new java.util.HashSet<>();
        if (own != null) for (Mine m : own) if (m != null && (blocks == null || blocks.contains(m.block()))) mine.add(key(m.x(), m.y(), m.z()));
        int n = 0;
        for (Spot s : spots) if (mine.contains(key(s.x(), s.y(), s.z()))) n++;
        Spot a = spots.get(0);
        String block = a.block() == null ? "?" : a.block().replaceFirst("^minecraft:", "");
        return "stations: " + n + " of mine, " + (spots.size() - n) + " scanned within " + scanR + ", nearest " + block + " "
                + Math.round(a.dist()) + " m at " + a.x() + " " + a.y() + " " + a.z() + (isMain(null, a, blocks) ? " (" + MAIN + ")" : "");
    }

    /**
     * station-race (0.39.z17, rule 15): the line of one lookup in each of its three states: "stations: item data not loaded
     * yet", "stations: none known", or the {@link #stationsLine(List, List, Set, int)} line of the known ones.
     */
    public static String stationsLine(StationFact f, List<Mine> own, Set<String> blocks, int scanR) {
        return switch (f) {
            case StationFact.NotLoaded n -> StationFact.NOT_LOADED_LINE + (NOT_LOADED.equals(n.why()) ? "" : " (" + n.why() + ")");
            case StationFact.None n -> "stations: none known" + (NONE_KNOWN.equals(n.why()) ? "" : " (" + n.why() + ")");
            case StationFact.Known k -> stationsLine(k.spots(), own, blocks, scanR) + notesLine(k.notes());
        };
    }

    public static final String NOT_LOADED = "item data not loaded yet", NONE_KNOWN = "none known";

    /**
     * station-race (0.39.z17, rule 15): the station fact of a kind from its block set: not loaded stays not loaded (no scan,
     * no ledger read on an unknown set), none stays none, a set is looked up ({@link #stations}) and an empty result is none.
     */
    public static StationFact stationFact(Scan s, int[] me, StationBlocks.Answer blocks) {
        return switch (blocks) {
            case StationBlocks.Answer.NotLoaded n -> new StationFact.NotLoaded(n.why());
            case StationBlocks.Answer.None n -> new StationFact.None(n.why());
            case StationBlocks.Answer.Of o -> {
                Lookup l = lookup(s, me, o.ids());
                yield l.spots().isEmpty() ? new StationFact.None(l.skipped().isEmpty() ? NONE_KNOWN : "every one known is refused: " + String.join("; ", l.skipped()))
                        : new StationFact.Known(l.spots(), l.notes());
            }
        };
    }

    /** station-memory: one of my placements as the ledger has it. */
    public record Mine(int x, int y, int z, String block) {}

    /**
     * station-memory (0.39.z14, owner 2026-10-22: "it should walk to the crafting table it placed and make it there"): every
     * known station of the block set, nearest first: my own placements (the ledger, at any distance; their recorded block)
     * and every block of the set Baritone's world scan finds. One list, no distance limit on what I placed: a known station is
     * dropped only when the bot arrives and finds it gone (the ledger record goes then), never for being far.
     */
    public static List<Spot> stations(Scan s, int[] me, Set<String> blocks) {
        return lookup(s, me, blocks).spots();
    }

    /**
     * The same, with STRUCTURE_BLOCKS' station rule ({@link Scan#stationUse}): a station the policy refuses (a wild one:
     * not placed by me, outside every area of the owner's) is no option and goes into the lookup's skipped notes as
     * "x y z: why"; a station in a use-stations area gets a price bonus ({@code nearby.useStationsS} seconds off its walk,
     * {@link Spot#bonusS}; the station option's cost in NeedChain takes it), then the cheapest walk first: a price, not a sort.
     */
    public static Lookup lookup(Scan s, int[] me, Set<String> blocks) {
        List<Spot> out = new ArrayList<>();
        List<String> skipped = new ArrayList<>(), priced = new ArrayList<>();
        if (s == null || me == null || blocks == null || blocks.isEmpty()) return new Lookup(out, skipped, priced);
        Set<String> seen = new java.util.HashSet<>(), first = new java.util.HashSet<>();
        for (Mine m : s.own()) {
            if (m == null || m.block() == null || !blocks.contains(m.block())) continue;
            int[] p = {m.x(), m.y(), m.z()};
            String now = s.blockAt(p[0], p[1], p[2]);          // null: the chunk is not loaded (kept, unverified)
            if (now != null && !now.equals(m.block())) {       // station-stale (0.39.z18): loaded and gone: dropped at lookup
                s.forgetOwn(m, now);
                continue;
            }
            if (!seen.add(key(p[0], p[1], p[2]))) continue;
            if (now != null) StationBook.now().seen(m.block(), p[0], p[1], p[2], true, StationBook.clock.getAsLong());   // D14: seen there now
            if (!usable(s, p, true, first, skipped)) continue;
            out.add(priced(s, new Spot(p[0], p[1], p[2], dist(p, me), m.block()), first, priced, blocks));
        }
        // main-stations (0.39.z35): a main of the set is known wherever it is, as my placements are (unloaded: kept, unverified)
        MainStations ms = s.mains();
        if (ms != null) for (MainStations.Main m : ms.all()) {
            if (m.block() == null || !blocks.contains(m.block())) continue;
            int[] p = {m.x(), m.y(), m.z()};
            String now = s.blockAt(p[0], p[1], p[2]);
            if (now != null && !now.equals(m.block())) {
                skipped.add(m.at() + ": the main " + MainStations.word(m.kind()) + " is " + now + " now (aa station clear " + MainStations.word(m.kind()) + ")");
                continue;
            }
            if (!seen.add(key(p[0], p[1], p[2]))) continue;
            if (!usable(s, p, false, true, first, skipped)) continue;    // run HQ: the owner's mark is his say - never a wild station
            out.add(priced(s, new Spot(p[0], p[1], p[2], dist(p, me), m.block()), first, priced, blocks));
        }
        for (int[] p : s.find(blocks, scanR())) {
            if (!seen.add(key(p[0], p[1], p[2]))) continue;
            String id = s.blockAt(p[0], p[1], p[2]);
            if (id == null || !blocks.contains(id)) continue;
            StationBook.now().seen(id, p[0], p[1], p[2], false, StationBook.clock.getAsLong());   // D14: a station the bot saw
            if (!usable(s, p, false, first, skipped)) continue;
            out.add(priced(s, new Spot(p[0], p[1], p[2], dist(p, me), id), first, priced, blocks));
        }
        // 0.39.z41: which station the chain prices first: straight metres less the bonus in walk-blocks (a ranking, never
        // its price: the chain prices the walk by Baritone's complete path and takes the bonus off that). 0.39.z42: only
        // the pre-filter of byPath, which picks among the first stations by their complete paths
        out.sort(Comparator.comparingDouble((Spot sp) -> sp.dist() - io.github.mojolowjo.entropybot.aa.brain.Unit.blocks(sp.bonusS())).thenComparingDouble(Spot::dist));
        return new Lookup(out, skipped, priced);
    }

    /**
     * 0.39.z42 (rule 18): the station the chain walks to, by Baritone's complete path less its bonus. The lookup's order
     * (straight metres less the bonus; 0.39.z76: Baritone's estimate less the bonus when known) is only the pre-filter: the
     * first {@code pathCost.pricedTop} stations of it that are not unreachable are asked
     * (each ask is one background search); among those with a complete path the cheapest walk less its bonus wins; none known
     * yet: the first asked one not unreachable, else the pre-filter's first (the chain asks its walk again and says "path not
     * known" until it lands). Never a price.
     * Null: no stations.
     */
    public static Spot byPath(List<Spot> spots, PathPrice pp) {
        if (spots == null || spots.isEmpty()) return null;
        if (pp == null) return spots.get(0);
        // 0.39.z76 J3-mod item 2 (rule 18 amended: rank rough, walk exact): the stations ranked by Baritone's estimate less their
        // bonus when every one has an estimate (else the pre-filter's order); the first pathCost.pricedTop are asked (was
        // pathCost.maxPending), the rest are ranked out (not asked; a pending ask of them is withdrawn when nobody asks again)
        // review: a station Baritone found unreachable frees its place for the next (as the chain's Ranks); the fallback is the
        // first asked one whose path is not known yet, never an unreachable one while another stands
        List<Spot> order = rankStations(spots, pp);
        Spot best = null, waiting = null;
        double bestS = Double.POSITIVE_INFINITY;
        int top = PathPrice.pricedTop(), asked = 0;
        for (Spot sp : order) {
            if (asked >= top) { pp.rankedOut(sp.x(), sp.y(), sp.z()); continue; }
            PathPrice.Answer a = pp.price(sp.x(), sp.y(), sp.z(), sp.dist());
            if (a != null && a.kind() == PathPrice.Kind.UNREACHABLE) continue;
            asked++;
            if (a == null || a.kind() != PathPrice.Kind.PRICED || a.walk() == null) { if (waiting == null) waiting = sp; continue; }
            double s = a.walk().seconds() - Math.max(0, sp.bonusS());
            if (s < bestS) { bestS = s; best = sp; }
        }
        return best != null ? best : waiting != null ? waiting : order.get(0);
    }

    /** 0.39.z76 J3-mod item 2: the stations by Baritone's estimate less the bonus when all have one, else as given. Pure. */
    static List<Spot> rankStations(List<Spot> spots, PathPrice pp) {
        if (spots.size() < 2) return spots;
        java.util.Map<Spot, Double> est = new java.util.IdentityHashMap<>();
        for (Spot sp : spots) {
            double e = pp.estimate(sp.x(), sp.y(), sp.z());
            if (Double.isNaN(e)) return spots;           // rule 15: one not known - the pre-filter's order for all
            est.put(sp, e - Math.max(0, sp.bonusS()));
        }
        List<Spot> out = new java.util.ArrayList<>(spots);
        out.sort(Comparator.comparingDouble(est::get));
        return out;
    }

    /**
     * A use-stations station's price bonus (Tuning nearby.useStationsS) plus a main's (station.mainBonusS, main-stations
     * 0.39.z35), said in the lookup's notes ("x y z: main -30 s off the walk of 52 s").
     */
    private static Spot priced(Scan s, Spot sp, Set<String> first, List<String> priced, Set<String> blocks) {
        double b = 0;
        List<String> why = new ArrayList<>();
        if (first.contains(key(sp.x(), sp.y(), sp.z()))) {
            double u = Tuning.get("nearby.useStationsS");
            b += u;
            why.add(io.github.mojolowjo.entropybot.guard.AreaTags.USE_STATIONS + " -" + Math.round(u));
        }
        if (isMain(s, sp, blocks)) {
            double m = MainStations.bonusS();
            b += m;
            why.add(MAIN + " -" + Math.round(m));
        }
        if (why.isEmpty()) return sp;
        priced.add(sp.x() + " " + sp.y() + " " + sp.z() + ": " + String.join(", ", why) + " s off its walk (" + Math.round(sp.dist()) + " m straight)");
        return sp.withBonus(b);
    }

    /** The spot is the main of its set. */
    public static boolean isMain(Scan s, Spot sp, Set<String> blocks) {
        MainStations ms = s == null ? MainStations.now() : s.mains();
        return ms != null && sp != null && ms.at(sp.x(), sp.y(), sp.z(), blocks) != null;
    }

    /** The word of a main in the lookup's notes and the chain's station lines ("(main)"). */
    public static final String MAIN = "main";

    private static boolean usable(Scan s, int[] p, boolean mine, Set<String> first, List<String> skipped) { return usable(s, p, mine, false, first, skipped); }

    private static boolean usable(Scan s, int[] p, boolean mine, boolean ownerMain, Set<String> first, List<String> skipped) {
        var v = s.stationUse(p[0], p[1], p[2], mine, ownerMain);
        if (v == null || !v.allowed()) {
            if (skipped != null) skipped.add(p[0] + " " + p[1] + " " + p[2] + ": " + (v == null ? "no station verdict" : v.reason()));
            return false;
        }
        if (io.github.mojolowjo.entropybot.guard.BreakPolicy.stationPreferred(v)) first.add(key(p[0], p[1], p[2]));
        return true;
    }

    /**
     * live-facts, one-planner: the blocks that give an item: the blocks the game's loot data says drop it, then the item's
     * own block ({@code ownBlock}, null: none), the same pairing the collect step uses. Empty: no block gives it (a mob
     * drop, an unknown item).
     * <p>0.39.z66 item 2 (run X 08:38:24-08:41:01: "collect 3 iron_ore ... have 19 valid items (cluster 9 blocks: picked up
     * 9) (got 0 of 3)" read as unreachable, the iron_ore source dropped, the order exploring with 19 raw_iron in the bag):
     * the own block counts only when it gives the item - the loot data has no drops for it (not read: kept as before), or
     * its drops include the item. An iron_ore block drops raw_iron (its iron_ore drop is behind silk touch, which the book
     * skips): it is no source of the item iron_ore, so no chain plans "smelt iron_ore &lt;- dig iron_ore" again.
     */
    public static Set<String> sourceBlocks(String item, LootBook book, Function<String, String> ownBlock) {
        Set<String> out = new LinkedHashSet<>();
        if (item == null) return out;
        String id = item.indexOf(':') < 0 ? "minecraft:" + item : item;
        if (book != null) out.addAll(book.blocksDropping(id));
        String own = ownBlock == null ? null : ownBlock.apply(id);
        if (own != null && ownGives(own, id, book)) out.add(own);
        return out;
    }

    /**
     * 0.39.z66 item 2: does a block give the item it places back as? Its loot data's drops when the book has any for it
     * (rule 15: no book / no drops read for it = not known, kept as a source as before z66), else yes. Pure.
     */
    public static boolean ownGives(String block, String item, LootBook book) {
        if (book == null) return true;
        List<LootBook.Source> drops = book.blockDrops(block);
        if (drops.isEmpty()) return true;
        for (LootBook.Source s : drops) if (item.equals(s.item())) return true;
        return false;
    }

    /**
     * 0.39.z66 item 2: the item has an own block (same id) whose loot data drops other items and no block or mob drops the
     * item itself: nothing gives it but a tool-gated drop (silk touch). The chain's explore for it could never end on a
     * source; the way fails with this reason instead (NeedChain.exploreLeaf). Null: something may give it (or not known).
     */
    public static String noSource(String id, LootBook book) {
        if (book == null || !book.ready() || book.isEmpty() || id == null || id.startsWith("#") || id.contains("|")) return null;
        String full = id.indexOf(':') < 0 ? "minecraft:" + id : id;
        List<LootBook.Source> own = book.blockDrops(full);
        if (own.isEmpty() || ownGives(full, full, book)) return null;
        for (LootBook.Source s : book.sources(full)) if (s.kind() == LootBook.Kind.BLOCK || s.kind() == LootBook.Kind.MOB) return null;
        Set<String> drops = new java.util.TreeSet<>();
        for (LootBook.Source s : own) drops.add(s.item().replaceFirst("^minecraft:", ""));
        String sh = full.replaceFirst("^minecraft:", "");
        return "no block or mob gives " + sh + " (the game's loot data: the " + sh + " block drops " + String.join(", ", drops)
                + "; its own drop is behind a tool condition such as silk touch, never a source)";
    }

    /**
     * TAG_NEEDS: the blocks that give any item of a need word (an item id, a tag "#ns:path", or several joined by "|"): a tag's
     * part is every block whose loot drops a member (the loot data's own index, no member list) and every block whose own item
     * is a member ({@code tagBlocks}: the game's tag index; null: none); an item's part is {@link #sourceBlocks}.
     */
    public static Set<String> sourceBlocksOf(String word, LootBook book, Function<String, String> ownBlock, Function<String, Set<String>> tagBlocks) {
        Set<String> out = new LinkedHashSet<>();
        String w = NeedChain.word(word);
        if (w == null) return out;
        for (String part : w.split("\\|")) {
            if (!part.startsWith("#")) { out.addAll(sourceBlocks(part, book, ownBlock)); continue; }
            String tag = part.substring(1);
            if (book != null) out.addAll(book.blocksDroppingAny(i -> io.github.mojolowjo.entropybot.aa.brain.ItemWorth.isIn(i, tag)));
            if (tagBlocks != null) out.addAll(tagBlocks.apply(tag));
        }
        return out;
    }

    /**
     * 0.39.z77 planks (run DH 04:38:13: "cut 16 at 2 69 -5 > craft dark_oak_planks 64" - the seen tree there was acacia, the
     * craft then "missing 16 dark_oak_log"): a seen tree is the fallback source of a need for these log blocks ({@code blocks},
     * the need's source set) unless its lowest log was read ({@code baseLog}, the chunk loaded) and is none of them. Not read
     * (null: its chunk not loaded): offered as before - its walk is not known until the chunk loads (chunks not loaded), and
     * then its log is read (rule 15). Pure.
     */
    public static boolean treeServes(Set<String> blocks, String baseLog) {
        return blocks == null || baseLog == null || blocks.contains(baseLog);
    }

    /**
     * TAG_NEEDS: what a block gives of a need word: the drop of its loot that is in the need (the loot data), else its own item
     * when that is in it ({@code ownItem}); null: neither (the chain then counts the need itself).
     */
    public static String gives(String block, String word, LootBook book, Function<String, String> ownItem) {
        if (block == null || word == null) return null;
        if (book != null) for (LootBook.Source s : book.blockDrops(block)) if (NeedChain.gives(word, s.item())) return s.item();
        String own = ownItem == null ? null : ownItem.apply(block);
        return own != null && NeedChain.gives(word, own) ? own : null;
    }

    /** The nearest block of the set I may work at by Baritone's scan (a log only with leaves by it, an ore only if fair), else the fallback; null: none. */
    public static Spot nearest(Scan s, int[] me, Set<String> blocks, Supplier<Spot> fallback) {
        return source(s, me, blocks, fallback).spot();
    }

    /**
     * legit sources (0.39.z40): one source lookup's answer: the spot (null: none), where it came from ("baritone" for a seen
     * (exposed) block of the scan, "fallback" for AA's sightings, "none"), and the buried blocks of the scan it skipped, per
     * block id (in the order met, nearest first).
     */
    public record Source(Spot spot, String from, java.util.Map<String, Integer> buried, java.util.Map<String, Integer> unloaded,
                         java.util.Map<String, Integer> refused) {
        public Source {
            buried = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(buried));
            unloaded = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(unloaded == null ? Map.of() : unloaded));
            refused = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(refused == null ? Map.of() : refused));
        }

        public Source(Spot spot, String from, java.util.Map<String, Integer> buried, java.util.Map<String, Integer> unloaded) { this(spot, from, buried, unloaded, Map.of()); }

        public Source(Spot spot, String from, java.util.Map<String, Integer> buried) { this(spot, from, buried, Map.of()); }

        /** aa debug's line: "nearest raw_iron_block at x y z: seen (exposed) | 3 iron_ore buried, not counted | 1 iron_ore not loaded, not counted". */
        public String line() {
            String at = spot == null ? "none known" : "nearest " + shortId(spot.block()) + " at " + spot.x() + " " + spot.y() + " " + spot.z()
                    + ("not loaded".equals(from) ? ": not known yet (its structure fact is not loaded; rule 15)"
                    : "baritone".equals(from) ? ": seen" + (exposureRuled(spot.block()) ? " (exposed)" : " (in the loaded chunks)") : ": from my sightings");
            List<String> b = new ArrayList<>();
            for (var e : buried.entrySet()) b.add(e.getValue() + " " + shortId(e.getKey()) + " buried, not counted");
            for (var e : unloaded.entrySet()) {
                String k = e.getKey();
                // 0.39.z60 review 1: a block whose structure fact is not loaded yet is not known (rule 15): waited for, never "no"
                if (k.endsWith(STRUCTURE_FACT)) b.add(e.getValue() + " " + shortId(k.substring(0, k.length() - STRUCTURE_FACT.length())) + ": structure fact not loaded yet, waiting");
                else b.add(e.getValue() + " " + shortId(k) + " not loaded (a side's chunk), not counted");
            }
            // 0.39.z60 item 2: the key is "block refused (the policy's reason)"
            for (var e : refused.entrySet()) b.add(e.getValue() + " " + shortId(e.getKey()) + ", not counted");
            return b.isEmpty() ? at : at + " | " + String.join(", ", b);
        }
    }

    private static String fullId(String id) { return id.indexOf(':') < 0 ? "minecraft:" + id : id; }

    private static String shortId(String id) { return id == null ? "?" : id.replaceFirst("^minecraft:", ""); }

    /** The game's ore tag (common tags). */
    static final String ORES_TAG = "c:ores", RAW_TAG = "c:raw_materials";

    /**
     * 0.39.z42 (rule 17 is about ore a player could see): the exposed-face rule applies to an ore only: a block the game tags
     * as an ore ({@code c:ores}, or a {@code minecraft:*_ores} block tag) or a raw ore block (a block whose own item crafts
     * into a raw material, {@code c:raw_materials}: raw_iron_block -> raw_iron, from the game's recipes). Stone, dirt,
     * gravel, sand and logs keep the plain "in the loaded chunks" rule. Game data only (tags, recipes); no name list.
     */
    public static boolean exposureRuled(String block) {
        if (block == null) return false;
        for (String t : ItemWorth.tagsOf(block))
            if (t.equals(ORES_TAG) || t.startsWith("minecraft:") && t.endsWith("_ores")) return true;
        for (String raw : ItemWorth.itemsIn(RAW_TAG))
            for (ItemWorth.Recipe r : ItemWorth.recipes(raw))
                if (!r.inputs().isEmpty() && r.inputs().stream().allMatch(i -> fullId(i).equals(fullId(block)))) return true;
        return false;
    }

    /**
     * legit sources (owner 2026-10-23: "a block counts as seen only when it has an exposed face, like a player who sees ore on
     * a cave wall"): {@link #nearest} with its notes. 0.39.z42: an ore ({@link #exposureRuled}) counts only when
     * {@link #exposed}: a buried one is skipped and counted (the strip and explore ways reach it), one with a side in an
     * unloaded chunk and no open face is "not loaded" (rule 15) and counted apart; any other block counts in the loaded
     * chunks. AA's sightings (the fallback) go through the same test for an ore. The rest as before: the policy, fair play,
     * a log only as a tree.
     */
    public static Source source(Scan s, int[] me, Set<String> blocks, Supplier<Spot> fallback) {
        return source(s, me, blocks, fallback, null);
    }

    /** 0.39.z77 stone: the words of a spot passed over because the order holds it (aa debug's source line). */
    static final String HELD = " held by the order (the next one counts)";

    /**
     * 0.39.z77 stone (run CF 16:55:38: the one stone spot named was held UNREACHABLE and the need had no source left under
     * ground): {@link #source} that passes over the candidates {@code skip} refuses (the order's holds, NeedChain.Lookup) -
     * counted apart in the line - so the next nearest counted block is the answer; the sightings' spot too. Null: no skip.
     */
    public static Source source(Scan s, int[] me, Set<String> blocks, Supplier<Spot> fallback, java.util.function.Predicate<Spot> skip) {
        java.util.Map<String, Integer> buried = new java.util.LinkedHashMap<>(), unloaded = new java.util.LinkedHashMap<>(),
                refused = new java.util.LinkedHashMap<>();
        Spot waitFor = null;                 // 0.39.z60 review 1: the nearest block whose structure fact is not loaded yet
        if (s != null && blocks != null && !blocks.isEmpty()) {
            int checked = 0;
            List<int[]> found = s.find(blocks, scanR());
            java.util.Map<String, java.util.Optional<String>> leftOut = new java.util.HashMap<>();
            for (int[] p : sorted(found, me)) {
                String id = s.blockAt(p[0], p[1], p[2]);
                // review of w058-2: a log the cut's hand leaves out (the owner's logs kind) is no source for the planner
                // either - passed over and counted with the reason (the source line), so the next tree is the answer.
                // Second review: BEFORE the checks are counted - a left-out cell is no candidate, so a forest of an
                // excluded kind (more than nearby.maxChecks cells nearer) never hides the kept tree behind it
                if (id != null && blocks.contains(id) && leftOutOfCut(s, id, refused, leftOut)) continue;
                // owner's ruling 2026-11-23 (village logs are protected): a log the structure rule refuses (a log of a built
                // thing, a log kind no tree feature places) is no candidate either, and like a left-out kind it is passed over
                // BEFORE the checks are counted, so a village's logs nearer than the next tree never hide that tree
                Integer logMay = null;
                if (id != null && blocks.contains(id) && s.isLog(id) && s.allowed(p[0], p[1], p[2])) {
                    logMay = mayBreak(s, id, p[0], p[1], p[2], refused, unloaded);
                    if (logMay == REFUSED) continue;
                }
                if (checked++ >= maxChecks()) break;
                if (id == null || !blocks.contains(id) || !s.allowed(p[0], p[1], p[2]) || !s.fairOk(p[0], p[1], p[2])) continue;
                if (!counts(s, id, p[0], p[1], p[2], buried, unloaded)) continue;
                int may = logMay != null ? logMay : mayBreak(s, id, p[0], p[1], p[2], refused, unloaded);
                if (may == NOT_KNOWN) {
                    if (waitFor == null) waitFor = new Spot(p[0], p[1], p[2], dist(p, me), id).notLoaded();
                    continue;
                }
                if (may == REFUSED) continue;
                if (s.isLog(id) && !s.leavesNear(p[0], p[1], p[2], leafReach())) continue;
                if (skip != null && skip.test(new Spot(p[0], p[1], p[2], dist(p, me), id))) {
                    refused.merge(id + HELD, 1, Integer::sum);
                    continue;
                }
                // review of w058-2 (the w058-2 world: one acacia_log joined to 51 acacia_wood was a "tree of 52" for an order
                // of acacia_log, priced as covering it, and the hand cut one block): a tree's size is the connected cells of
                // the NEED's block set the hand cuts (treeCut), never every log-tagged cell of the scan
                Spot base;
                if (s.isLog(id)) base = new Spot(p[0], p[1], p[2], dist(p, me), id, treeCut(s, found, blocks, p));
                else if (s.isOre(id)) {
                    // todo 11: the vein's cells, and how many of them have an open face (the rest are priced a cover break each)
                    List<int[]> vein = clusterCells(s, blocks, p);
                    int open = 0;
                    boolean known = true;
                    for (int[] q : vein) {
                        Boolean e = exposed(s, q[0], q[1], q[2]);
                        if (e == null) known = false;              // rule 15: a cell not read leaves the count not known
                        else if (e) open++;
                    }
                    if (!known) open = NeedChain.Spot.OPEN_UNKNOWN;
                    base = new Spot(p[0], p[1], p[2], dist(p, me), id, vein.size()).withOpen(open);
                } else base = new Spot(p[0], p[1], p[2], dist(p, me), id, 0);
                Spot spot = withCover(s, base, buried);
                if (spot == null) continue;                 // job-sight: covered deeper than the cap, or marked with no cover: counted
                return new Source(spot, "baritone", buried, unloaded, refused);
            }
        }
        Spot f = fallback == null ? null : fallback.get();
        // 0.39.z42: a sighted ore is tested as a scanned one (run C 20:28:52: the ore index's raw_iron_block had no exposure test)
        // job-lookup (run JAY 07:27-07:28: iron seen at -178 34 -43 through the shaft wall, inside rock, was "buried, not
        // counted" here, so the chain priced no raw_iron way for two minutes): a sighting was SEEN (the rays), so an ore with
        // six closed faces is still a source - withCover below prices the dig to it; a side not loaded stays not known (rule 15)
        if (f != null && s != null && f.block() != null && !sightingCounts(s, f, unloaded)) f = null;
        // review of w058-2: a sighted tree of a kind the cut leaves out is passed over as a scanned one is
        if (f != null && s != null && f.block() != null && leftOutOfCut(s, f.block(), refused, null)) f = null;
        // 0.39.z60 item 2: a sighting goes through the structure rule as a scanned block does
        if (f != null && s != null && f.block() != null) {
            int may = mayBreak(s, f.block(), f.x(), f.y(), f.z(), refused, unloaded);
            if (may == NOT_KNOWN && waitFor == null) waitFor = f.notLoaded();
            if (may != COUNTS) f = null;
        }
        if (f != null && s != null && f.block() != null) f = withCover(s, f, buried);   // job-sight: the same cover fact
        if (f != null && skip != null && skip.test(f)) {           // 0.39.z77 stone: a held sighting is passed over too
            refused.merge((f.block() == null ? "sighting" : f.block()) + HELD, 1, Integer::sum);
            f = null;
        }
        // 0.39.z60 review 1 (rule 15): no counted source but one whose structure fact is not loaded yet: that spot, marked not
        // loaded - the chain waits on it with the reason (NeedChain: "not known yet"), never "no source known"
        if (f == null && waitFor != null) return new Source(waitFor, "not loaded", buried, unloaded, refused);
        return new Source(f, f == null ? "none" : "fallback", buried, unloaded, refused);
    }

    /**
     * Review of w058-2: a log block the cut leaves out ({@link Scan#cutLeftOut}): counted in {@code refused} (null: not
     * counted) with the reason; true: no source. {@code memo}: the answers by block of one lookup (the test runs before the
     * checks are counted, so once per block kind, not per cell); null: asked now.
     */
    private static boolean leftOutOfCut(Scan s, String id, java.util.Map<String, Integer> refused, java.util.Map<String, java.util.Optional<String>> memo) {
        java.util.Optional<String> why = memo == null ? cutLeftOut(s, id) : memo.computeIfAbsent(id, k -> cutLeftOut(s, k));
        if (why.isEmpty()) return false;
        if (refused != null) refused.merge(id + " left out of the cut (" + why.get() + ")", 1, Integer::sum);
        return true;
    }

    /** Why the cut leaves the block out ({@link Scan#cutLeftOut}, asked of a log only); empty: it may be cut, or it is no log. */
    private static java.util.Optional<String> cutLeftOut(Scan s, String id) {
        return s.isLog(id) ? java.util.Optional.ofNullable(s.cutLeftOut(id)) : java.util.Optional.empty();
    }

    /** z60 review 1: the unloaded bucket's key suffix for a block whose structure fact is not loaded yet. */
    static final String STRUCTURE_FACT = " (its structure fact)";
    static final int COUNTS = 1, REFUSED = 0, NOT_KNOWN = -1;   // structural: the three answers of mayBreak, names not numbers

    /**
     * 0.39.z60 item 2 (RULES 16; runs Q/R "collect 4 torch" on the world's placed torches): the block may go as a source by
     * the break policy's structure rule ({@link Scan#sourceBreak}); a refusal is counted by block and reason
     * ("torch refused (" + the policy's reason + ")") for aa debug's source line. No verdict (a scan that does not ask):
     * counts. Review 1 (rule 15): the "not loaded yet" verdict goes to the {@code unloaded} bucket - NOT_KNOWN, never refused.
     */
    private static int mayBreak(Scan s, String id, int x, int y, int z, java.util.Map<String, Integer> refused, java.util.Map<String, Integer> unloaded) {
        io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict v = s.sourceBreak(x, y, z);
        if (v == null || v.allowed()) return COUNTS;
        if (io.github.mojolowjo.entropybot.guard.BreakPolicy.structureNotLoaded(v)) {
            unloaded.merge(id + STRUCTURE_FACT, 1, Integer::sum);
            return NOT_KNOWN;
        }
        refused.merge(id + " refused (" + v.reason() + ")", 1, Integer::sum);
        return REFUSED;
    }

    /** One candidate under the exposed-face rule: true when it counts; a buried or not-loaded ore is counted in its map. */
    private static boolean counts(Scan s, String id, int x, int y, int z, java.util.Map<String, Integer> buried, java.util.Map<String, Integer> unloaded) {
        if (!exposureRuled(id)) return true;
        // todo 11 (coal game 2026-12-17): a cell the store marked covered (a vein's next block behind stone, Baritone's mine
        // saw none) is a known source whose cover withCover prices as a dig to it - or refuses, counted there with its reason
        String vm = s.coveredMark(x, y, z);
        if (vm != null && vm.startsWith(io.github.mojolowjo.entropybot.aa.moves.CollectHand.VEIN_MARK)) return true;
        Boolean e = exposed(s, x, y, z);
        if (Boolean.TRUE.equals(e)) return true;
        (e == null ? unloaded : buried).merge(id, 1, Integer::sum);
        return false;
    }

    /**
     * job-lookup: a sighting under the exposed-face rule: it was seen, so an open face is not asked - only a face not loaded
     * with none open is not known (rule 15, counted in {@code unloaded}). True: it counts (its cover is read by withCover).
     */
    private static boolean sightingCounts(Scan s, Spot f, java.util.Map<String, Integer> unloaded) {
        if (!exposureRuled(f.block())) return true;
        if (exposed(s, f.x(), f.y(), f.z()) != null) return true;
        unloaded.merge(f.block(), 1, Integer::sum);
        return false;
    }

    /** The six face neighbours. */
    private static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    /**
     * legit sources: the block has an exposed face: one of its six neighbours is open ({@link Scan#open}). False: six solid
     * neighbours (buried); null: no open face known and a neighbour's chunk not loaded (rule 15: not counted, not "buried for sure").
     */
    public static Boolean exposed(Scan s, int x, int y, int z) { return exposed((Open) s::open, x, y, z); }

    /** 0.39.z78 J6c: a cell's open answer (TRUE open, FALSE solid, null not loaded) - {@link Scan#open}'s shape. */
    @FunctionalInterface
    public interface Open { Boolean open(int x, int y, int z); }

    /**
     * 0.39.z78 J6c (the owner's ruling 1, rule 23 (2): one reader of exposure): the same exposed-face test over any open
     * answer - a source's (rule 17, {@link Scan#open}) and a known cave's air-exposed blocks (CaveRecord, the cave index's
     * air). True: an open face; false: six closed; null: none open and a neighbour not known.
     */
    public static Boolean exposed(Open s, int x, int y, int z) {
        boolean unknown = false;
        for (int[] d : FACES) {
            Boolean o = s.open(x + d[0], y + d[1], z + d[2]);
            if (Boolean.TRUE.equals(o)) return true;
            if (o == null) unknown = true;
        }
        return unknown ? null : false;
    }

    /**
     * job-sight: the deepest cover priced by its own cover block (Tuning {@code sight.coverMax}); job-lookup: deeper is priced
     * as a dig of that many levels of ground (the band's per-level price), never left out.
     */
    public static int coverMax() { return Tuning.i("sight.coverMax"); }

    /** job-lookup: the cover read's bound (the overworld's build height, 384 cells); past it the cover is not known. */
    static final int WORLD_HEIGHT = 384;   // structural: the game's build height

    /** job-sight: the bucket key of a covered block left out ({@link Source#buried} words). */
    static final String MARKED_OPEN = " marked covered with nothing over it";

    /** jbf-1 (run JBF-T2: stone under the spawn lake, 13 cells of water in its column): a cover column with a fluid in it is no dig. */
    static final String FLUID_COLUMN = " covered with water or lava in the column over it (the dig hand cannot dig a fluid column)";

    /** Tester runs 10, 11 (2026-11-21): a cover column with a fluid beside one of its cells is no dig (the dig hand leaves that block). */
    static final String FLUID_BESIDE = " covered with water or lava beside the column over it (the dig hand leaves a block that touches a fluid)";

    /** A seen fluid in one of the four cells beside x y z (the sides of ClearEngine.nextToLiquid; not known: no). */
    static boolean fluidBeside(Scan s, int x, int y, int z) {
        return Boolean.TRUE.equals(s.fluidAt(x + 1, y, z)) || Boolean.TRUE.equals(s.fluidAt(x - 1, y, z))
                || Boolean.TRUE.equals(s.fluidAt(x, y, z + 1)) || Boolean.TRUE.equals(s.fluidAt(x, y, z - 1));
    }

    /**
     * job-sight (run JAH 00:29: "dig cobblestone seen 5 m" was stone under grass; Baritone's mine takes only blocks it sees,
     * so it ended "none in sight"): the spot's cover fact from the same chunk reads as the exposed rule ({@link Scan#seeThrough}).
     * A face of air: exposed (0). Six closed faces, or the store's mark ({@link Scan#coveredMark}): covered, N = the closed
     * cells straight over it up to the first air, {@code over} the first of them. A log keeps its chop (no cover). A read
     * not loaded: the spot as it was (rule 15: priced by estimate). Any depth is kept (job-lookup). Null: a dig refused there, or marked
     * with air over it - counted in {@code buried} with the reason (rule 7), not a source.
     */
    public static Spot withCover(Scan s, Spot sp, java.util.Map<String, Integer> buried) {
        if (s == null || sp == null || sp.block() == null || s.isLog(sp.block())) return sp;
        int x = sp.x(), y = sp.y(), z = sp.z();
        String mark = s.coveredMark(x, y, z);
        if (mark != null && mark.startsWith(io.github.mojolowjo.entropybot.sense.Sightings.DIG_REFUSED)) {
            if (buried != null) buried.merge(sp.block() + " covered, " + mark, 1, Integer::sum);
            return null;
        }
        Boolean e = mark != null ? Boolean.FALSE : exposed((Open) s::seeThrough, x, y, z);
        if (e == null) return sp;
        if (e) return sp.covered(0, null);
        int d = 0;
        String over = null;
        while (true) {
            Boolean a = s.seeThrough(x, y + d + 1, z);
            if (a == null) return sp;                       // the cover is not known (its chunk): priced by estimate
            if (a) break;
            // jbf-1 (run JBF-T2 10:36-10:50: the lake's bottom stone, 13 cells of water over it, "goto" into the rock 82 times):
            // a fluid in the column is no cover to dig - the spot is no source, said (rule 7)
            if (Boolean.TRUE.equals(s.fluidAt(x, y + d + 1, z))) {
                if (buried != null) buried.merge(sp.block() + FLUID_COLUMN, 1, Integer::sum);
                return null;
            }
            // tester runs 10, 11 (2026-11-21: "dig -261 49 -94 -261 62 -94: blocked by water at -261 60 -94 ... 1 next to
            // water/lava", the order parked): the dig hand leaves a block that touches a fluid (ClearEngine.nextToLiquid:
            // above or beside), so a cover cell with a seen fluid beside it is no cover to dig - no source, said (rule 7)
            if (fluidBeside(s, x, y + d + 1, z)) {
                if (buried != null) buried.merge(sp.block() + FLUID_BESIDE, 1, Integer::sum);
                return null;
            }
            if (over == null) over = s.blockAt(x, y + d + 1, z);
            d++;
            // job-lookup (run JAY): a cover deeper than sight.coverMax is no longer left out - the chain prices it as a dig of
            // that depth (NeedChain.coverS, the band's per-level price); past the world's height the cover is not known
            if (d > WORLD_HEIGHT) return sp;
        }
        // todo 11 review: a vein's next block whose column was dug open (the dig ran, the collect not yet): exposed now
        if (d == 0 && mark != null && mark.startsWith(io.github.mojolowjo.entropybot.aa.moves.CollectHand.VEIN_MARK)) return sp.covered(0, null);
        if (d == 0) {
            if (buried != null) buried.merge(sp.block() + MARKED_OPEN + " (" + mark + ")", 1, Integer::sum);
            return null;
        }
        return sp.covered(d, over);
    }

    public static int scanR() { return Tuning.i("nearby.scanR"); }
    public static int maxChecks() { return Tuning.i("nearby.maxChecks"); }
    public static int leafReach() { return Tuning.i("nearby.leafReach"); }

    /**
     * The nearest tree's log by Baritone's scan, else the fallback (AA's sightings); null: none. Review of the village
     * logs build (rules 15 and 7): a log that would be the tree but whose structure fact is not known yet (the world-gen
     * read still running) is never passed over without a word - with no tree counted and no sighting, the nearest such
     * log comes back marked not loaded ({@link Spot#unloaded}), as {@link #source} hands its wait spot: the reader says
     * "not known yet", never "no tree".
     */
    public static Spot log(Scan s, int[] me, Supplier<Spot> fallback) {
        Spot waitFor = null;
        if (s != null) {
            int checked = 0;
            List<int[]> logs = s.logs(scanR());
            java.util.Map<String, java.util.Optional<String>> leftOut = new java.util.HashMap<>();
            for (int[] p : sorted(logs, me)) {
                String id = s.blockAt(p[0], p[1], p[2]);
                // review of w058-2: a kind the cut leaves out is no tree to cut (the reason: the live scan says it once per
                // kind). Second review: passed over before the checks are counted, as in source()
                if (id != null && leftOutOfCut(s, id, null, leftOut)) continue;
                // owner's ruling 2026-11-23 (village logs are protected): a log the break policy's structure rule refuses (a
                // log of a built thing, a log kind no tree feature places: Scan#sourceBreak, the click's own answer) is no
                // tree nearby (the reason: the live scan says it once per kind), passed over before the checks are counted as
                // in source(); one whose structure fact is not known yet is no tree to claim either (rule 15)
                int may = id == null || !s.allowed(p[0], p[1], p[2]) ? COUNTS : mayBreak(s, id, p[0], p[1], p[2], new java.util.HashMap<>(), new java.util.HashMap<>());
                if (may == REFUSED) continue;
                if (checked++ >= maxChecks()) break;
                if (!s.allowed(p[0], p[1], p[2]) || !s.leavesNear(p[0], p[1], p[2], leafReach())) continue;
                if (may != COUNTS) {
                    if (waitFor == null) waitFor = new Spot(p[0], p[1], p[2], dist(p, me), id).notLoaded();
                    continue;
                }
                return new Spot(p[0], p[1], p[2], dist(p, me), id, treeCut(s, logs, null, p));
            }
        }
        Spot f = fallback == null ? null : fallback.get();
        // owner's ruling 2026-11-23: a sighted log the structure rule refuses is no tree either; one whose fact is not known
        // (its chunk not loaded from here) stays the sighting it was (rule 15: not known is never a no)
        if (f != null && s != null && f.block() != null && mayBreak(s, f.block(), f.x(), f.y(), f.z(), new java.util.HashMap<>(), new java.util.HashMap<>()) == REFUSED) f = null;
        return f != null ? f : waitFor;
    }

    /**
     * Review of the village logs build (rule 15): the "a tree nearby" fact of {@link #log}'s answer - true: a tree (or a
     * sighted one); false: none; null: not known yet (the nearest log's structure fact is not loaded), never kept and
     * never said as "no tree". Pure.
     */
    public static Boolean treeFact(Spot sp) { return sp == null ? Boolean.FALSE : sp.unloaded() ? null : Boolean.TRUE; }

    /**
     * Review of w058-2 (rule 23: the price and the hand read one block set): the tree a cut for {@code blocks} takes at
     * {@code start} - the fork chop's component rule ({@link #treeLogs}: 26 neighbours, at most the scan's tree cap) over
     * the cells of {@code cells} (the scan's answer for the set) whose block is one of {@code blocks}, a log by the game's
     * tag, and not left out by the owner's logs kind ({@link Scan#cutLeftOut}). {@code blocks} null: any log of the list
     * (the "a tree nearby" fact, a cut of the whole logs tag). A cell not loaded now is not counted. At least 1 (the start).
     */
    public static int treeCut(Scan s, List<int[]> cells, Set<String> blocks, int[] start) {
        Set<String> known = new java.util.HashSet<>();
        if (cells != null) for (int[] p : cells) known.add(key(p[0], p[1], p[2]));
        Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        seen.add(key(start[0], start[1], start[2]));
        queue.add(start);
        int n = 0, cap = s.treeCap();
        while (!queue.isEmpty() && n < cap) {
            int[] at = queue.poll();
            n++;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {   // structural: the 26 neighbours
                int x = at[0] + dx, y = at[1] + dy, z = at[2] + dz;
                String k = key(x, y, z);
                // the block is read only for a cell the walk reaches (at most the cap's cells and their neighbours)
                if (known.contains(k) && seen.add(k) && cuts(s, blocks, s.blockAt(x, y, z), x, y, z)) queue.add(new int[]{x, y, z});
            }
        }
        return n;
    }

    /**
     * {@link #treeCut}'s cell test: the block is one the cut for {@code blocks} breaks (null set: any log of the scan's list).
     * Owner's ruling 2026-11-23: and the break policy's structure rule lets the hand break the cell ({@link Scan#sourceBreak},
     * the click's and the fork chop's own answer): a log of a built thing joined to the tree is not counted into its size.
     */
    private static boolean cuts(Scan s, Set<String> blocks, String block, int x, int y, int z) {
        if (block == null) return false;                    // not loaded now: not counted
        if (blocks != null && (!blocks.contains(block) || !s.isLog(block))) return false;
        if (s.cutLeftOut(block) != null) return false;
        io.github.mojolowjo.entropybot.guard.BreakPolicy.Verdict v = s.sourceBreak(x, y, z);
        return v == null || v.allowed();                    // refused, or its structure fact not loaded yet: not counted
    }

    /**
     * S20: the tree's log count, the fork chop's own rule (its ChopTree.component): the log cells of Baritone's scan connected to
     * {@code start} through the 26 neighbours, at most {@code cap} (Baritone's chopComponentMax). At least 1 (the start).
     */
    public static int treeLogs(List<int[]> logs, int[] start, int cap) {
        Set<String> cells = new java.util.HashSet<>();
        if (logs != null) for (int[] p : logs) cells.add(key(p[0], p[1], p[2]));
        cells.add(key(start[0], start[1], start[2]));
        Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        seen.add(key(start[0], start[1], start[2]));
        queue.add(start);
        int n = 0;
        while (!queue.isEmpty() && n < cap) {
            int[] at = queue.poll();
            n++;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                String k = key(at[0] + dx, at[1] + dy, at[2] + dz);
                if (cells.contains(k) && seen.add(k)) queue.add(new int[]{at[0] + dx, at[1] + dy, at[2] + dz});
            }
        }
        return n;
    }

    /**
     * S26 (owner 2026-10-22, "a cluster of coal ore is one job; we know its block count from the scan"): an ore spot's cluster,
     * the fork's component rule (ChopTree.component, 26 neighbours, cap chopComponentMax) over the scan's cells of the same
     * block set that fair play lets me count. At least 1.
     */
    public static int clusterSize(Scan s, Set<String> blocks, int[] start) {
        List<int[]> cells = new ArrayList<>();
        for (int[] q : s.find(blocks, scanR())) if (s.fairOk(q[0], q[1], q[2])) cells.add(q);
        return treeLogs(cells, start, s.treeCap());
    }

    /** todo 11: the cells of {@link #clusterSize}'s cluster (the start first), the same rule and cap. */
    public static List<int[]> clusterCells(Scan s, Set<String> blocks, int[] start) {
        List<int[]> cells = new ArrayList<>();
        for (int[] q : s.find(blocks, scanR())) if (s.fairOk(q[0], q[1], q[2])) cells.add(q);
        Set<String> in = new java.util.HashSet<>();
        for (int[] q : cells) in.add(key(q[0], q[1], q[2]));
        in.add(key(start[0], start[1], start[2]));
        List<int[]> out = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
        seen.add(key(start[0], start[1], start[2]));
        queue.add(start);
        int cap = s.treeCap();
        while (!queue.isEmpty() && out.size() < cap) {
            int[] at = queue.poll();
            out.add(at);
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                String k = key(at[0] + dx, at[1] + dy, at[2] + dz);
                if (in.contains(k) && seen.add(k)) queue.add(new int[]{at[0] + dx, at[1] + dy, at[2] + dz});
            }
        }
        return out;
    }

    private static String key(int x, int y, int z) { return x + "," + y + "," + z; }

    private static List<int[]> sorted(List<int[]> in, int[] me) {
        List<int[]> out = new ArrayList<>(in == null ? List.of() : in);
        out.sort(Comparator.comparingDouble(p -> dist(p, me)));
        return out;
    }

    private static double dist(int[] p, int[] me) {
        double dx = p[0] - me[0], dy = p[1] - me[1], dz = p[2] - me[2];
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
