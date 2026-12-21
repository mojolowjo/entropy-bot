package io.github.mojolowjo.entropybot.save;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Save points (plans/save-points.md section 4): the ONE list of the bot's memory. Every changeable field of every class that
 * holds brain memory has a label:
 * <ul>
 * <li>{@link Kind#SAVED}: written to state.json and put back;</li>
 * <li>{@link Kind#REBUILT}: made again after a load from the game, the bot's own files or the new code (recipes, chunk reads,
 * walk prices, planner answers): saving it would test the old code's answers;</li>
 * <li>{@link Kind#DROPPED}: gone with the plan, the search or the log memo it belonged to.</li>
 * </ul>
 * SavePartsTest fails the build when a class here has a changeable field with no label: add the new field to the line it
 * belongs on. A class listed with {@link #part} has only the named fields as brain memory (the rest is the hands').
 *
 * <p>Pure (JUnit: SavePartsTest). Loader notes: none.
 */
public final class SaveParts {
    private SaveParts() {}

    public enum Kind { SAVED, REBUILT, DROPPED }

    private static final Map<String, Map<String, Kind>> LABELS = new LinkedHashMap<>();
    private static final Set<String> PARTIAL = new java.util.HashSet<>();
    /** The constructor's fields, in its order (its final fields), for a class made again on a load. */
    private static final Map<String, List<String>> MADE = new LinkedHashMap<>();

    private static void cls(String name, String saved, String rebuilt, String dropped) {
        Map<String, Kind> m = LABELS.computeIfAbsent(name, k -> new LinkedHashMap<>());
        put(m, name, saved, Kind.SAVED);
        put(m, name, rebuilt, Kind.REBUILT);
        put(m, name, dropped, Kind.DROPPED);
    }

    private static void put(Map<String, Kind> m, String cls, String names, Kind k) {
        for (String n : names.trim().split("\\s+"))
            if (!n.isEmpty() && m.put(n, k) != null) throw new IllegalStateException(cls + "." + n + " has two labels");
    }

    /** Only these fields of the class are brain memory. */
    private static void part(String name, String saved) {
        cls(name, saved, "", "");
        PARTIAL.add(name);
    }

    static {
        // ---- the order line, the helper on top, the judge ----
        cls("aa.judge.TaskStack", "orders helper helperWhy", "", "");
        cls("aa.judge.CutCounter", "counts snap needSnap sawMid stepDone", "", "");
        cls("aa.judge.Deaths", "perOrder", "", "");
        cls("aa.judge.HeartLoss", "window trail hazards last lastDropAt firing target", "", "");
        cls("aa.judge.HazardCells", "cells", "", "");
        cls("aa.brain.Failures", "map", "", "");
        cls("aa.brain.Brain",
                "stack cuts failures pausedWhy lineDone cleaned toldAt safeRestUntil safeFails saidSpent warnedFor helperRestUntil healRestUntil toolRestUntil"
                        + " wasStepEnd askedAt fullBag fullFor wearPicks wearOrder wearLeft wearAt toolHelperId toolHelperDrop warnedHeart warnedTool prevTickForWear"
                        + " healEnded healFrom healFailedFor toolTriesFor toolTries picks stuck",
                "desires lastScored lastLine stats optionOf deathLine judgeFacts stepEnd toolHelper toolHelperEnded",
                "running startedAt lastProgressAt lastMoveAt lastTickAt moveSig taskSeen sig picked bornAt probeLast probeAt");
        // ---- the orders ----
        cls("aa.brain.Goals$Goal",
                "r n prio given parked depositWeighed depositHeld depositTook depositMissed depositOwedShort deposit line strip depositGoal helper chestHeld depositPut"
                        + " depositPutsAtStart replans sourceReplans sources back sparesSaid switches repriceSwitches stepsChanged loopPark park wakeSaid looked lookAround tries"
                        + " triedOn batch met climbRetried awayLeg parkedAtMs waitEnded waitEndedAtMs",
                "owedNone",
                "pricedS pricedAtMs pricedExplore pricedWay stepSeconds loopAttempt playbookSteps legStarts playbookRun wakeAsked");
        cls("aa.brain.Goals$Finished", "key ids n group order", "", "");
        cls("aa.brain.Goals", "STRIPS_DONE exploreBareAtMs", "stripProgress stripDeposits", "");
        cls("aa.brain.LineDeposits", "lineOpen lineEnded lineSerial due dueLine wayLine way onWay wayOrders wayCut putsReached", "", "");
        cls("aa.brain.MainChestHold", "hold", "", "notKnownSaid");
        // ---- what is held back, and why ----
        cls("aa.brain.WorldFacts", "map said", "", "");
        cls("aa.brain.WorldFacts$Entry", "rec in", "", "");
        cls("aa.brain.StationHolds", "holds back", "", "");
        cls("aa.moves.TakeHolds", "holds", "", "");
        cls("aa.moves.BandHold", "ENDS HELD", "", "");
        cls("guard.RefusedBreaks", "map pending foldedLines foldedCount", "capOverride", "");
        cls("guard.RefusedBreaks$Rec", "block reason count told", "", "");
        part("commands.Mining", "FROZEN");
        part("commands.PlannerPort", "version");         // the answers' numbers go on from the save's: an order's tries compare with them
        // ---- the runtime's own ----
        cls("commands.AaRuntime",
                "lineDeposits chestHold heartLoss lastFallDistance heartLossDim materialSeen notes deaths death aliveSinceMs respawnAsked batchSerial runDead",
                // the game's facts, caches and the wiring
                "c tree bb tracer slow sensed sensedTick wayMem plannerWorker planner foodCache foodCacheAt downsCache furnaceMemo downsKey downsAt downsTtl caveTickAt"
                        + " whereKey wherePlacers whereFacts roomCells roomDim DENSITIES dimBiomes cacheLevel levelSerial dimFeaturesKey dimFeaturesCache biomeColumn"
                        + " savedFreeLook savedRandomLooking savedRandomLooking113 savedSmoothLook savedSmoothTicks toolSmoother runner put seenAsk itemData treeRecipes"
                        + " treeCheckedAt statsSavedAt haveAt statsLoaded treeError tuningFor catalog catalogWorld catalogTried lootReader lootFailed itemWorthSrc columnKey"
                        + " columnCache lootPassive knownDue miningTiersWarned buildsDue",
                // the running task's, the log's
                "runStartMs runPicks runStuckHalts runDeaths runMarks runSwitches0 runPointless0 runPreempts0 seq current currentChain lastEnd progress escapeOpt lastRestoreWork"
                        + " lastStep lastJobStatus lastBag lastPos escapePending escapeWay escapeFail escapeJob escapes heldUntil lastSnapshotAt lastErrorAt errorsThisMinute"
                        + " minuteStart errors lastError offReason decisionLines aaTick plannerLandedSeen slowLogAt factsParts drainE0 drainT0 drainKind taskStarting bagTicks"
                        + " lastGoalDist lastDestroyStage startedKind refusal runningOpt stepOffset startPos returnDone replanTimer replanLog lastSwitchAt lastWanderAt swimWatch"
                        + " wetReplan typedRun typedEndSeen pendingReturnSteps escapeResumeSteps typedKey pathLandedSeen orderRunTold taskReplan typedStartMs typedStartBag"
                        + " typedStartAt lastEndStep fastEndSeen fastEndRanMs tuningProblem stripAirSaid carrying carried newTaskStarting wantBatch partsAsk wantAskOpen WRITER"
                        + " writeErrors lastWriteErrorAt");

        MADE.put("aa.brain.Goals$Goal", List.of("r", "n", "prio", "given"));
        MADE.put("aa.brain.Goals$Finished", List.of("key", "ids", "n", "group", "order"));
        MADE.put("aa.brain.WorldFacts$Entry", List.of("rec"));
        MADE.put("guard.RefusedBreaks$Rec", List.of("block", "reason"));
    }

    /** Classes several stores hold the same object of (StateCodec writes them once). */
    public static final Set<Class<?>> SHARED = Set.of(io.github.mojolowjo.entropybot.aa.brain.Goals.Goal.class);

    /** The blackboard's facts that are memory (the rest of the board is read again from the game, or wired at the start: SavePartsTest names them). */
    public static final Set<String> BOARD = Set.of("aa.allParkedSaid", "aa.allParkedSince", "aa.depositKeptSaid", "aa.keptOwnWholeSaid", "judge.healVerdict");
    /** The blackboard's stores saved whole beside it: the orders, the finished ones, the world facts, the line's deposits. */
    public static final Set<String> BOARD_STORES = Set.of("aa.ownerGoals", "aa.ordersFinished", "aa.worldFacts", "aa.lineDeposits");
    static Set<String> classes() { return LABELS.keySet(); }

    static boolean partial(String name) { return PARTIAL.contains(name); }

    static Map<String, Kind> labels(String name) { return LABELS.getOrDefault(name, Map.of()); }

    static boolean labelled(Class<?> c) { return LABELS.containsKey(StateCodec.name(c)); }

    static List<String> made(Class<?> c) { return MADE.getOrDefault(StateCodec.name(c), List.of()); }

    /** The fields a class saves, in its own order. */
    static List<Field> saved(Class<?> c) {
        Map<String, Kind> m = labels(StateCodec.name(c));
        List<Field> out = new ArrayList<>();
        for (Field f : c.getDeclaredFields()) if (m.get(f.getName()) == Kind.SAVED) out.add(f);
        return out;
    }

    /** The changeable fields of {@code c}: all but constants (a static final that is no container). */
    static List<Field> changeable(Class<?> c) {
        List<Field> out = new ArrayList<>();
        for (Field f : c.getDeclaredFields()) {
            if (f.isSynthetic()) continue;
            int m = f.getModifiers();
            boolean container = Map.class.isAssignableFrom(f.getType()) || Collection.class.isAssignableFrom(f.getType());
            if (Modifier.isStatic(m) && Modifier.isFinal(m) && !container && labels(StateCodec.name(c)).get(f.getName()) == null) continue;
            out.add(f);
        }
        return out;
    }
}
