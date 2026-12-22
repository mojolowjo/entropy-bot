package io.github.mojolowjo.entropybot.engine;

import io.github.mojolowjo.entropybot.aa.brain.Tuning;

import io.github.mojolowjo.entropybot.Quiet;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import io.github.mojolowjo.entropybot.commands.GoalWalk;
import io.github.mojolowjo.entropybot.commands.HuntChase;
import io.github.mojolowjo.entropybot.events.EventRing;
import io.github.mojolowjo.entropybot.memory.Knowledge;
import io.github.mojolowjo.entropybot.nav.drive.HeadTurn;
import io.github.mojolowjo.entropybot.nav.search.goals.GoalNear;
import io.github.mojolowjo.entropybot.threat.ThreatRuntime;

import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.SwordItem;
import org.slf4j.Logger;

/**
 * The bot's body watch, once the reflexes went (m0j 2026-11-28, to-do/no-reflexes.md: "remove the reflexes, all at
 * once; the brain decides, the movement system moves"). No swim-up, lava or fire escape, creeper flee, hit back,
 * eating on its own, respawn or leaving a denied dimension: nothing here starts on its own. What stays:
 * <ul>
 * <li>the facts: the damage log (HitWatch), who hit the bot (Hostility, {@link #recentlyHurt()}) and the 1 Hz reach
 * search (ThreatRuntime), read by AA's danger desire and {@code aa status};</li>
 * <li>the owner's {@code pillar} ({@link DangerMoves});</li>
 * <li>the hands for what someone asked for: a forced attack ({@link #attack}, {@link #forceAttack}: the owner's verb,
 * AA's attack step) and a meal ({@link #eat}: the eat verb, AA's Eat step).</li>
 * </ul>
 * While one of those runs {@link #hold()} is true and the jobs hold still. Walking is one {@link OwnWalk} of our nav.
 * The class keeps its old name so its 30-odd callers need no change. Not pure (the game side); the rules it uses are
 * tested in ReflexRulesTest, HostileRulesTest and ReflexesGoneTest. Loader notes: vanilla LocalPlayer, entities,
 * MultiPlayerGameMode.attack/useItem, the use key.
 */
public final class Reflexes {
    private static final Logger LOG = LogUtils.getLogger();

    /** EATING / FIGHTING: an asked-for meal or attack runs; RETREATING: the owner's pillar runs (DangerMoves). FLEEING is
     *  kept for the callers that test for it; nothing sets it any more. */
    public enum Reflex { NONE, EATING, FIGHTING, FLEEING, RETREATING }

    /** A remembered spot from the bridge's notes (the base, the /home landing). */
    public record Place(int x, int y, int z, String dim) {
        static Place of(JsonObject o) {
            if (o == null || !o.has("x") || !o.has("y") || !o.has("z")) return null;
            return new Place(o.get("x").getAsInt(), o.get("y").getAsInt(), o.get("z").getAsInt(),
                    o.has("dim") ? o.get("dim").getAsString() : "minecraft:overworld");
        }
    }

    /** kind: why it counts (HostileRules). */
    private record Threat(Entity e, double d, String id, boolean creeper, HostileRules.Kind kind) {}

    private final EventRing events;
    /** The walk of the fight or the pillar; one at a time, as only one of them runs. */
    private final OwnWalk walk = new OwnWalk();
    /** The fight's walks to a mob that moves (the hunt's own rule). */
    private HuntChase chase = new HuntChase();
    private long now;
    private boolean defence = true;
    private Reflex reflex = Reflex.NONE;
    private String target;
    private double targetDist;
    private boolean urgent;
    private float lastHealth = 20;
    private long hurtTick = -10000;  // structural: a time long ago (sentinel)
    private int errors;
    // eating
    private int eatTicks, bites, eatStartFood;
    private boolean eatRequested, noFood;
    private long eatCooldownUntil;
    // the base and the /home landing (Commands.pushPlaces)
    private volatile Place base, home;
    private boolean deathSaid;
    private final List<String> whispers = new java.util.ArrayList<>();
    /** The owner's pillar (engine.DangerMoves). */
    public final DangerMoves moves;

