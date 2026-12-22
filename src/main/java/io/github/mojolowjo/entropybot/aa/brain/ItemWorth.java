package io.github.mojolowjo.entropybot.aa.brain;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * AA_ROUND4 C / PROGRESSION_PLAN P1 (first slice): an item's worth from what the game's own data says it does, never from
 * a name list. Pure; an adapter ({@code commands.ItemWorthAdapter}) feeds a {@link Source} from the item components and the
 * recipe manager. JUnit ItemWorthTest. Loader notes: the facts come from 1.21.1 data components (TOOL, MAX_DAMAGE,
 * ATTRIBUTE_MODIFIERS, FOOD) and block state hardness/light; a loader without them gives {@link Facts#NONE} and the
 * answer is an explicit unknown.
 *
 * <ul>
 * <li>digging tool: {@code toolK x sqrt(speed) x (1 + level) x ln(1 + durability) x role weight} (role = what the tool
 *     digs: pickaxe 1, axe, shovel, hoe by Tuning).</li>
 * <li>weapon: {@code weaponK x attack^2 x ln(1 + durability)}.</li>
 * <li>armour piece: {@code armourK x (defence + 2 x toughness)}.</li>
 * <li>food: {@code foodK x (nutrition + saturation)} per item.</li>
 * <li>block: {@code hardK x hardness + lightK x light}.</li>
 * <li>otherwise (a modded ingot, a part): a recipe: the sum of the ingredients' worths x (1 + margin) / output count;
 *     any ingredient unknown, or a cycle (ingot <-> block): unknown.</li>
 * <li>no facts, no recipe: {@link Worth#unknown}. Never 0 for "I do not know"; the caller keeps its fallback table.</li>
 * </ul>
 * Every result carries the terms it came from ({@link Worth#why}) for {@code aa worth <item>}.
 */
public final class ItemWorth {
    private ItemWorth() {}

    /**
     * tag-recovery (0.39.z18): a recipe slot as a server sends it (its tag expanded to the member items) back to its tag: one
     * item stays the item; several become "#tag" for the item tag of the game's index whose member set EQUALS them (a
     * {@code minecraft:} tag first, then the shortest path, then by name); no tag matches: the "|"-joined group word.
     * {@code tagItems}: tag id ("ns:path") -> its member item ids, the client's whole tag index.
     */
    public static String needWordOf(java.util.List<String> items, java.util.Map<String, ? extends java.util.Set<String>> tagItems) {
        if (items == null || items.isEmpty()) return "";
        if (items.size() == 1) return items.get(0);
        java.util.Set<String> want = new java.util.HashSet<>(items);
        String best = null;
        if (tagItems != null) for (var e : tagItems.entrySet()) {
            if (e.getValue() == null || !e.getValue().equals(want)) continue;
            if (best == null || betterTag(e.getKey(), best)) best = e.getKey();
        }
        return best != null ? "#" + best : String.join("|", items);
    }

    private static boolean betterTag(String a, String b) {
        boolean ma = a.startsWith("minecraft:"), mb = b.startsWith("minecraft:");
        if (ma != mb) return ma;
        int la = a.substring(a.indexOf(':') + 1).length(), lb = b.substring(b.indexOf(':') + 1).length();
        if (la != lb) return la < lb;
        return a.compareTo(b) < 0;
    }

    /** What the game says about one item (zero = does not apply). {@code role}: what a digging tool digs (from the game's item tags), WEAPON, or OTHER. */
    public record Facts(Role role, double digSpeed, int digLevel, double durability, double defence, double toughness,
                        double attack, double nutrition, double saturation, double hardness, int light) {
        public static final Facts NONE = new Facts(Role.OTHER, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
    }

    /** A tool's role, decided by the game's item tags (the adapter) and never by an id; OTHER = no known tag (shears, a modded tool). */
    public enum Role { PICKAXE, AXE, SHOVEL, HOE, WEAPON, OTHER }

    /** The role from the tags the item carries (pure; the adapter reads ItemTags PICKAXES/AXES/SHOVELS/HOES), checked before any block data. */
    public static Role roleOf(boolean pickTag, boolean axeTag, boolean shovelTag, boolean hoeTag, boolean digs, boolean attacks) {
        if (pickTag) return Role.PICKAXE;
        if (axeTag) return Role.AXE;
        if (shovelTag) return Role.SHOVEL;
        if (hoeTag) return Role.HOE;
        if (!digs && attacks) return Role.WEAPON;
        return Role.OTHER;
    }

    /** How a mob gets at the bot: by its entity class and attributes (spiders climb, fliers fly, shooters keep range, endermen teleport). */
    public enum MobMove { WALK, SPIDER, FLY, RANGED, TELEPORT }

    /**
     * A mob kind as the game defines it: max health and the attack-damage attribute (NaN: the mob has none, a shooter's damage
     * is its projectile's), how it moves, and whether it sets its synced aggressive flag when it attacks (a slime or a
     * fireball shooter never does: there \"aggro\" is \"it can see the bot\").
     */
    public record Mob(double health, double damage, MobMove move, boolean flagged) {}

    /**
     * One recipe for an item: the output count, the ingredient ids (one per slot, the first choice), every id each slot takes
     * ({@code options}: an ingredient given as a tag lists all its members, in the game's order), the recipe's kind
     * ({@link #CRAFT}, {@link #SMELT}, or another station's: stonecutting, smithing, smoking...) and {@code needs}: each slot as
     * the recipe gives it (TAG_NEEDS): {@code "#ns:path"} for a tag ingredient, the item id for one item, the ids joined by
     * {@code |} for several items or tags. The chain plans on {@code needs}; {@code inputs} is the worth formula's.
     */
    public record Recipe(int outCount, List<String> inputs, List<List<String>> options, String kind, List<String> needs) {
        public Recipe {
            inputs = List.copyOf(inputs);
            if (options == null) {
                List<List<String>> o = new java.util.ArrayList<>();
                for (String i : inputs) o.add(List.of(i));
                options = o;
            }
            options = List.copyOf(options);
            if (kind == null) kind = CRAFT;
            if (needs == null) {
                // TAG_NEEDS: a slot the recipe gives as one item is that item; several items without a tag word: all of them ("a|b")
                List<String> w = new java.util.ArrayList<>();
                for (List<String> slot : options) w.add(String.join("|", slot));
                needs = w;
            }
            needs = List.copyOf(needs);
            if (needs.size() != options.size()) throw new IllegalArgumentException("recipe: " + needs.size() + " slot words for " + options.size() + " slots");
        }

        public Recipe(int outCount, List<String> inputs, List<List<String>> options, String kind) { this(outCount, inputs, options, kind, null); }

        public Recipe(int outCount, List<String> inputs) { this(outCount, inputs, null, CRAFT, null); }
    }

    /** The recipe kinds the chain reads: a crafting grid's and a furnace's (the game's RecipeType ids). */
    public static final String CRAFT = "minecraft:crafting", SMELT = "minecraft:smelting";

    /** The world's data. {@link #facts} never null; {@link #recipes} empty when the item has none. */
    public interface Source {
        Facts facts(String id);
        List<Recipe> recipes(String id);
        /** Items a furnace makes (smelting recipe results), for the furnace's worth. */
        default List<String> smeltResults() { return List.of(); }
        /** Raw item id -> cooked item id, from the cooking recipes (smelting, smoking, campfire) whose result is food. */
        default Map<String, String> cooks() { return Map.of(); }
        /** A plain stone-like block item: in the base-stone tags, or a soft pickaxe/shovel block that is no ore and no block entity. */
        default boolean stoneLike(String id) { return false; }
        /** The item's block is a full cube a walk can stand on (false: a banner, torch, door, slab; a test source: every block is). */
        default boolean fullCube(String id) { return true; }
        /** A workstation block (it opens a menu: the crafting table, any modded bench). */
        default boolean station(String id) { return false; }
        /** A block whose block entity holds items (a chest, a barrel, a furnace: the game's Container block entities). */
        default boolean container(String id) { return false; }
        /** An ore block (the game's ores tag): rarity is in no item component, so the tag stands for it. */
        default boolean ore(String id) { return false; }
        /** An item in the game's planks tag. */
        default boolean plank(String id) { return false; }
        /** A food whose FOOD component carries a harmful effect (hunger, poison, nausea) or gives nutrition 1 or less. */
        default boolean junkFood(String id) { return false; }
        /** The game's block and item tags of an id, as "namespace:path" (minecraft:logs, c:ores, minecraft:base_stone_overworld...). */
        default Set<String> tags(String id) { return Set.of(); }
        /** A food whose FOOD component carries a beneficial effect (golden apple, golden carrot, suspicious stew): a special, not plain food. */
        default boolean effectFood(String id) { return false; }
        /** A food with any harmful effect, however unlikely (raw chicken 30 % hunger): fine in a pinch, never a plan's food without cooking. */
        default boolean riskyFood(String id) { return false; }
        /** Every id carrying the tag ("namespace:path"), for the lists a rule once spelled out. */
        default Set<String> withTag(String tag) { return Set.of(); }
        /** TAG_NEEDS: the game's item tag index: the item is in the item tag (ItemStack.is(TagKey)). */
        default boolean itemIs(String id, String tag) { return tags(id).contains(tag); }
        /** TAG_NEEDS: the items in the item tag (the recipe data of a tag's members is read through these). */
        default Set<String> itemsInTag(String tag) { return withTag(tag); }
        /** TAG_NEEDS: the item tags an item is in. */
        default Set<String> itemTags(String id) { return tags(id); }
        /** Mob id -> the food item its loot table drops (animals the bot may hunt are the friendly ones); empty on a client with no loot tables. */
        default Map<String, String> mobFood() { return Map.of(); }
        /** What the game says of a mob kind (full entity id); null = not read. */
        default Mob mob(String id) { return null; }
        /** The first ingredient of the furnace (smelting) recipe that makes the item (iron_ingot: raw_iron), or null. */
        default String smeltInput(String result) { return null; }
        /** True when the item's first crafting recipe does not fit the 2x2 grid of the inventory (it needs a crafting table). */
        default boolean needsTable(String id) { var r = recipes(id); return !r.isEmpty() && r.get(0).inputs().size() > 4; }   // game fact: the inventory's crafting grid is 2x2: more than 4 ingredients need a table
        /** The ore block (the game's ores tag) whose loot table drops the item (raw_iron: iron_ore), or null. */
        default String oreDropping(String item) { return null; }
        /** Items the game's fishing loot table gives as fish (the fish pool), harmful ones left out. */
        default java.util.Set<String> fishingFish() { return java.util.Set.of(); }
        /** An item that blocks attacks when used (a shield: the game's BLOCK use animation). */
        default boolean shield(String id) { return false; }
        /** todo 3: a craft gives the item's container back (the game's crafting remainder: a bucket), so it is not used up. */
        default boolean keptInCraft(String id) { return false; }
        /** one-planner: item -> ticks it burns in a furnace (the game's fuel table); empty: none loaded. */
        default Map<String, Integer> fuels() { return Map.of(); }
        /** one-planner: the block item a recipe kind is made at (the recipe's toast symbol: the crafting table, the furnace); null unknown. */
        default String stationOf(String kind) { return null; }
        /** one-planner: every item the game gives food facts (the FOOD component), harmful ones included. */
        default Set<String> edible() { return Set.of(); }
    }

    /** one-planner: the game's fuel table (item -> burn ticks; empty without data: said once). */
    public static Map<String, Integer> fuels() {
        Source s = source;
        if (s == null || s.fuels().isEmpty()) { warnOnce("fuels", "no fuel table loaded: nothing burns in a furnace"); return Map.of(); }
        return s.fuels();
    }

    /**
     * one-planner: the station block item a recipe kind needs (null: unknown, said once). rule 15: read before the item
     * data is in, the note says "not loaded yet", never "no station known" ({@link io.github.mojolowjo.entropybot.aa.StationBlocks}
     * keeps the two apart for the station lookups).
     */
    public static String stationOf(String kind) {
        Source s = source;
        if (s == null) {
            warnOnce("station-notloaded:" + kind, "the station for " + kind + " recipes was asked before the item data was loaded (not loaded yet)");
            return null;
        }
        String st = s.stationOf(kind);
        if (st == null) warnOnce("station:" + kind + ":" + version, "no station known for " + kind + " recipes");
        return st;
    }

    /** one-planner: the plain foods (food facts, not junk, not a special effect food), sorted. */
    public static List<String> plainFoods() {
        Source s = source;
        if (s == null) return List.of();
        List<String> out = new java.util.ArrayList<>();
        for (String id : s.edible()) if (s.facts(id).nutrition() > 0 && !s.junkFood(id) && !s.effectFood(id)) out.add(id);
        java.util.Collections.sort(out);
        return out;
    }

    /** one-planner: every recipe of the item of one kind (CRAFT, SMELT). */
    public static List<Recipe> recipes(String id, String kind) {
        List<Recipe> out = new java.util.ArrayList<>();
        for (Recipe r : recipes(id)) if (r.kind().equals(kind)) out.add(r);
        return out;
    }

    /** Where a once-only note goes (the adapter sets the mod log; tests may collect). */
    private static volatile java.util.function.Consumer<String> sink = s -> {};
    private static final Set<String> SAID = new HashSet<>();
    public static void logTo(java.util.function.Consumer<String> c) { sink = c == null ? s -> {} : c; }
    /** Says {@code msg} once per {@code key} (an explicit unknown is never silent, never repeated every tick). */
    public static void warnOnce(String key, String msg) {
        boolean first; synchronized (SAID) { first = SAID.add(key); }
        if (first) sink.accept("item data: " + msg);
    }
    public static void resetWarnings() { synchronized (SAID) { SAID.clear(); } }

    /** A worth, or an explicit unknown, with the terms. */
    public record Worth(double value, boolean known, String why) {
        public static Worth unknown(String why) { return new Worth(0, false, why); }
        public static Worth of(double v, String why) { return new Worth(v, true, why); }
    }

    private static volatile Source source;
    private static final Map<String, Worth> CACHE = new HashMap<>();
    /** Set when a result was cut by depth or a loop (so it depends on the path and is not memoised). */
    private static boolean cutFlag;

    /** The adapter sets the data (null: none yet); the cache is cleared. */
    public static void use(Source s) {
        synchronized (ItemWorth.class) { source = s; CACHE.clear(); version++; }
        if (s == null) return;
        for (Runnable r : ON_DATA) {
            try { r.run(); } catch (RuntimeException e) { io.github.mojolowjo.entropybot.Quiet.warn("item data: a listener of the data's arrival failed", e); }
        }
    }

    /** dep-early: run after each {@link #use} with data (the deposit's lookup rebuilt for a main marked before the data was in). */
    private static final java.util.List<Runnable> ON_DATA = new java.util.concurrent.CopyOnWriteArrayList<>();

    /** Adds a listener once (the same object twice is kept once). */
    public static void onData(Runnable r) { if (!ON_DATA.contains(r)) ON_DATA.add(r); }

    public static boolean hasData() { return source != null; }

    private static volatile long version;

    /** station-race (0.39.z17): bumped on every {@link #use} (a new world, a re-read): answers derived from the data are recomputed. */
    public static long version() { return version; }

    static String path(String id) { int i = id.indexOf(':'); return i < 0 ? id : id.substring(i + 1); }

    static String full(String id) { return id.indexOf(':') < 0 ? "minecraft:" + id : id; }

    /** The worth of one item (explicit unknown without data). */
    public static synchronized Worth of(String id) {
        Source s = source;
        if (s == null || id == null) return Worth.unknown("no item data loaded");
        String k = full(id);
        Worth w = CACHE.get(k);
        if (w == null) { cutFlag = false; w = derive(s, k, new HashSet<>(), 0); if (!cutFlag) CACHE.put(k, w); }
        return w;
    }

    /** The worth if known and above 0, else {@code fallback} (the caller's own table). */
    public static double valueOr(String id, double fallback) {
        Worth w = of(id);
        return w.known() && w.value() > 0 ? w.value() : fallback;
    }

    /** What a tool or armour piece is worth: 0 when the data says it is neither (or is unknown). */
    public static double gear(String id) {
        Source s = source;
        if (s == null) return 0;
        Facts f = s.facts(full(id));
        if (f.defence > 0 || f.digSpeed > 0 || f.attack > 0 && f.durability > 0) { Worth w = of(id); return w.known() ? w.value() : 0; }
        return 0;
    }

    /** Food per item (0: not food or unknown). */
    public static double food(String id) {
        Source s = source;
        if (s == null) return 0;
        Facts f = s.facts(full(id));
        return f.nutrition > 0 ? Tuning.get("worth.foodK") * (f.nutrition + f.saturation) : 0;
    }

    /** Energy points (nutrition + saturation) from the data, 0 none. */
    public static double energy(String id) {
        Source s = source;
        if (s == null) return 0;
        if (id == null) return 0;
        Facts f = s.facts(full(id));
        return f.nutrition > 0 ? f.nutrition + f.saturation : 0;
    }

    /** The facts of one item (Facts.NONE without data or for an item the game gives none). */
    public static Facts facts(String id) { Source s = source; return s == null || id == null ? Facts.NONE : s.facts(full(id)); }

    /** Raw -> cooked item ids from the cooking recipes (empty: no data; said once). */
    public static Map<String, String> cooks() {
        Source s = source;
        if (s == null) { warnOnce("cooks", "no cooking recipes loaded (nothing is cookable)"); return Map.of(); }
        return s.cooks();
    }

    /** Nutrition of one item from the game's FOOD component (0 none or unknown). */
    public static double nutrition(String id) {
        Source s = source;
        if (s == null) { warnOnce("food", "no item data loaded: no food is known"); return 0; }
        return s.facts(full(id)).nutrition;
    }

    /** What a tool, armour piece, shield or bow is: it has durability (the game's MAX_DAMAGE component), whatever its name or mod. */
    public static boolean damageable(String id) { Source s = source; return s != null && s.facts(full(id)).durability > 0; }

    /** A block item the game gives hardness to (placeable filler or ore); false without data. */
    public static boolean block(String id) { Source s = source; return s != null && s.facts(full(id)).hardness > 0; }

    /** A held light source that breaks at once (a torch-like item): light emission at or over kit.lightMin and no hardness. */
    public static boolean lightSource(String id) {
        Source s = source;
        if (s == null) return false;
        Facts f = s.facts(full(id));
        return f.light >= Tuning.get("kit.lightMin") && f.hardness <= 0;
    }

    /** True when the game tags the id ({@code logs} = minecraft:logs; {@code c:ores} as written). */
    public static boolean hasTag(String id, String tag) {
        Source s = source;
        if (s == null || id == null || tag == null) return false;
        return s.tags(full(id)).contains(tag.indexOf(':') < 0 ? "minecraft:" + tag : tag);
    }
    /** 0.39.z42: every tag the game gives the id (block and item tags; empty without data). */
    public static Set<String> tagsOf(String id) { Source s = source; return s == null || id == null ? Set.of() : s.tags(full(id)); }

    /** The ids the game tags with {@code tag}, sorted (empty without data: said once). */
    public static List<String> withTag(String tag) {
        Source s = source;
        if (s == null) { warnOnce("tag:" + tag, "no item data loaded: the tag " + tag + " is empty"); return List.of(); }
        List<String> out = new java.util.ArrayList<>(s.withTag(tag.indexOf(':') < 0 ? "minecraft:" + tag : tag));
        java.util.Collections.sort(out);
        return out;
    }
    /** TAG_NEEDS: the item is in the item tag ("namespace:path"; a bare path is minecraft's), the game's tag index. */
    public static boolean isIn(String id, String tag) {
        Source s = source;
        return s != null && id != null && tag != null && s.itemIs(full(id), full(tag));
    }

    /** TAG_NEEDS: the items of an item tag, as a set (no order: the chain never picks a member by its place in a list). */
    public static Set<String> itemsIn(String tag) {
        Source s = source;
        if (s == null) { warnOnce("tag:" + tag, "no item data loaded: the tag " + tag + " is empty"); return Set.of(); }
        return s.itemsInTag(full(tag));
    }

    /** TAG_NEEDS: the item tags of an item (empty without data). */
    public static Set<String> itemTagsOf(String id) { Source s = source; return s == null || id == null ? Set.of() : s.itemTags(full(id)); }

    public static boolean riskyFood(String id) { Source s = source; return s != null && s.riskyFood(full(id)); }
    public static boolean effectFood(String id) { Source s = source; return s != null && s.effectFood(full(id)); }

    /** The recipes that make the item, ingredients one id per piece (empty without data). */
    public static List<Recipe> recipes(String id) { Source s = source; return s == null || id == null ? List.of() : s.recipes(full(id)); }

    /** The raw item a cooking recipe makes this from (null: nothing cooks into it). */
    public static String rawOf(String id) {
        Source s = source;
        if (s == null || id == null) return null;
        String f = full(id);
        for (var e : s.cooks().entrySet()) if (e.getValue().equals(f)) return e.getKey();
        return null;
    }

    /** The first ingredient of the item's cheapest-listed recipe (bread: wheat), or null. */
    public static String firstIngredient(String id) {
        Source s = source;
        if (s == null || id == null) return null;
        for (Recipe r : s.recipes(full(id))) if (!r.inputs().isEmpty()) return r.inputs().get(0);
        return null;
    }
    public static String smeltInput(String result) { Source s = source; return s == null || result == null ? null : s.smeltInput(full(result)); }
    public static boolean needsTable(String id) { Source s = source; return s != null && id != null && s.needsTable(full(id)); }
    public static String oreDropping(String item) { Source s = source; return s == null || item == null ? null : s.oreDropping(full(item)); }

    /** The fish the game's fishing loot gives (empty without loot tables: said once). */
    public static java.util.Set<String> fishingFish() {
        Source s = source;
        if (s == null || s.fishingFish().isEmpty()) { warnOnce("fishing", "no fishing loot loaded: nothing counts as a fish"); return java.util.Set.of(); }
        return s.fishingFish();
    }

    /** The mob kind's facts from the game (null: no data for it, or no data loaded). */
    public static Mob mob(String id) { Source s = source; return s == null || id == null ? null : s.mob(full(id)); }
    public static boolean keptInCraft(String id) { Source s = source; return s != null && id != null && s.keptInCraft(full(id)); }
    public static boolean shield(String id) { Source s = source; return s != null && s.shield(full(id)); }

    /** Mob id -> the food its loot table drops (empty without data: said once). */
    public static Map<String, String> mobFood() {
        Source s = source;
        if (s == null || s.mobFood().isEmpty()) { warnOnce("mobFood", "no mob loot tables loaded: no animal is known as food"); return Map.of(); }
        return s.mobFood();
    }
    public static boolean junkFood(String id) { Source s = source; return s != null && s.junkFood(full(id)); }
    public static boolean plank(String id) { Source s = source; return s != null && s.plank(full(id)); }
    public static boolean station(String id) { Source s = source; return s != null && s.station(full(id)); }
    /** A block whose block entity holds items: YES; NO; NOT_LOADED while the item data is not in (rule 15: never "no"). */
    public enum Container { YES, NO, NOT_LOADED }

    /**
     * deposit-goal review 7 (point 1, rules 15 and 23): the one three-state reader of "is this block a container". Every
     * reader of the fact goes through here (MainChest.ofBlock, DepositLeg's gone check, OwnStations.pickUp, the boolean
     * {@link #container} below), so a chest read at join or during a recipe reload is not known, never "no container".
     */
    public static Container containerOf(String id) {
        Source s = source;
        if (s == null) return Container.NOT_LOADED;
        return id != null && s.container(full(id)) ? Container.YES : Container.NO;
    }

    /** {@link #containerOf} is YES (callers that only ask "known to be a container"; not loaded is false here). */
    public static boolean container(String id) { return containerOf(id) == Container.YES; }
    public static boolean stoneLike(String id) { Source s = source; return s != null && s.stoneLike(full(id)); }

    /** The item's block is a full cube (the game's collision shape; repeat run 2026-11-22: a banner handed to Baritone as filler). */
    public static boolean fullCube(String id) { Source s = source; return s != null && s.fullCube(full(id)); }

    /** The items a furnace makes, from the recipes (empty: none loaded; the caller keeps its list). */
    public static List<String> smelts() {
        Source s = source;
        return s == null ? List.of() : s.smeltResults();
    }

    /** A sub-result: the memo first; stored only when no depth/loop cut is inside it. */
    private static Worth sub(Source s, String id, Set<String> path, int depth) {
        Worth c = CACHE.get(id);
        if (c != null) return c;
        boolean outer = cutFlag;
        cutFlag = false;
        Worth w = derive(s, id, path, depth);
        if (!cutFlag) CACHE.put(id, w);
        cutFlag |= outer;
        return w;
    }

    static Worth derive(Source s, String id, Set<String> path, int depth) {
        Facts f = s.facts(id);
        String n = path(id);
        if (f.defence > 0) {
            double v = cap(Tuning.get("worth.armourK") * (f.defence + 2 * f.toughness));
            return Worth.of(v, String.format(Locale.ROOT, "armour %.1f x (defence %.0f + 2 x toughness %.0f) = %.1f", Tuning.get("worth.armourK"), f.defence, f.toughness, v));
        }
        if (f.digSpeed > 0) {
            double rw = roleWeight(f.role);
            double v = cap(Tuning.get("worth.toolK") * Math.pow(f.digSpeed, Tuning.get("worth.speedPow")) * (1 + f.digLevel) * Math.log(1 + f.durability) * rw);
            return Worth.of(v, String.format(Locale.ROOT, "%s: %.2f x speed %.1f^%.2f x (1 + level %d) x ln(1 + durability %.0f) x role %.2f = %.1f",
                    f.role == Role.OTHER ? "tool" : f.role.name().toLowerCase(Locale.ROOT), Tuning.get("worth.toolK"), f.digSpeed, Tuning.get("worth.speedPow"), f.digLevel, f.durability, rw, v));
        }
        if (f.attack > 0 && f.durability > 0) {
            double v = cap(Tuning.get("worth.weaponK") * f.attack * f.attack * Math.log(1 + f.durability));
            return Worth.of(v, String.format(Locale.ROOT, "weapon: %.3f x attack %.1f^2 x ln(1 + durability %.0f) = %.1f", Tuning.get("worth.weaponK"), f.attack, f.durability, v));
        }
        if (f.nutrition > 0) {
            double v = cap(Tuning.get("worth.foodK") * (f.nutrition + f.saturation));
            return Worth.of(v, String.format(Locale.ROOT, "food: %.2f x (nutrition %.0f + saturation %.1f) = %.2f", Tuning.get("worth.foodK"), f.nutrition, f.saturation, v));
        }
        if (f.hardness > 0 || f.light > 0) {
            double v = cap(Tuning.get("worth.hardK") * f.hardness + Tuning.get("worth.lightK") * f.light);
            if (s.ore(id)) v = cap(v * Tuning.get("worth.oreK"));
            return Worth.of(v, String.format(Locale.ROOT, "block: %.3f x hardness %.1f + %.3f x light %d = %.3f", Tuning.get("worth.hardK"), f.hardness, Tuning.get("worth.lightK"), f.light, v));
        }
        // a recipe only
        if (depth >= (int) Tuning.get("worth.depth")) { cutFlag = true; return Worth.unknown(n + ": recipe chain deeper than " + (int) Tuning.get("worth.depth")); }
        if (!path.add(id)) { cutFlag = true; return Worth.unknown(n + ": its recipe loops back to itself"); }
        try {
            Worth best = null;
            String lastWhy = n + ": no facts and no recipe in the game's data";
            for (Recipe r : s.recipes(id)) {
                if (uncraft(s, id, r)) { lastWhy = n + ": only an uncrafting recipe (from its storage block)"; continue; }
                double sum = 0;
                StringBuilder sb = new StringBuilder();
                String bad = null;
                for (String in : r.inputs()) {
                    Worth iw;
                    if (path.contains(full(in))) { cutFlag = true; iw = Worth.unknown(path(in) + " loops"); }
                    else iw = sub(s, full(in), path, depth + 1);
                    if (!iw.known()) { bad = iw.why(); break; }
                    sum += iw.value();
                    sb.append(sb.length() == 0 ? "" : " + ").append(path(in)).append(' ').append(String.format(Locale.ROOT, "%.2f", iw.value()));
                }
                if (bad != null) { lastWhy = n + ": recipe input unknown (" + bad + ")"; continue; }
                double m = Tuning.get("worth.margin");
                double v = Math.max(Tuning.get("worth.floor"), cap(sum * (1 + m) / Math.max(1, r.outCount())));
                if (best == null || v < best.value()) best = Worth.of(v, String.format(Locale.ROOT, "recipe: (%s) x (1 + margin %.2f) / %d = %.3f", sb, m, Math.max(1, r.outCount()), v));
            }
            return best != null ? best : Worth.unknown(lastWhy);
        } finally { path.remove(id); }
    }

    /** One term never passes worth.cap (about 3x a diamond pickaxe): a modded attack 50 cannot swamp the scale. */
    static double cap(double v) { return Math.min(v, Tuning.get("worth.cap")); }

    /** True when a recipe is an uncrafting: every input has its own recipe back from this output (ingot from its block, nuggets). */
    static boolean uncraft(Source s, String id, Recipe r) {
        for (String in : r.inputs()) {
            boolean back = false;
            for (Recipe q : s.recipes(full(in))) {
                boolean all = !q.inputs().isEmpty();
                for (String x : q.inputs()) if (!full(x).equals(id)) all = false;
                if (all) { back = true; break; }
            }
            if (!back) return false;
        }
        return true;
    }

    static double roleWeight(Role role) {
        return switch (role == null ? Role.OTHER : role) {
            case PICKAXE -> Tuning.get("worth.role.pickaxe");
            case AXE -> Tuning.get("worth.role.axe");
            case SHOVEL -> Tuning.get("worth.role.shovel");
            case HOE -> Tuning.get("worth.role.hoe");
            case WEAPON, OTHER -> Tuning.get("worth.role.other");
        };
    }

    /** The terms for {@code aa worth <item>}. */
    public static String explain(String id) {
        Worth w = of(id);
        return path(full(id)) + ": " + (w.known() ? String.format(Locale.ROOT, "%.3f", w.value()) : "UNKNOWN") + " - " + w.why()
                + (w.known() ? "" : " (the caller's fallback table applies)");
    }
}