    public Reflexes(EventRing events, Knowledge knowledge) {
        this.events = events;
        this.moves = new DangerMoves(events, walk);
    }

    // ---- attack <entityId> | nearest (C1, 0.20.5): one forced fight through the same reflex loop ----
    static double forcedRange() { return Tuning.get("reflexes.forcedRange"); }
    static long forcedTicks() { return Tuning.l("reflexes.forcedTicks"); }  // 30 s
    private int forcedId = -1;
    private long forcedUntil;
    private String forcedName;

    /**
     * The owner points the bot at one mob (the companion's point key on a monster). Same rules as the defence:
     * {@link Hostility#mayAttack} and a counted kind, never a player or a pet. The fight ends when it dies, moves out of
     * {@link #FORCED_RANGE} or 30 s pass; the end is whispered.
     */
    public String attack(String arg) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return "error: not in a world";
        String a = arg == null ? "" : arg.trim().toLowerCase(java.util.Locale.ROOT);
        Entity e = null;
        if (a.isEmpty() || a.equals("nearest")) {
            double best = Double.MAX_VALUE;
            for (Entity c : mc.level.entitiesForRendering()) {
                if (c == p || !(c instanceof LivingEntity le) || !le.isAlive() || !Hostility.mayAttack(c)) continue;
                if (!Hostility.INSTANCE.kind(c, true).counts()) continue;
                double d = p.distanceTo(c);
                if (d <= forcedRange() && d < best) { best = d; e = c; }
            }
            if (e == null) return "no monster within " + (int) forcedRange() + " blocks";
        } else {
            int id;
            try { id = Integer.parseInt(a); } catch (NumberFormatException ex) { return "usage: attack <entityId> | nearest"; }
            e = mc.level.getEntity(id);
            if (e == null) return "error: I can't see entity " + id + " (too far for me, or gone)";
        }
        String name = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
        if (e instanceof net.minecraft.world.entity.player.Player) return "error: I never attack players";
        if (!(e instanceof LivingEntity le) || !le.isAlive()) return "error: that " + name + " isn't alive";
        if (!Hostility.mayAttack(e) || !Hostility.INSTANCE.kind(e, true).counts())
            return "error: I won't attack a " + name + " (not a monster, or tamed/owned)";
        double d = p.distanceTo(e);
        if (d > forcedRange()) return "error: the " + name + " is " + Math.round(d) + " blocks away (" + (int) forcedRange() + " at most)";
        forcedId = e.getId();
        forcedName = name;
        now = io.github.mojolowjo.entropybot.Core.INSTANCE.tick();                    // this clock stood still while a walk drove: the 30 s were over at once
        forcedUntil = now + forcedTicks();
        forcedAnyway = false;
        events.push("reflex", "attack " + name + " #" + forcedId, null);
        return "attacking the " + name + " (" + Math.round(d) + " blocks away)";
    }

    private boolean forcedAnyway;

    /** V1b: "stop" ends a forced attack too. */
    public void stopAttack() {
        moves.stop("stopped by the owner");       // AA_CLEANUP 4
        forcedId = -1;
        forcedAnyway = false;
    }

    /** The hunt has what it was for: only its own attack ends, never the owner's or a pillar. */
    public void endAttack(int entityId) {
        if (forcedId != entityId) return;
        forcedId = -1;
        forcedAnyway = false;
    }

    /** V1b: the forced target the attack rules let through (a player with defence players on). */
    private boolean forcedAllows(Entity e) { return forcedAnyway && e != null && e.getId() == forcedId; }

    /**
     * V1b: attack this entity (the verb's AttackRules said go: a passive mob confirmed, or a player with defence players
     * on). Same fight loop and end rules as {@link #attack}; the may-attack check is skipped for it.
     */
    public String forceAttack(Entity e, String name) {
        LocalPlayer p = Minecraft.getInstance().player;
        if (p == null || e == null) return "error: not in a world";
        double d = p.distanceTo(e);
        if (d > forcedRange()) return "error: the " + name + " is " + Math.round(d) + " blocks away (" + (int) forcedRange() + " at most)";
        forcedId = e.getId();
        forcedName = name;
        now = io.github.mojolowjo.entropybot.Core.INSTANCE.tick();                    // this clock stood still while a walk drove: the 30 s were over at once
        forcedUntil = now + forcedTicks();
        forcedAnyway = true;
        events.push("reflex", "attack " + name + " #" + forcedId + " (rules: go)", null);
        return "ok: attacking the " + name + " (" + Math.round(d) + " blocks away)";
    }

    /** The forced target as a threat, or null (none, or it just ended: then the end is whispered). */
    private Threat forcedThreat(LocalPlayer p, Minecraft mc) {
        if (forcedId < 0) return null;
        Entity e = mc.level.getEntity(forcedId);
        String end = null;
        if (e == null) end = "lost the " + forcedName + " (gone from view)";
        else if (!e.isAlive()) end = "killed a " + forcedName;
        else if (p.distanceTo(e) > forcedRange()) end = "lost the " + forcedName + " (out of range)";
        else if (now > forcedUntil) end = "gave up on the " + forcedName + " (30 s)";
        else if (!forcedAnyway && !Hostility.mayAttack(e)) end = "stopped: the " + forcedName + " may not be attacked";
        if (end != null) {
            forcedId = -1;
            forcedAnyway = false;
            whisper(end);
            return null;
        }
        return new Threat(e, p.distanceTo(e), forcedName, e instanceof Creeper, HostileRules.Kind.ENEMY);
    }

    private synchronized void whisper(String s) { whispers.add(s); }

    /** What the reflexes want whispered to the owner (an explosion near the bot), taken once. */
    public synchronized List<String> takeWhispers() {
        if (whispers.isEmpty()) return List.of();
        List<String> out = List.copyOf(whispers);
        whispers.clear();
        return out;
    }

    public boolean hold() { return reflex != Reflex.NONE || moves.active(); }

    /** Off-baritone step 7: the walk our nav drives now is the fight's or the pillar's, so they are ticked while it goes. */
    public boolean walking() { return hold() && walk.going(); }

    /** A trip of this name is the fight's or the pillar's own, not one that takes the body from them. */
    public boolean owns(String trip) { return walk.owns(trip); }

    /**
     * Steering S4: another trip (an owner's {@code aa nav go}, the way up to air) takes over from an asked-for fight or meal
     * or a danger move. It settles, its walk stops, and Core skips this tick until the trip ends. Returns what was running.
     */
    public String yieldToNav(String why) {
        String was = reflex().name().toLowerCase();
        settle(why);
        moves.stop(why);
        return was;
    }

    /** AA_CLEANUP 4: RETREATING while a danger move runs (the jobs hold; AA does not count it as its danger pause). */
    public Reflex reflex() { return reflex == Reflex.NONE && moves.active() ? Reflex.RETREATING : reflex; }

    /** 0.24.3: a forced attack (attack / hunt) is still on. */
    public boolean forcing() { return forcedId >= 0; }

    /** 0.30.6: something in the bag the bot would eat now (raw beef counts; raw chicken does not). */
    public boolean canEat(LocalPlayer p) { return p != null && bestFood(p) >= 0; }

    public void setDefence(boolean on) {
        defence = on;
        if (!on && (reflex == Reflex.FIGHTING || reflex == Reflex.FLEEING)) settle("self-defence off");
    }

    public boolean defence() { return defence; }

    /** {"base":{x,y,z,dim},"home":{x,y,z,dim}} from the bridge's notes; either may be missing. */
    public String setPlaces(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        base = o.has("base") && o.get("base").isJsonObject() ? Place.of(o.getAsJsonObject("base")) : null;
        home = o.has("home") && o.get("home").isJsonObject() ? Place.of(o.getAsJsonObject("home")) : null;
        return "ok: base " + (base == null ? "none" : base.x + " " + base.y + " " + base.z) + ", home " + (home == null ? "none" : home.x + " " + home.y + " " + home.z);
    }

    /** The "eat" verb and AA's Eat step: eat now if hungry at all (nothing eats on its own any more). */
    public String eat() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null) return "error: not in a world";
        if (reflex == Reflex.EATING) return "error: already eating";
        if (reflex != Reflex.NONE) return "error: busy " + statusText() + " - I will eat after";
        if (!p.getFoodData().needsFood()) return "error: not hungry (food " + p.getFoodData().getFoodLevel() + "/20)";
        eatRequested = true;
        eatCooldownUntil = 0;
        if (bestFood(p) >= 0) return "started: eating";
        eatRequested = false;
        // AA_CLEANUP 4: the food run went (aa-food fetches food under AA)
        return "error: no food in my inventory - bring me food, or aa on (aa-food gets some)";
    }

    public JsonObject status() {
        JsonObject o = new JsonObject();
        o.addProperty("reflex", reflex.name().toLowerCase());
        o.addProperty("reflexes", "removed (2026-11-28)");
        o.addProperty("status", statusText());
        o.addProperty("on", defence);
        if (target != null) {
            o.addProperty("target", target);
            o.addProperty("dist", Math.round(targetDist * 10) / 10.0);  // structural: rounded to one decimal for the text
        }
        o.addProperty("urgent", urgent);
        o.addProperty("noFood", noFood);
        try {
            o.add("threat", ThreatRuntime.INSTANCE.status());      // B2: grid ok|fallback, ms a second
        } catch (RuntimeException caught) { Quiet.warn("Reflexes.status failed, carrying on with the fallback", caught); }
        return o;
    }

    private String statusText() {
        return switch (reflex) {
            case NONE -> moves.active() ? moves.doing() : "none";
            case EATING -> "eating";
            case FIGHTING -> "fighting " + target;
            case FLEEING -> "avoiding a " + target;
            case RETREATING -> moves.doing();
        };
    }

    /** aa status / check: the reflexes are gone, and what still runs. */
    public static String line() { return "reflexes: removed (2026-11-28): nothing starts on its own; facts, AA's danger moves and asked-for attack/eat run"; }

    /** Once per client tick. Never throws. */
    public void tick(long tick) {
        try {
            now = tick;
            moves.time(tick);      // 0.38.b9: the verbs start moves on the current clock
            step();
        } catch (Throwable t) {
            errors++;
            if (errors <= 5 || errors % 1200 == 0) LOG.error("[entropybot] reflex error #{}: {}", errors, t.toString());  // structural: log throttle: only the first few errors are logged
            try { settle("error"); } catch (Throwable caught) { Quiet.warn("Reflexes.tick failed, carrying on with the fallback", caught); }
        }
    }

    private void step() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            if (reflex != Reflex.NONE) settle("left the world");
            moves.stop("left the world");
            return;
        }
        io.github.mojolowjo.entropybot.threat.HitWatch.INSTANCE.observe(p);     // 0.24.4 damage log
        if (p.isDeadOrDying()) {
            if (!deathSaid) {
                deathSaid = true;
                if (reflex != Reflex.NONE) settle("died");
                moves.stop("died");
                events.push("reflex", "died at " + p.getBlockX() + " " + p.getBlockY() + " " + p.getBlockZ(), null);
                LOG.info("[entropybot] the bot died at {} {} {}: nothing respawns it (the reflexes are gone, m0j 2026-11-28); it stays on the death screen",
                        p.getBlockX(), p.getBlockY(), p.getBlockZ());
            }
            return;
        }
        deathSaid = false;
        Hostility.INSTANCE.ensureLoaded();             // 0.19.1: defence.json, once (never throws)
        float hp = p.getHealth();
        if (hp < lastHealth - 0.5f) hurtTick = now;
        if (Hostility.INSTANCE.observe(p, now)) hurtTick = now;    // a hit by a mob, even one absorption took
        lastHealth = hp;
        boolean hurt = now - hurtTick < ReflexRules.hurtTicks();
        ThreatRuntime.INSTANCE.tick(mc, p, now, hurt);     // B2: 1 Hz reach search
        if (moves.active()) {                               // AA's danger moves are AA's
            if (reflex == Reflex.FIGHTING) chase = new HuntChase();      // the pillar took the fight's walk: it starts afresh after
            moves.tick(mc, p, now);
            return;
        }
        // what someone asked for: a forced attack (the owner's attack verb, AA's attack step), then a meal (the eat verb,
        // AA's Eat step)
        Threat ft = forcedThreat(p, mc);
        if (ft != null) {
            if (reflex == Reflex.EATING) stopEating(mc, "interrupted by a " + ft.id);
            target = ft.id;
            targetDist = ft.d;
            urgent = hurt || ft.d < ReflexRules.urgent();
            fight(mc, p, ft);
            return;
        }
        if (reflex == Reflex.FIGHTING || reflex == Reflex.FLEEING) settle("the asked-for fight ended");
        if (reflex == Reflex.EATING) {
            eatStep(mc, p);
            return;
        }
        if (eatRequested && now >= eatCooldownUntil && mc.screen == null && p.containerMenu == p.inventoryMenu && p.getFoodData().needsFood())
            startEating(mc, p);
    }

    /** Lets go of the use key the eat reflex holds (settle, the owner's stop). */
    public void releaseUse() { Minecraft.getInstance().options.keyUse.setDown(false); }

    private void settle(String why) {
        if (reflex == Reflex.EATING) releaseUse();
        if (reflex != Reflex.NONE) events.push("reflex", "done " + reflex.name().toLowerCase() + ": " + why, null);
        reflex = Reflex.NONE;
        target = null;
        urgent = false;
        chase = new HuntChase();
        if (!moves.active()) walk.stop(why);
    }

    // ---- fighting (asked for) ----

    /** Whether the bot was hit in the last {@link ReflexRules#HURT_TICKS} (for debug mobs). */
    public boolean recentlyHurt() {
        return now - hurtTick < ReflexRules.hurtTicks();
    }

    private void begin(Reflex r, Minecraft mc, String line) {
        if (reflex == r) return;
        reflex = r;
        events.push("reflex", line, null);
    }

    private void fight(Minecraft mc, LocalPlayer p, Threat t) {
        begin(Reflex.FIGHTING, mc, "fighting " + t.id);
        if (t.d <= ReflexRules.reach()) {
            walk.stop("the " + t.id + " is in reach");
            chase.stop();
            holdWeapon(mc, p);
            var eye = t.e.getEyePosition();
            HeadTurn.toward(p, eye.x, eye.y, eye.z);
            if (p.getAttackStrengthScale(0f) >= 0.9f && (Hostility.mayAttack(t.e) || forcedAllows(t.e))) {     // never a player or a pet (0.19.1)  // game fact: a swing at 90% attack strength or more is a full hit
                mc.gameMode.attack(p, t.e);
                p.swing(InteractionHand.MAIN_HAND);
            }
            return;
        }
        // close the distance (skeletons shoot from range); while it walks our nav has the head and the hand
        switch (chase.next(t.e.getId(), new int[]{t.e.getBlockX(), t.e.getBlockY(), t.e.getBlockZ()}, walk.going(), walk.end())) {
            case ASK -> walk.start(p, GoalWalk.Ask.to(new GoalNear(t.e.blockPosition(), chase.near())), "fight, to the " + t.id);
            case SKIP -> {
                forcedId = -1;
                forcedAnyway = false;
                whisper("gave up on the " + t.id + chase.words());
                settle("could not get to the " + t.id + chase.words());
            }
            case GO_ON -> { }
        }
    }

    /** The best sword (else axe) into the hand: its laid-out hotbar slot (package B), else the selected one. */
    private static void holdWeapon(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        int best = -1, bestRank = 0;
        for (int i = 0; i < 36; i++) {  // game fact: the player inventory has 36 slots (hotbar is slots 0-8)
            ItemStack s = inv.getItem(i);
            int rank = s.getItem() instanceof SwordItem ? 2 : s.getItem() instanceof AxeItem ? 1 : 0;
            if (rank > bestRank) { bestRank = rank; best = i; }
        }
        if (best < 0 || best == inv.selected) return;
        Hotbar.toHand(mc, p, best);
    }

    // ---- eating ----

    /** The inventory slot of the best food to eat now, or -1. */
    private int bestFood(LocalPlayer p) {
        var inv = p.getInventory();
        int best = -1, bestScore = -1;
        for (int i = 0; i < 36; i++) {  // game fact: the player inventory has 36 slots (hotbar is slots 0-8)
            int sc = foodScore(inv.getItem(i), p.getHealth());
            // the hotbar first when it's as good: no inventory click needed
            if (sc > bestScore || (sc == bestScore && sc >= 0 && i < 9 && best >= 9)) { bestScore = sc; best = i; }  // game fact: the hotbar is inventory slots 0-8
        }
        return bestScore < 0 ? -1 : best;
    }

    static int foodScore(ItemStack s, float health) {
        if (s.isEmpty()) return -1;
        FoodProperties f = s.get(DataComponents.FOOD);
        if (f == null) return -1;
        boolean harmful = false;
        for (FoodProperties.PossibleEffect pe : f.effects()) {
            if (pe.effect().getEffect().value().getCategory() == MobEffectCategory.HARMFUL) harmful = true;
        }
        return ReflexRules.foodScore(BuiltInRegistries.ITEM.getKey(s.getItem()).toString(), f.nutrition(), f.saturation(), harmful, health);
    }

    /** Puts the best food in the hand (its laid-out hotbar slot, package B, else the selected one); false when there is none. */
    private boolean holdFood(Minecraft mc, LocalPlayer p) {
        var inv = p.getInventory();
        int slot = bestFood(p);
        if (slot < 0) return false;
        if (slot == inv.selected) return true;
        return Hotbar.toHand(mc, p, slot);
    }

    private void startEating(Minecraft mc, LocalPlayer p) {
        if (!holdFood(mc, p)) {
            // nothing to eat on board: tell the owner (once); the ask ends (AA_CLEANUP 4: aa-food fetches food)
            if (!noFood) events.push("reflex", "out of food (food " + p.getFoodData().getFoodLevel() + "/20)", null);
            noFood = true;
            eatRequested = false;
            eatCooldownUntil = now + Tuning.i("reflexes.eatCoolTicks");
            return;
        }
        noFood = false;
        reflex = Reflex.EATING;
        eatTicks = 0;
        bites = 0;
        eatStartFood = p.getFoodData().getFoodLevel();
        events.push("reflex", "eating (food " + eatStartFood + "/20)", null);
    }

    private void eatStep(Minecraft mc, LocalPlayer p) {
        eatTicks++;
        if (eatTicks == 2) {
            // holding the use key alone doesn't start eating while the window is unfocused: start it directly
            if (!holdFood(mc, p)) {
                finishEating(mc, p, "ran out of food");
                return;
            }
            mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        }
        mc.options.keyUse.setDown(eatTicks >= Tuning.i("reflexes.eatUseFrom") && eatTicks < Tuning.i("reflexes.eatUseTo"));
        if (eatTicks > Tuning.i("reflexes.eatCheckTicks") && !p.isUsingItem()) {
            bites++;
            // aa-food: the next bite only while it is not wasted (or the owner asked)
            if (p.getFoodData().needsFood() && bites < Tuning.i("reflexes.bitesMax") && eatRequested) {
                eatTicks = 0;
                return;
            }
            finishEating(mc, p, "full");
        } else if (eatTicks > Tuning.i("reflexes.eatMaxTicks")) {
            eatCooldownUntil = now + Tuning.i("reflexes.eatDoneCoolTicks");
            finishEating(mc, p, "could not eat");
        }
    }

    private void finishEating(Minecraft mc, LocalPlayer p, String why) {
        eatRequested = false;
        settle("ate (food " + eatStartFood + " -> " + p.getFoodData().getFoodLevel() + "/20, " + why + ")");
    }

    private void stopEating(Minecraft mc, String why) {
        eatRequested = false;
        settle(why);
    }

}
