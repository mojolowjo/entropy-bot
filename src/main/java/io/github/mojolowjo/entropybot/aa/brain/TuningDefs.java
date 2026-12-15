package io.github.mojolowjo.entropybot.aa.brain;

/**
 * rm-constants (0.39.u2): the hand numbers that were {@code static final} literals in the code, one entry each with its default,
 * the constant it replaced and why. Grouped by the class they came from (the name prefix); {@code aa tune} lists them by prefix.
 * Read through {@link Tuning#get} (or {@link Tuning#i}, {@link Tuning#l}) where the number is used. Generated once, then edited by hand.
 */
final class TuningDefs {
    private TuningDefs() {}

    static void register() {
        // aaDesires
        Tuning.def("aaDesires.idleScale", 0.25, "rm-constants 0.39.u2 (was AaDesires.IDLE_SCALE)", "the idle scale of AaDesires");
        Tuning.def("aaDesires.rungMax", 99, "rm-constants 0.39.u2 (was AaDesires.RUNG_MAX)", "AA_ROUND4 B2: the most a need scores by itself");
        Tuning.def("aaDesires.rescoreMs", 10_000, "rm-constants 0.39.u2 (was AaDesires.RESCORE_MS)", "AA_ROUND2 1+2: a rung desire's probe (may it start?) and, with a picker, its live cost");
        Tuning.def("aaDesires.shelterPatienceMs", 12 * 60_000, "rm-constants 0.39.u2 (was AaDesires.SHELTER_PATIENCE_MS)", "the shelter patience ms of AaDesires");
        Tuning.def("aaDesires.shortHoldMs", 60_000, "rm-constants 0.39.u2 (was AaDesires.SHORT_HOLD_MS)", "Review 2: a failed way's hold when no other way is open (else Failures' 10 min x fails)");
        Tuning.def("aaDesires.repriceMs", 5_000, "rm-constants 0.39.u2 (was AaDesires.REPRICE_MS)", "AA_STEP3 A6: how often a running danger way is priced again (the Replan cadence)");
        Tuning.def("aaDesires.helpTimeoutMs", 10 * 60_000, "rm-constants 0.39.u2 (was AaDesires.HELP_TIMEOUT_MS)", "A help task is short (a walk, a fight, a hand-over)");
        // aaEscape
        Tuning.def("aaEscape.maxPerTask", 2, "rm-constants 0.39.u2 (was AaEscape.MAX_PER_TASK)", "At most this many escapes per task (a way out that keeps ending stuck fails the task as before)");
        Tuning.def("aaEscape.holeMaxUp", 48, "rm-constants 0.39.u2 (was AaEscape.HOLE_MAX_UP)", "How far up the hole scan looks for a way out sideways");
        Tuning.def("aaEscape.plankReserve", 6, "rm-constants 0.39.u2 (was AaEscape.PLANK_RESERVE)", "Review 0.39.a4 4: planks kept back from placing (a crafting table 4 + sticks 2), so a pillar or a box never eats the next craft");
        // aaLadder
        Tuning.def("aaLadder.surfaceDepth", 3, "rm-constants 0.39.u2 (was AaLadder.SURFACE_DEPTH)", "Under this much ground a need whose work wants open ground prices a climb into its row (a tree's leaves never count)");
        // aaLive
        Tuning.def("aaLive.switches", 12, "rm-constants 0.39.u2 (was AaLive.SWITCHES)", "the switches of AaLive");
        Tuning.def("aaLive.depthMax", 40, "rm-constants 0.39.u2 (was AaLive.DEPTH_MAX)", "the depth max of AaLive");
        // aaManual
        Tuning.def("aaManual.askMs", 60_000, "rm-constants 0.39.u2 (was AaManual.ASK_MS)", "How long an ask waits for aa pick before AA takes its own first choice");
        Tuning.def("aaManual.doMaxMs", 10 * 60_000, "rm-constants 0.39.u2 (was AaManual.DO_MAX_MS)", "the do max ms of AaManual");
        // aaRuntime
        Tuning.def("aaRuntime.holdMs", 2 * 60_000, "rm-constants 0.39.u2 (was AaRuntime.HOLD_MS)", "the hold ms of AaRuntime");
        Tuning.def("aaRuntime.errorsPerMinuteOff", 10, "rm-constants 0.39.u2 (was AaRuntime.ERRORS_PER_MINUTE_OFF)", "the errors per minute off of AaRuntime");
        Tuning.def("aaRuntime.foodFactsMs", 10_000, "rm-constants 0.39.u2 (was AaRuntime.FOOD_FACTS_MS)", "The food facts are read at most this often (the desire's park check asks every tick)");
        Tuning.def("aaRuntime.foodR", 24, "rm-constants 0.39.u2 (was AaRuntime.FOOD_R)", "the food r of AaRuntime");
        Tuning.def("aaRuntime.foodDy", 6, "rm-constants 0.39.u2 (was AaRuntime.FOOD_DY)", "the food dy of AaRuntime");
        Tuning.def("aaRuntime.drainWindowMs", 5 * 60_000, "rm-constants 0.39.u2 (was AaRuntime.DRAIN_WINDOW_MS)", "A sample closes after this long at most (a long task gives several)");
        Tuning.def("aaRuntime.stairRead", 16, "rm-constants 0.39.u2 (was AaRuntime.STAIR_READ)", "AA_ROUND3 4: the staircase steps down whose cells are read per heading (the pick-time budget)");
        Tuning.def("failures.fastEndMs", 1000, "rm-bootstrap 0.39.v1", "a job that ends done within this many ms changing nothing is a failure (rule 7)");
        Tuning.def("failures.fastEndSyncTicks", 4, "0.39.z60 review 4 (Opus Design: on a server the bag reaches the client a few ticks after the craft or pickup)", "game ticks a fast \"done\" whose bag shows no change yet is held for the server's inventory sync before it counts as \"changing nothing\" (4 ticks = 200 ms: a round trip on a normal connection; the check is still within failures.fastEndMs)");
        Tuning.def("aaRuntime.skyR", 24, "rm-constants 0.39.u2 (was AaRuntime.SKY_R)", "The open-sky cell search radius (columns), S2");
        Tuning.def("aaRuntime.ironOres", 8, "rm-constants 0.39.u2 (was AaRuntime.IRON_ORES)", "The nearest known iron positions the scorer weighs");
        Tuning.def("aaRuntime.lookTicksDefault", 10, "rm-constants 0.39.u2 (was AaRuntime.LOOK_TICKS_DEFAULT)", "Baritone's own default is 5");
        // aaScorer
        Tuning.def("aaScorer.stockTarget", 64, "rm-constants 0.39.u2 (was AaScorer.STOCK_TARGET)", "the stock target of AaScorer");
        Tuning.def("aaScorer.woodLo", 32, "rm-constants 0.39.u2 (was AaScorer.WOOD_LO)", "the wood lo of AaScorer");
        Tuning.def("aaScorer.woodHi", 64, "rm-constants 0.39.u2 (was AaScorer.WOOD_HI)", "the wood hi of AaScorer");
        Tuning.def("aaScorer.stoneLo", 32, "rm-constants 0.39.u2 (was AaScorer.STONE_LO)", "the stone lo of AaScorer");
        Tuning.def("aaScorer.stoneHi", 64, "rm-constants 0.39.u2 (was AaScorer.STONE_HI)", "the stone hi of AaScorer");
        Tuning.def("aaScorer.coalLo", 8, "rm-constants 0.39.u2 (was AaScorer.COAL_LO)", "the coal lo of AaScorer");
        Tuning.def("aaScorer.coalHi", 32, "rm-constants 0.39.u2 (was AaScorer.COAL_HI)", "the coal hi of AaScorer");
        Tuning.def("aaScorer.ironLo", 4, "rm-constants 0.39.u2 (was AaScorer.IRON_LO)", "the iron lo of AaScorer");
        Tuning.def("aaScorer.ironHi", 16, "rm-constants 0.39.u2 (was AaScorer.IRON_HI)", "the iron hi of AaScorer");
        Tuning.def("aaScorer.torchLo", 32, "rm-constants 0.39.u2 (was AaScorer.TORCH_LO)", "the torch lo of AaScorer");
        Tuning.def("aaScorer.torchHi", 64, "rm-constants 0.39.u2 (was AaScorer.TORCH_HI)", "the torch hi of AaScorer");
        Tuning.def("aaScorer.depositBelow", 10, "rm-constants 0.39.u2 (was AaScorer.DEPOSIT_BELOW)", "the deposit below of AaScorer");
        Tuning.def("aaScorer.lightTorches", 8, "rm-constants 0.39.u2 (was AaScorer.LIGHT_TORCHES)", "the light torches of AaScorer");
        Tuning.def("aaScorer.lightScore", 40, "rm-constants 0.39.u2 (was AaScorer.LIGHT_SCORE)", "the light score of AaScorer");
        Tuning.def("aaScorer.waitScore", 10, "rm-constants 0.39.u2 (was AaScorer.WAIT_SCORE)", "the wait score of AaScorer");
        Tuning.def("aaScorer.reportBackScore", 20, "owner 2026-10-29 (the report-back spot)", "the idle report-back option's score while a base place is set and the bot stands farther than aaScorer.reportBackNearM from it: above the wait, under the stock-ups");
        Tuning.def("aaScorer.reportBackNearM", 2, "owner 2026-10-29 (the report-back spot)", "blocks from the base place that count as 'at it': the walk back's goal radius and the option's own test");
        Tuning.def("aaScorer.onFloor", 12, "rm-constants 0.39.u2 (was AaScorer.ON_FLOOR)", "the on floor of AaScorer");
        // aaTree
        // actionTable
        Tuning.def("actionTable.budget", 30_000, "rm-constants 0.39.u2 (was ActionTable.BUDGET)", "The document's size budget without the state");
        // areaFacts
        Tuning.def("areaFacts.awayWeight", 0.5, "rm-constants 0.39.u2 (was AreaFacts.AWAY_WEIGHT)", "the away weight of AreaFacts");
        // assistRules
        Tuning.def("assistRules.freshMs", 10_000, "rm-constants 0.39.u2 (was AssistRules.FRESH_MS)", "an older report is no report");
        Tuning.def("assistRules.recentMs", 10_000, "rm-constants 0.39.u2 (was AssistRules.RECENT_MS)", "a broke/placed counts this long");
        // bedOptions
        // bedSpot
        Tuning.def("bedSpot.offCamp", 1.5, "rm-constants 0.39.u2 (was BedSpot.OFF_CAMP)", "Blocks of cost per block the bed lies away from being next to the table or chest");
        Tuning.def("bedSpot.blockedHead", 0.5, "rm-constants 0.39.u2 (was BedSpot.BLOCKED_HEAD)", "Cost of each head direction that is blocked");
        Tuning.def("bedSpot.near", 4, "rm-constants 0.39.u2 (was BedSpot.NEAR)", "How far from the anchor a bed may stand");
        Tuning.def("bedSpot.far", 10, "rm-constants 0.39.u2 (was BedSpot.FAR)", "How far from the anchor a bed may stand");
        // blueprint
        Tuning.def("blueprint.maxFails", 3, "rm-constants 0.39.u2 (was Blueprint.MAX_FAILS)", "Largest schematic AA takes (cells, air included)");
        Tuning.def("clock.clientTickRate", 0, "test tooling (cloud tester runs 25-28: the world sped up, the bot did not)", "1: the client ticks at the server's tick rate above 20 too (mixin ClockMixinMinecraft; at most 10 ticks a frame); 0: vanilla, 20 ticks a second at most");
        Tuning.def("clock.ticksAFrame", 50, "tick-rate trial 2 (cloud tester runs 30-33: 4 frames a second at rate 200, the bot 3.4 to 4.7 times)", "with clock.clientTickRate 1: the client ticks run in one frame at most (vanilla 10), so a slow renderer does not cap the tick rate");
        Tuning.def("clock.gameTicks", 0, "test tooling (the owner 2026-11-21: games run with the tick rate raised)", "1: every wait, timeout and hold of the bot counts client ticks (50 ms each) instead of the wall clock, so it stays right at a raised tick rate; 0: the wall clock as ever");
        Tuning.def("goals.lookAroundAfterS", 30, "stop-wake (cloud tester run 11: 26 min at the chest, every order stopped)", "every order stopped on the surface for this many s (a deposit walk after the last stop moves the bot by itself first): one order takes one look-around explore leg");
        Tuning.def("goals.waitEndedMaxS", 180, "wait-not-park, bounded (merge review 2026-11-23, read from the source, no run yet: an order waiting on a source's structure fact not loaded was neither stopped nor held, so its line never ended)", "an order whose run ended while its chain waits on an answer, and that nothing holds with a said reason, is stopped after this many s of that wait (a stop on the place: priced again when the place changes)");
        Tuning.def("steps.bandProbeS", 0, "job-digpace (run JAT: 46 levels in 6 min, no line in between)", "the dig-down leg's probe: every this many s a line with y, levels, s, feet/head in water, on ground, Baritone active; 0 = off");
        Tuning.def("band.dryLevels", 4, "job-digpace (run JAT: dug from a lake)", "the dig-down leg's start column is dry when none of its first this many cells under the feet holds a fluid");
        Tuning.def("band.askWaitS", 5, "job-dig2 (run JAU: two not-known dig ends parked the order)", "the dig-down leg's price ask still not known after this many seconds: Baritone digs on its own path, the band price stands");
        Tuning.def("band.columnReuseM", 8, "job-dig2 (run JAU)", "a landed dig price of a column within this many blocks of the feet is reused: the leg digs that column, no new ask");
        Tuning.def("band.dryStepM", 8,"job-digpace (run JAT)", "a wet start: the dig-down leg first walks to a dry standable cell within this many blocks (Baritone picks which)");
        Tuning.def("band.wetBreakFactor", 5, "job-digpace (run JAT)", "the dig-down price from a wet start is times this (a game fact: eyes in water, no Aqua Affinity, break speed / 5)");
        Tuning.def("steps.placeNearR", 3, "one-planner 0.39.z1", "blocks within which the fork's placeNear picks the cell of a place-near step (a table, a furnace)");
        Tuning.def("deposit.maxWalkSegments", 30, "run JAC (2026-11-03)", "the deposit's walk toward a known chest whose chunks are not loaded (Baritone's estimate, no priced path) restarts each time Baritone's segment ends nearer than it started; this many segments and still off, the use walks from there (a safety net)");
        Tuning.def("trail.climbLegUp", 4, "D4 (design 3.10, a guess: an up search in a 1x1 shaft must reach its goal inside one segment search, D4 section 1)", "levels of a one-way stretch (a drop, a dug-down shaft) between two goals of the walk back by the trail");
        Tuning.def("trail.jumpBlocks", 8, "D4 (design 3.10, a guess: farther than any move in one tick)", "a feet change of more than this many blocks in one tick (a teleport, a respawn) clears the trail, said");
        Tuning.def("trail.saveS", 30, "D4 (design 3.10, a guess)", "seconds between two writes of the world's trail.json while the trail changed");
        Tuning.def("trail.openAfterS", 5, "job-price 2026-11-08 (run JAO: 113 opens in 13 min, a lip flicker under a second; 5 s is past any flicker seen)", "seconds under ground before the trail opens (or trail.openDepth deep)");
        Tuning.def("trail.openDepth", 4, "job-price 2026-11-08 (run JAO: the lip flicker read 1-3 below the surface; 4 is past a cave lip's overhang)", "blocks below the surface that open the trail at once");
        Tuning.def("trail.clearAfterS", 10, "job-price 2026-11-08 (run JAO: pop-outs at a lip under 1 s; 10 s out is a real exit)", "seconds out (0 under ground) before the trail clears");
        Tuning.def("trail.routeReach", 1, "D4 pass two (a guess: a neighbour cell, as the loop cut)", "blocks between the trail's start and a stored route's start for the route to price the way on from the trail's start");
        Tuning.def("debug.trailProbe", 0, "D4 (design 3.7)", "1: a '[entropybot] probe trail:' line per segment recorded and per goal walked back, and the counts (segments recorded, trail chosen, segments walked, breaks) once a minute; 0: off");
        Tuning.def("forecast.digBlocksPerLevel", 1, "forecast (owner 2026-11-08; run JBJ-T2 13:21: 18 cobblestone from 13 levels of a 1x1 shaft; a 1x1 column gives one a level, the walls a few more)", "blocks a covered spot's collect takes per level it digs down (the way back up is priced by the levels: a pillar of spare blocks, a staircase, or extra blocks first)");
        Tuning.def("forecast.stairBreaksPerLevel", 3, "pickaxe price (run 3 w070: the staircase wore the pickaxe unpriced; Baritone MovementAscend breaks dest, dest+1 and src+2 in solid rock)", "the pickaxe uses a staircase up takes a level, counted against the uses left");
        Tuning.def("forecast.climbFromLevels", 2, "forecast (owner 2026-11-08; a guess: one level is a jump out)", "a covered spot's collect that digs down fewer levels than this prices no way back up (no Climb step)");
        Tuning.def("estimate.freeDropLevels", 3, "job-est (runs JAI 00:45, JAD: mineshaft planks 45 blocks under the feet priced as a surface walk; a guess: Baritone's safe fall)", "levels under the feet an estimated walk takes without digging; each level below that (less the spot's known cover) is priced as a stone break (Baritone's DigDownGoal does the same in its search)");
        Tuning.def("estimate.failedDigLevels", 10, "job-est2 (run JAY 07:22:25: dug y 62 to 26 after a mineshaft's planks, then 'no path ... 27 blocks short'; a guess)", "a walk to a source that went down more than this many levels before it failed says the depth reached in the spot's held fact (the dig is not repeated)");
        Tuning.def("debug.wayProbe", 0, "job-est (runs JAI 00:45, JAD)", "1: a '[entropybot] probe ways:' line per requirement priced, its top three standing ways with their parts (walk, dig, rest); 0: off");
        Tuning.def("place.failedNearM", 8,"0.39.z67 item 1 (run Y 09:26:14 / 09:31:16)", "a place-near that failed holds its spot for the order: the bot within this many blocks of it does not place near me again (a cell with room within steps.placeNearR of it is none either); also the spacing of the kept solid-ground cells");
        Tuning.def("place.roomNear", 1, "0.39.z67 item 1 (run Y)", "the walk to a cell with room (solid ground stood on, a known station) ends within this many blocks of it (Baritone's GoalNear); the placeNear there picks the cell");
        Tuning.def("place.roomsKept", 8, "0.39.z67 item 1 (run Y)", "solid-ground cells the bot stood on that are kept as cells with room (each more than place.failedNearM from the last kept one; the oldest goes)");
        Tuning.def("needChain.maxTrials", 4000, "one-planner 0.39.z1", "ways priced in one chain before a requirement takes the first of its ways that stands, the rest unpriced (a bound on the search)");
        Tuning.def("station.materialS", 10, "D14 (stations placed once)", "seconds a new station's materials (a table's planks, a furnace's cobblestone) are worth when it is made rather than taken from the bag: priced on the make-new way against the walk to a known station");
        Tuning.def("recorder.guardStreakN", 5, "flight recorder (the guard refusal streak's own count, moved here by the merge review 2026-11-25 finding 17 send-back)", "enforced guard refusals within a minute that make a flight recorder incident; RefusedBreaks.echo lets a held cell's first this-many refusals through to the event ring so a slow one-cell loop reaches it");
        Tuning.def("station.baseReachM", 16, "D14 (stations placed once)", "a station is placed near the base spot instead of the feet when the feet are within this many blocks of it");
        Tuning.def("station.takeNear", 2, "0.39.z48 (S63)", "the walk before taking a known station block ends within this many blocks of it (Baritone's GoalNear)");
        Tuning.def("station.takeReachM", 6, "0.39.z48 (S63)", "a station take starts only within this many blocks of the station (the walk before it got there); farther, the step fails with the distance");
        Tuning.def("station.takePickupS", 10, "0.39.z75 take (run AI 20:06:10: the take ended 'picked up 0 of 1')", "seconds a station take waits for its broken station's drop to reach the bag (Baritone's pickup walks to it) before it ends short with the take's fact");
        Tuning.def("station.mainBonusS", 30, "main-stations 0.39.z35", "seconds off the walk price of the owner's main station of a kind (aa station main, aa deposit x y z): a price, not a rule");
        Tuning.def("needChain.unknownBreakS", 3, "one-planner 0.39.z1 (was coalOptions.mineOre)", "seconds a block takes to break when the game gives it no hardness (no data loaded)");
        Tuning.def("needChain.unknownMobHp", 10, "one-planner 0.39.z1", "health points a mob is priced at when the game's attributes give none (the hunt's kill time)");
        Tuning.def("needs.foodItems", 8, "one-planner 0.39.z1 (was the planner goal food 8)", "food items the food need's chain gets (any plain food, the cheapest per point)");
        Tuning.def("needs.worryFood", 60, "needs-ruling 0.39.z32 (owner 2026-10-23, section 1)", "the food need's score from which it preempts a running order's step (aa why: worry); below it an order is never interrupted by hunger");
        Tuning.def("needs.worryDanger", 75, "needs-ruling 0.39.z32 (owner 2026-10-23, section 1)", "the danger desire's score from which it preempts a running order's step (aa why: worry); below it the order goes on");
        Tuning.def("needs.healEatHp", 10, "needs-ruling 0.39.z32 (owner 2026-10-23, section 2)", "health under which the eat reflex eats from the bag whenever the bar is not full (healing; the reflex pauses the step, the step resumes)");
        Tuning.def("needs.rawPenalty", 500, "needs-ruling 0.39.z37 (was needs.cookedBonus, owner 2026-10-23, section 2)", "price points a raw food (the input of a cooking recipe in the game's recipe data, not itself a cooking result) is behind every other food in the bag (nutrition x10 + saturation x10 tops at ~300): raw only when nothing else; bread and a golden carrot are not raw");
        Tuning.def("needs.swordScore", 20, "needs-ruling 0.39.z32 (owner 2026-10-23, section 3)", "the sword need's score (a sword in the bag): low, so it runs when idle; an order silences it below the worry lines");
        Tuning.def("needs.ironTier", 3,"one-planner 0.39.z1 (was the game-fact tier 3 of the iron rung)", "the pickaxe tier the iron need wants (the bot's scale: wood 1, stone 2, iron 3, diamond 4)");
        Tuning.def("pathCost.budgetS", 900, "path-cost 0.39.z12 (z41: 300 -> 900, the full search)", "seconds of walk past which Baritone's A* stops (its cost ceiling); a dearer walk is \"path not known (budget)\", never a number");
        Tuning.def("pathCost.fullMaxMs", 2000, "full-path 0.39.z41 (owner 2026-10-23)", "milliseconds one walk's full A* search may run on Baritone's executor (IPathCost.estimateInBackground, off the game thread)");
        Tuning.def("pathCost.maxNodes", 400_000, "full-path 0.39.z41", "A* nodes one walk's full search may open (past them: path not known, budget)");
        Tuning.def("pathCost.maxPending", 4, "full-path 0.39.z41", "walk searches in flight at once; a way asked past them is \"path not known yet\" and asked again on the next pass");
        Tuning.def("pathCost.reuseBlocks", 4, "full-path 0.39.z41 (z57: the z41 route only)", "pricedPath.on 0 only (z41's route): a walk's answer is kept while the bot stands within this many blocks of where it was asked from (and the bag is the same); the priced path (on 1) keeps by the fork's path memory instead");
        Tuning.def("pricedPath.on", 1, "priced-path 0.39.z46 (owner 2026-10-24: one search for the price and the walk)", "1: a walk's price is the fork's priced path (Baritone's own search run to a full path segment by segment, kept and walked); 0: z41's route (IPathCost.estimateInBackground once, the walk searches fresh)");
        Tuning.def("pricedPath.keepTicks", 1200, "priced-path 0.39.z46 (z57: no-path answers only)", "game ticks the fork keeps a NO-PATH answer (unreachable, no progress, chunks not loaded), from its own start cell only: it depends on every block the search met, which nothing tracks; a complete path is kept by pathCost.maxKeepS and its facts");
        Tuning.def("pricedPath.maxSegments", 16, "priced-path 0.39.z46", "Baritone path segments one price may chain at most (each one Baritone's own timeouts); past them: path not known (budget)");
        Tuning.def("pathCost.keepS", 60, "full-path 0.39.z41 (z57: the z41 route only)", "pricedPath.on 0 only (z41's route): seconds a walk's answer is kept at most; the priced path (on 1) uses pathCost.maxKeepS and the fork's path memory");
        Tuning.def("pathCost.maxKeepS", 300, "path-memory 0.39.z57 (owner 2026-10-25: \"while doing stuff it should not forget the path that was already planned\"; run P 23:46-23:50: 180 of 406 priced paths were exact repeats)", "seconds a complete priced path is kept at most (a safety age): it is dropped earlier when the feet leave it, a block on its remaining cells changes, what its price used changes (sprint, break rules, the tools / throwaway it breaks / places with, the penalties) or the world changes; 300 s outlasts run P's longest steps (strip 94 s; the 5-min explore ends in a re-price) and refreshes within minutes what the memory does not watch (mobs, lava flowing beside the cells, blocks beside a diagonal move)");
        Tuning.def("pathCost.reserveForRunning", 1, "path-queue 0.39.z58 (run Q 02:29:32: all 4 pathCost.maxPending slots held by re-searches while the crafting walks stayed \"computing\")", "of the pathCost.maxPending search slots, this many only the running step's walk (the one the bot does or does next) may use, so its price never waits behind alternatives (at most maxPending - 1); the slots of the fork's queue go running step > not answered yet in this order > re-search after a drop > the rest");
        Tuning.def("pathCost.researchMinS", 3, "path-queue 0.39.z58 (run Q 02:28-02:35: \"searches started +1, queued +8, kept dropped +1\" each second: every landing found the exploring bot off its path, dropped it and searched again at once)", "seconds a goal waits before its re-search when its answer was dropped because the bot moved off it (left the kept path or a no-path answer's start); meanwhile its ask is \"computing\" with that reason (never the old price). 3 s: a search takes 1-2 s (Baritone's 2 s failure timeout), so each slot is free at least as long as it was busy and the other asks get it; a goal still gets a fresh search every few seconds");
        Tuning.def("pathCost.firstAnswerWaitS", 30, "path-queue 0.39.z58 (Opus Design ruling on run Q 02:29:32); 0.39.z60 item 1 (run R 03:34:56: 'waited 4 s, 2 paths still computing' - both landed 6 s after the order started, 144768 nodes, while the explore had moved the bot off every first answer)", "0.39.z76 send-back 3 (rule 22; run AU 01:57:53-02:02:53): seconds the bot STANDS (Baritone idle, no move) while the walks of its order compute from the cell it stands on (Step.AwaitPaths); past them the step says so and the order is priced again, the walks still not known taken by Baritone's estimate (ranked, not priced; rule 18 as amended). 30 s: a first answer of many segments behind 4 slots still lands");
        Tuning.def("pathCost.firstSegmentWalk", 1, "job-segmod (runs JAN, JAO: 27 and 46 still-standing lines)", "1: a stand whose cheapest way (by the estimates so far) has a running first segment of at least pathCost.firstSegmentMinCells cells walks it (IPricedPath.walkFirstSegment) while its price computes (rule 22: a first segment is a partial price); 0: the stand stands as before");
        Tuning.def("pathCost.firstSegmentMinCells", 4, "job-segmod", "cells a running first segment needs before the stand walks it (pathCost.firstSegmentWalk); a shorter one is too little of a path to be a partial price");
        Tuning.def("pathCost.firstSegmentMaxS", 60, "job-segpick (run JAR 04:09:41: a 55-cell segment of 39677 ticks was walked; a guess: a minute)", "seconds of Baritone ticks a first segment may take and still be walked by the stand; a longer partial path is a guess, not a start, and the stand stands");
        Tuning.def("pathCost.notKnownHoldS", 60, "job-stand2 (run JAS: stands re-asked walks the fork had timed out; a guess: two first-answer waits)", "seconds a walk whose price ask timed out is taken by Baritone's estimate and not asked again");
        Tuning.def("pathCost.notKnownMoveM", 8, "job-stand2 (a guess: a short walk changes the search's start enough to try again)", "blocks the bot moves from where a price ask timed out before that walk is asked again");
        Tuning.def("pathCost.researchHoldAsks", 2, "jbf-3 (run JBF-T2 10:41-10:50: 133 re-plans flipping dig-down / stand, every walk 're-search waiting' and never landing)", "re-search-wait answers of one walk in a row before it is held by Baritone's estimate like a timed-out ask (pathCost.notKnownHoldS / notKnownMoveM)");
        Tuning.def("pathCost.segmentRetryS", 30, "job-segpick (run JAR 04:09:42: the walked segment's price ask timed out; a guess: one first-answer wait)", "seconds a way whose first-segment walk ended on a no-path landing (an ask timeout among them) is not walked as a segment again");
        Tuning.def("pathCost.queueKeepS", 30, "path-queue 0.39.z58", "seconds a queued walk ask stays in the fork's queue without being asked again; past them it leaves (nobody wants it now; the chain re-prices on every landing, about once a second in run Q, so a wanted ask is asked again well within)");
        Tuning.def("price.walkX", 1.0, "full-path 0.39.z41 (owner: \"I may want to price things myself\")", "TickPrice: multiplier on every walk's seconds from Baritone's path ticks");
        Tuning.def("price.breakX", 1.0, "full-path 0.39.z41", "TickPrice: multiplier on every break's seconds from the game's break formula");
        Tuning.def("price.placeX", 1.0, "full-path 0.39.z41", "TickPrice: multiplier on every place's seconds");
        Tuning.def("needChain.exploreReturn", 0.5, "rm-bootstrap 0.39.v1", "share of the explore time the walk back costs again (the explore way's return leg)");
        Tuning.def("lava.nearBlocks", 2, "lava distance 0.39.z40 (owner 2026-10-23)", "blocks from a lava block (source or flowing) within which a path cell costs lava.nearPenalty more");
        Tuning.def("lava.nearPenalty", 10, "lava distance 0.39.z40: Baritone ticks; one block walked = 4.63 ticks, so about 2 blocks of walk per cell in reach", "extra Baritone ticks of a move ending within lava.nearBlocks of lava (0 = off)");
        Tuning.def("nearby.scanR", 32, "simple-tools 0.39.w1", "blocks round the bot Baritone's world scan looks for the nearest tree log and stone (the radius its own mine process uses)");
        Tuning.def("nearby.useStationsS", 30, "STRUCTURE_BLOCKS 0.39.z26 fix (5)", "seconds off a station's walk price when it stands in a use-stations area (a price, not a sort: a far one still loses to one at hand)");
        Tuning.def("nearby.scanMax", 64, "simple-tools 0.39.w1", "most blocks one Baritone world scan returns for the nearby fact");
        Tuning.def("nearby.scanY", 10, "simple-tools 0.39.w1", "the y-level threshold passed to Baritone's world scan (the one its mine process uses)");
        Tuning.def("nearby.maxChecks", 24, "simple-tools 0.39.w1", "scanned blocks checked (nearest first) for leaves, the policy and the tier before the nearby fact falls back to the sightings");
        Tuning.def("nearby.leafReach", 2, "simple-tools 0.39.w1", "blocks above or beside a log a leaf block must be within for the log to count as a tree");
        Tuning.def("nearby.cacheMs", 3000, "simple-tools 0.39.w1", "milliseconds a nearby answer is reused while the bot stays near where it was asked");
        Tuning.def("sense.scanBudgetMs", 8, "job-tick2 (runs JAU / JAV: 32 scans, 554 ms in the first aa tick)", "milliseconds of world scans the containers, station and tree log lookups may spend in one client tick; the rest run on a tick after");
        Tuning.def("nearby.cacheMove", 4, "simple-tools 0.39.w1", "blocks the bot may move before a cached nearby answer is asked again");
        Tuning.def("only.otherWeight", 0, "simple-tools 0.39.w1", "factor on every other need's and want's score while 'aa only <need>' is on (0: they are silent; reflexes and danger stay)");
        // campCommands (the station search radius)
        Tuning.def("campCommands.near", 8, "rm-bootstrap 0.39.v1 (was bootstrapPlan.near)", "blocks round the bot a crafting table, furnace or chest counts as near");
        // brain
        Tuning.def("judge.stack", 0, "judgment step 2 (m0j 2026-12-05, plans/judgment.md: replace the scored brain)", "1 = the task stack picks what runs: the orders in the order given, nothing interrupts an order, no other desire runs; 0 = the scored brain as before");
        Tuning.def("judge.foodFloor", 7, "judgment step 3 (m0j 2026-12-05, question 3: floors from the game's rules)", "the food bar the task stack never plans under (vanilla: at 6 and under no sprint)");
        Tuning.def("judge.foodSpare", 0.25, "judgment step 3 (m0j 2026-12-05, question 3: overshoot the minimum; learned later)", "the share added to every forecast food need for what is not planned (extra jumps, damage)");
        Tuning.def("judge.foodLookS", 60, "judgment step 3 (m0j 2026-12-05)", "seconds of work the bar must cover after a step end before the stack eats (the next stretch)");
        Tuning.def("judge.eatBelow", 15, "judgment step 3 (vanilla bread 5 of 20: a meal spills nothing at 15 or under)", "the stack eats only with the bar at or under this, so the meal is not wasted");
        Tuning.def("judge.healBelow", 12, "judgment step 5 (m0j 2026-12-05, question 5: the lower the hearts, the more likely the next hit kills)", "health under which the task stack heals at a step end before the order goes on");
        Tuning.def("judge.healTo", 18, "judgment step 5 (m0j 2026-12-05)", "health the heal helper waits for");
        Tuning.def("judge.healMaxS", 60, "judgment step 5 (m0j 2026-12-05)", "the longest the heal helper waits in one go");
        Tuning.def("judge.toolTries", 2, "judgment step 5 review (Sonnet 2026-12-15: a failing new-pickaxe helper retried every minute)", "new-pickaxe helpers tried per order before the bot only says it is short");
        Tuning.def("judge.wearMinS", 30, "judgment step 5 (m0j 2026-12-05: a new pickaxe before it breaks mid-job)", "seconds an order must run before its pickaxe wear per second is trusted");
        Tuning.def("judge.keepHp", 4, "judgment step 4 (m0j 2026-12-05, question 5: the death line, falls exact)", "health a planned drop or a burn must leave (4 = 2 hearts: one more hit)");
        Tuning.def("judge.airMarginS", 3, "judgment step 4 (m0j 2026-12-05, question 5: air)", "seconds of air kept on top of the swim up before the death line sends the bot up");
        Tuning.def("judge.airSpare", 0.25, "judgment step 4 (m0j 2026-12-05, question 3's overshoot for air)", "the share added to the swim-up time (currents, a block in the way)");
        Tuning.def("judge.airBlindS", 8, "judgment step 4 (m0j 2026-12-05)", "seconds of air at which the bot goes for air when no air is straight above (the way out is not known)");
        Tuning.def("judge.burnS", 8, "judgment step 4 (vanilla: fire from a fire block burns 8 s)", "seconds of burning the death line counts on after the bot leaves the fire");
        Tuning.def("judge.airScan", 24, "judgment step 4 (m0j 2026-12-05)", "blocks the death line looks straight up from the eyes for an air cell under water");
        Tuning.def("judge.fallScan", 64, "judgment step 4 (m0j 2026-12-05)", "blocks the death line looks down for the ground while falling");
        Tuning.def("judge.outRadius", 4, "judgment step 4 (m0j 2026-12-05)", "blocks around the feet the death line looks for a cell out of lava or fire");
        Tuning.def("judge.safeMaxS", 20, "judgment step 4 (m0j 2026-12-05)", "seconds the death line's way out may take before it fails (then the next try)");
        Tuning.def("judge.safeTries", 3, "judgment step 4 review (Sonnet 2026-12-06: a way out that keeps failing cut the order every few seconds)", "ways out the death line tries while one danger lasts; then it says so and the order runs on until the danger ends");
        Tuning.def("judge.safeStallS", 5, "judgment step 4 review (Sonnet 2026-12-06)", "seconds without progress before the death line's way out fails (it is in lava or out of air: no long wait)");
        Tuning.def("judge.safeRetryS", 2, "judgment step 4 (m0j 2026-12-05)", "seconds before the death line sends the bot on a new way out when the last one ended with the danger still there");
        Tuning.def("judge.tellEveryS", 30, "judgment step 4 (m0j 2026-12-05, question 4: say something, not spam)", "seconds before the same kind of danger is said to the owner again");
        Tuning.def("brain.minRunMs", 60_000, "rm-constants 0.39.u2 (was Brain.MIN_RUN_MS)", "the min run ms of Brain");
        Tuning.def("brain.stuckMs", 180_000, "rm-constants 0.39.u2 (was Brain.STUCK_MS)", "the stuck ms of Brain");
        Tuning.def("brain.fastStuckMs", 40_000, "rm-constants 0.39.u2 (was Brain.FAST_STUCK_MS)", "the fast stuck ms of Brain");
        Tuning.def("brain.waitMaxS", 60, "rm-constants 0.39.u2 (was Brain.WAIT_MAX_S)", "the wait max s of Brain");
        Tuning.def("brain.waitMinS", 3, "rm-constants 0.39.u2 (was Brain.WAIT_MIN_S)", "the wait min s of Brain");
        Tuning.def("brain.cdBaseMs", 120_000, "rm-constants 0.39.u2 (was Brain.CD_BASE_MS)", "the cd base ms of Brain");
        Tuning.def("brain.cdMaxMs", 16 * 60_000, "rm-constants 0.39.u2 (was Brain.CD_MAX_MS)", "the cd max ms of Brain");
        Tuning.def("brain.gapMs", 5_000, "rm-constants 0.39.u2 (was Brain.GAP_MS)", "the gap ms of Brain");
        Tuning.def("brain.probeMs", 60_000, "rm-constants 0.39.u2 (was Brain.PROBE_MS)", "the probe ms of Brain");
        Tuning.def("brain.picksKept", 10, "rm-constants 0.39.u2 (was Brain.PICKS_KEPT)", "the picks kept of Brain");
        Tuning.def("brain.surfaceDepth", 3, "rm-constants 0.39.u2 (was Brain.SURFACE_DEPTH)", "Under this much ground over the bot it is not at the surface (AaLadder.SURFACE_DEPTH)");
        Tuning.def("brain.zeroEndMs", 5_000, "rm-constants 0.39.u2 (was Brain.ZERO_END_MS)", "aa-switch2: how long a running desire's score must stay at or below 0 before the day-check ends it");
        Tuning.def("brain.probeHoldMs", 5_000, "rm-constants 0.39.u2 (was Brain.PROBE_HOLD_MS)", "AA_ROUND2 2: a challenger's 'cannot start' is re-asked at most this often");
        Tuning.def("brain.maxInterruptsPerMin", 2, "rm-constants 0.39.u2 (was Brain.MAX_INTERRUPTS_PER_MIN)", "the max interrupts per min of Brain");
        Tuning.def("brain.planEveryMs", 30_000, "rm-constants 0.39.u2 (was Brain.PLAN_EVERY_MS)", "the plan every ms of Brain");
        // brainStats
        Tuning.def("brainStats.minRuns", 3, "rm-constants 0.39.u2 (was BrainStats.MIN_RUNS)", "the min runs of BrainStats");
        Tuning.def("brainStats.alpha", 0.3, "rm-constants 0.39.u2 (was BrainStats.ALPHA)", "the alpha of BrainStats");
        Tuning.def("brainStats.drainMinN", 2, "rm-constants 0.39.u2 (was BrainStats.DRAIN_MIN_N)", "Samples before a kind's measured drain replaces the hand rate");
        Tuning.def("brainStats.drainMinMinutes", 1, "rm-constants 0.39.u2 (was BrainStats.DRAIN_MIN_MINUTES)", "the drain min minutes of BrainStats");
        // breakPolicy
        Tuning.def("breakPolicy.travel", 6, "rm-constants 0.39.u2 (was BreakPolicy.TRAVEL)", "Default travel multiplier (about 15 blocks of walking per broken stone block)");
        Tuning.def("breakPolicy.travelExpensive", 10, "rm-constants 0.39.u2 (was BreakPolicy.TRAVEL_EXPENSIVE)", "The camp and a multiplayer world's outside");
        Tuning.def("breakPolicy.travelWaterSide", 2, "rm-constants 0.39.u2 (was BreakPolicy.TRAVEL_WATER_SIDE)", "TRAVEL: a break next to water on top (flow risk)");
        Tuning.def("breakPolicy.mineOre", 0.5, "rm-constants 0.39.u2 (was BreakPolicy.MINE_ORE)", "MINE: an ore is cheaper than the stone around it (go through the ore)");
        Tuning.def("breakPolicy.travelPlace", 3, "rm-constants 0.39.u2 (was BreakPolicy.TRAVEL_PLACE)", "TRAVEL placing: x3 (place cost 60 + walk)");
        Tuning.def("breakPolicy.refill", 0.05, "rm-constants 0.39.u2 (was BreakPolicy.REFILL)", "the refill of BreakPolicy");
        Tuning.def("breakPolicy.travelCap", 24, "rm-constants 0.39.u2 (was BreakPolicy.TRAVEL_CAP)", "Travel breaks per walk, all restored by the ledger (owner's default); surface (2026-11-02): surface breaks per job, grown by capPer per capPerBlocks walked");
        // surface (owner 2026-11-02, run HT: the way out of the cave walled by "a falling block above" x1446): on the surface no random
        // breaking or placing; in a cave he does not care. The depth is the cave index's ground minus the cell's y.
        Tuning.def("breakPolicy.surfaceBreak", 8, "surface 2026-11-02 (owner: no random breaking or placing on the surface)", "TRAVEL / BUILD: a break or placement in the surface layer, or at a depth not known, costs this much more");
        Tuning.def("breakPolicy.surfaceDepth", 4, "surface 2026-11-02", "blocks from the ground down that count as the surface layer");
        Tuning.def("breakPolicy.fallingAbove", 3, "surface 2026-11-02 (run HT)", "TRAVEL / BUILD under ground: a break under gravel or sand costs this much more (the surface still refuses it)");
        Tuning.def("breakPolicy.capPer", 4, "surface 2026-11-02 (owner: the cap should scale with the distance)", "the surface-break cap grows by this many per capPerBlocks walked on the job, never under travelCap");
        Tuning.def("breakPolicy.capPerBlocks", 50, "surface 2026-11-02", "blocks walked (straight, from the job's start) per capPer more surface breaks");
        Tuning.def("cave.ravineDrop", 10, "surface 2026-11-02 (owner: a ravine is a cave mouth)", "a column whose ground lies this far below a wall on both sides within cave.ravineR is indexed as cave air up to the lower wall (its floor counts as under ground); one higher side alone, a cliff or a slope, is open surface");
        Tuning.def("cave.ravineR", 8, "surface 2026-11-02", "blocks from a column (inside its chunk), along the four lines through it, searched for a ravine's two walls");
        // buildSpotter
        Tuning.def("buildSpotter.radius", 8, "rm-constants 0.39.u2 (was BuildSpotter.RADIUS)", "the radius of BuildSpotter");
        Tuning.def("buildSpotter.minBlocks", 6, "rm-constants 0.39.u2 (was BuildSpotter.MIN_BLOCKS)", "the min blocks of BuildSpotter");
        Tuning.def("buildSpotter.grow", 2, "rm-constants 0.39.u2 (was BuildSpotter.GROW)", "the grow of BuildSpotter");
        Tuning.def("buildSpotter.link", 3, "rm-constants 0.39.u2 (was BuildSpotter.LINK)", "the link of BuildSpotter");
        Tuning.def("buildSpotter.homeRadius", 24, "rm-constants 0.39.u2 (was BuildSpotter.HOME_RADIUS)", "0.24.3: how far from the bot's spawn point or a bed it used a build hint never fires");
        // builderDig
        Tuning.def("builderDig.maxRestarts", 5, "rm-constants 0.39.u2 (was BuilderDig.MAX_RESTARTS)", "Restarts after the builder went idle while blocks were left and it had broken some since its last start (a hold)");
        Tuning.def("builderDig.outsideNear", 2, "rm-constants 0.39.u2 (was BuilderDig.OUTSIDE_NEAR)", "How far outside the box a break still counts as the way in");
        Tuning.def("builderDig.outsideCap", 20000, "rm-constants 0.39.u2 (was BuilderDig.OUTSIDE_CAP)", "the outside cap of BuilderDig");
        // builderReport
        Tuning.def("builderReport.stallSeconds", 60, "rm-constants 0.39.u2 (was BuilderReport.STALL_SECONDS)", "the stall seconds of BuilderReport");
        // campCommands
        // caveRules
        // caveSearch
        // caves
        // chains
        Tuning.def("chains.runResumeMs", 12L * 3600 * 1000, "rm-constants 0.39.u2 (was Chains.RUN_RESUME_MS)", "the run resume ms of Chains");
        // chunkSummary
        Tuning.def("chunkSummary.lavaLake", 12, "rm-constants 0.39.u2 (was ChunkSummary.LAVA_LAKE)", "Lava sources in one section that make a 'lava lake' (as PoiScanner had it)");
        // clearEngine
        Tuning.def("clearEngine.maxConsecFails", 8, "rm-constants 0.39.u2 (was ClearEngine.MAX_CONSEC_FAILS)", "clearPlan gives up after this many failed tries in a row");
        // clearGrid
        Tuning.def("clearGrid.lockBudget", 600, "rm-constants 0.39.u2 (was ClearGrid.LOCK_BUDGET)", "How many sight checks waterLock may spend");
        Tuning.def("clearGrid.sightBudget", 400, "rm-constants 0.39.u2 (was ClearGrid.SIGHT_BUDGET)", "planWalk's sight budget per plan");
        Tuning.def("clearGrid.entryBudget", 600, "rm-constants 0.39.u2 (was ClearGrid.ENTRY_BUDGET)", "How many sight checks entryProblem may spend");
        // clearing
        Tuning.def("clearing.buildFall", 4, "rm-constants 0.39.u2 (was Clearing.BUILD_FALL)", "0.30.4 (live: the bot left on a wall top 4 above the floor, Baritone's limit 3)");
        // climbFallback
        Tuning.def("climbFallback.near", 8, "rm-constants 0.39.u2 (was ClimbFallback.NEAR)", "the near of ClimbFallback");
        Tuning.def("climbFallback.after", 2, "rm-constants 0.39.u2 (was ClimbFallback.AFTER)", "the after of ClimbFallback");
        // climbPlan
        Tuning.def("climbPlan.hole", 3, "rm-constants 0.39.u2 (was ClimbPlan.HOLE)", "A hole this deep or more under the surface counts as 'in a hole' (check, the walk's hint)");
        Tuning.def("climbPlan.hintMax", 24, "rm-constants 0.39.u2 (was ClimbPlan.HINT_MAX)", "Deeper than this a failed walk gets no climb hint (a mine, not a pit)");
        Tuning.def("climbPlan.startR", 4, "rm-constants 0.39.u2 (was ClimbPlan.START_R)", "the start r of ClimbPlan");
        // coalOptions
        // commands
        Tuning.def("commands.memoryBlockMs", 20_000, "rm-constants 0.39.u2 (was Commands.MEMORY_BLOCK_MS)", "the memory block ms of Commands");
        Tuning.def("commands.mobsRadius", 32, "rm-constants 0.39.u2 (was Commands.MOBS_RADIUS)", "state.json 'mobs': radius, cap");
        Tuning.def("commands.mobsCap", 48, "rm-constants 0.39.u2 (was Commands.MOBS_CAP)", "the mobs cap of Commands");
        // compact
        Tuning.def("compact.compactR", 6, "rm-constants 0.39.u2 (was Compact.COMPACT_R)", "the compact r of Compact");
        Tuning.def("compact.compactSpare", 2, "rm-constants 0.39.u2 (was Compact.COMPACT_SPARE)", "Free slots kept for the crafted blocks");
        // confirmGate
        Tuning.def("confirmGate.windowMs", 30_000, "rm-constants 0.39.u2 (was ConfirmGate.WINDOW_MS)", "the window ms of ConfirmGate");
        Tuning.def("confirmGate.bigDig", 1000, "rm-constants 0.39.u2 (was ConfirmGate.BIG_DIG)", "A dig box bigger than this asks first");
        Tuning.def("confirmGate.maxDig", 20000, "rm-constants 0.39.u2 (was ConfirmGate.MAX_DIG)", "A dig box bigger than this is an error (DigCommands' own cap), said before any question");
        // cooldown
        Tuning.def("cooldown.baseMs", 120_000, "rm-constants 0.39.u2 (was Cooldown.BASE_MS)", "the base ms of Cooldown");
        Tuning.def("cooldown.maxMs", 16 * 60_000, "rm-constants 0.39.u2 (was Cooldown.MAX_MS)", "the max ms of Cooldown");
        Tuning.def("cooldown.noRunMs", 30_000, "rm-constants 0.39.u2 (was Cooldown.NO_RUN_MS)", "S1 (MINING_PLAN 12): the idle starvation fix");
        // costs
        Tuning.def("costs.holdMs", 4_000, "rm-constants 0.39.u2 (was Costs.HOLD_MS)", "the hold ms of Costs");
        Tuning.def("costs.litAt", 8, "rm-constants 0.39.u2 (was Costs.LIT_AT)", "Block light this high keeps a point lit (spawning is far rarer there)");
        // craftJob
        Tuning.def("craftJob.craftsPerFill", 1, "rm-constants 0.39.u2 (was CraftJob.CRAFTS_PER_FILL)", "The bridge's crafts per grid fill");
        Tuning.def("craftJob.resultWaitTicks", 30, "rm-constants 0.39.u2 (was CraftJob.RESULT_WAIT_TICKS)", "Ticks to wait for the result slot after a fill before giving up ('the grid did not make ...')");
        Tuning.def("craftJob.tableWalkMinTicks", 40, "rm-constants 0.39.u2 (was CraftJob.TABLE_WALK_MIN_TICKS)", "Ticks the walk to a table runs at least before the bot checks Baritone is idle");
        Tuning.def("craftJob.tableOpenTicks", 60, "rm-constants 0.39.u2 (was CraftJob.TABLE_OPEN_TICKS)", "Ticks to wait for the table's screen to open");
        Tuning.def("craftJob.smeltTicks", 200, "rm-constants 0.39.u2 (was CraftJob.SMELT_TICKS)", "A vanilla furnace: 10 s an item");
        Tuning.def("craftJob.smeltCheckTries", 4, "rm-constants 0.39.u2 (was CraftJob.SMELT_CHECK_TRIES)", "Collect rounds at a furnace before 'made only N of M'");
        // craftPlanner
        Tuning.def("craftPlanner.maxDepth", 8, "rm-constants 0.39.u2 (was CraftPlanner.MAX_DEPTH)", "How deep missing ingredients are crafted or smelted first (16k disk <- 16k part <- 4k part <- 1k part <- processor <- raw processor <- silicon)");
        Tuning.def("craftPlanner.wideDepth", 2, "rm-constants 0.39.u2 (was CraftPlanner.WIDE_DEPTH)", "Down to this depth every alternative (up to CRAFT_ALTS) of a missing ingredient is tried");
        Tuning.def("craftPlanner.deepAlts", 4, "rm-constants 0.39.u2 (was CraftPlanner.DEEP_ALTS)", "Alternatives of a missing ingredient tried below WIDE_DEPTH (keeps a deep search small)");
        Tuning.def("craftPlanner.budget", 1500, "rm-constants 0.39.u2 (was CraftPlanner.BUDGET)", "the budget of CraftPlanner");
        Tuning.def("craftPlanner.craftAlts", 40, "rm-constants 0.39.u2 (was CraftPlanner.CRAFT_ALTS)", "How many alternatives of a missing crafting ingredient are tried");
        Tuning.def("craftPlanner.smeltAlts", 10, "rm-constants 0.39.u2 (was CraftPlanner.SMELT_ALTS)", "How many alternatives of a missing furnace input are tried");
        // crafting
        // creeperSprint
        // curves
        Tuning.def("curves.costC", 600, "rm-constants 0.39.u2 (was Curves.COST_C)", "Seconds at which a progress desire's value halves");
        Tuning.def("curves.foodW", 175, "rm-constants 0.39.u2 (was Curves.FOOD_W)", "the food w of Curves");
        // dangerMoves
        Tuning.def("dangerMoves.calmTicks", 100, "rm-constants 0.39.u2 (was DangerMoves.CALM_TICKS)", "the calm ticks of DangerMoves");
        Tuning.def("dangerMoves.maxTicks", 1800, "rm-constants 0.39.u2 (was DangerMoves.MAX_TICKS)", "the max ticks of DangerMoves");
        Tuning.def("dangerMoves.waterFloorScan", 24, "rm-constants 0.39.u2 (was DangerMoves.WATER_FLOOR_SCAN)", "How far down the water facts look for a floor");
        Tuning.def("dangerMoves.shoreCacheMs", 2_000, "rm-constants 0.39.u2 (was DangerMoves.SHORE_CACHE_MS)", "Review 0.39.a4 3: the shore scan is kept this long (and for the same cell)");
        // dangerOptions
        Tuning.def("dangerOptions.digS", 3, "rm-constants 0.39.u2 (was DangerOptions.DIG_S)", "Seconds to dig two cells down (or into a wall) and seal");
        Tuning.def("dangerOptions.pillarS", 1.5, "rm-constants 0.39.u2 (was DangerOptions.PILLAR_S)", "Seconds to dig two cells down (or into a wall) and seal");
        Tuning.def("dangerOptions.pathFactor", 0.6, "rm-constants 0.39.u2 (was DangerOptions.PATH_FACTOR)", "the path factor of DangerOptions");
        Tuning.def("dangerOptions.pursuitRange", 16, "rm-constants 0.39.u2 (was DangerOptions.PURSUIT_RANGE)", "A walker this far behind at the start loses the bot on the way");
        Tuning.def("dangerOptions.edgeS", 2, "rm-constants 0.39.u2 (was DangerOptions.EDGE_S)", "AA_STEP3 (TIME_MODEL)");
        // debugRules
        Tuning.def("debugRules.maxCells", 4096, "rm-constants 0.39.u2 (was DebugRules.MAX_CELLS)", "the max cells of DebugRules");
        Tuning.def("debugRules.eventsDefault", 20, "rm-constants 0.39.u2 (was DebugRules.EVENTS_DEFAULT)", "the events default of DebugRules");
        Tuning.def("debugRules.eventsMax", 300, "rm-constants 0.39.u2 (was DebugRules.EVENTS_MAX)", "the events max of DebugRules");
        Tuning.def("debugRules.changesRDefault", 8, "rm-constants 0.39.u2 (was DebugRules.CHANGES_R_DEFAULT)", "the changes r default of DebugRules");
        Tuning.def("debugRules.changesRMax", 64, "rm-constants 0.39.u2 (was DebugRules.CHANGES_R_MAX)", "the changes r max of DebugRules");
        Tuning.def("debugRules.changesMax", 50, "rm-constants 0.39.u2 (was DebugRules.CHANGES_MAX)", "the changes max of DebugRules");
        Tuning.def("debugRules.trailMinutesDefault", 10, "rm-constants 0.39.u2 (was DebugRules.TRAIL_MINUTES_DEFAULT)", "the trail minutes default of DebugRules");
        Tuning.def("debugRules.trailMinutesMax", 24 * 60, "rm-constants 0.39.u2 (was DebugRules.TRAIL_MINUTES_MAX)", "the trail minutes max of DebugRules");
        Tuning.def("debugRules.trailMax", 200, "rm-constants 0.39.u2 (was DebugRules.TRAIL_MAX)", "the trail max of DebugRules");
        Tuning.def("debugRules.incidentsList", 10, "rm-constants 0.39.u2 (was DebugRules.INCIDENTS_LIST)", "the incidents list of DebugRules");
        // discovery
        Tuning.def("discovery.caveBlocksMin", 16, "rm-constants 0.39.u2 (was Discovery.CAVE_BLOCKS_MIN)", "the cave blocks min of Discovery");
        Tuning.def("discovery.exposed", 8, "rm-constants 0.39.u2 (was Discovery.EXPOSED)", "the exposed of Discovery");
        Tuning.def("discovery.defaultTunnelPerOre", 60, "rm-constants 0.39.u2 (was Discovery.DEFAULT_TUNNEL_PER_ORE)", "the default tunnel per ore of Discovery");
        Tuning.def("discovery.minTunnel", 4, "rm-constants 0.39.u2 (was Discovery.MIN_TUNNEL)", "the min tunnel of Discovery");
        Tuning.def("discovery.maxTunnel", 2000, "rm-constants 0.39.u2 (was Discovery.MAX_TUNNEL)", "the max tunnel of Discovery");
        Tuning.def("discovery.seenCaveWithin", 64, "rm-constants 0.39.u2 (was Discovery.SEEN_CAVE_WITHIN)", "AA_ROUND3 5: a seen opening this close is the cheap cave option");
        Tuning.def("discovery.maxWalkPerCave", 3000, "rm-constants 0.39.u2 (was Discovery.MAX_WALK_PER_CAVE)", "AA_ROUND3 5: a seen opening this close is the cheap cave option");
        Tuning.def("discovery.exploreMinutes", 5, "rm-constants 0.39.u2 (was Discovery.EXPLORE_MINUTES)", "AA_ROUND3 5: a seen opening this close is the cheap cave option");
        Tuning.def("discovery.slab", 4, "rm-constants 0.39.u2 (was Discovery.SLAB)", "the slab of Discovery");
        Tuning.def("discovery.stairLeg", 30, "rm-constants 0.39.u2 (was Discovery.STAIR_LEG)", "aa-switch2: staircase levels per chain");
        // door
        Tuning.def("door.repeatMs", 30_000, "rm-constants 0.39.u2 (was Door.REPEAT_MS)", "The same driver and action are counted and logged again only after this long");
        // dropSweep
        Tuning.def("dropSweep.maxWalks", 20, "rm-constants 0.39.u2 (was DropSweep.MAX_WALKS)", "the max walks of DropSweep");
        Tuning.def("dropSweep.maxTicks", 1200, "rm-constants 0.39.u2 (was DropSweep.MAX_TICKS)", "60 s");
        Tuning.def("dropSweep.walkTicks", 80, "rm-constants 0.39.u2 (was DropSweep.WALK_TICKS)", "4 s per drop");
        Tuning.def("dropSweep.idleAfter", 15, "rm-constants 0.39.u2 (was DropSweep.IDLE_AFTER)", "a walk that went idle this early without the drop gone has given up */");
        // drownRisk
        Tuning.def("drownRisk.swimUp", 2.0, "rm-constants 0.39.u2 (was DrownRisk.SWIM_UP)", "the swim up of DrownRisk");
        Tuning.def("drownRisk.margin", 1.5, "rm-constants 0.39.u2 (was DrownRisk.MARGIN)", "the margin of DrownRisk");
        Tuning.def("drownRisk.k", 60, "rm-constants 0.39.u2 (was DrownRisk.K)", "the k of DrownRisk");
        Tuning.def("drownRisk.waterSlow", 5, "rm-constants 0.39.u2 (was DrownRisk.WATER_SLOW)", "Vanilla: breaking is 5x slower submerged (no Aqua Affinity) and 5x again off the ground");
        Tuning.def("drownRisk.dropS", 0.4, "rm-constants 0.39.u2 (was DrownRisk.DROP_S)", "the drop s of DrownRisk");
        Tuning.def("drownRisk.defaultTier", 2, "rm-constants 0.39.u2 (was DrownRisk.DEFAULT_TIER)", "The tier assumed when unknown (a stone pickaxe)");
        Tuning.def("drownRisk.placeS", 0.5, "rm-constants 0.39.u2 (was DrownRisk.PLACE_S)", "Seconds to place one block (aim, click)");
        Tuning.def("drownRisk.surfaceScan", 32, "rm-constants 0.39.u2 (was DrownRisk.SURFACE_SCAN)", "The deepest water column counted per cell");
        // exploreRules
        Tuning.def("exploreRules.seen", 2, "rm-constants 0.39.u2 (was ExploreRules.SEEN)", "the seen of ExploreRules");
        Tuning.def("exploreRules.rings", 24, "rm-constants 0.39.u2 (was ExploreRules.RINGS)", "the rings of ExploreRules");
        Tuning.def("exploreRules.defaultMinutes", 5, "rm-constants 0.39.u2 (was ExploreRules.DEFAULT_MINUTES)", "the default minutes of ExploreRules");
        Tuning.def("exploreRules.maxMinutes", 30, "rm-constants 0.39.u2 (was ExploreRules.MAX_MINUTES)", "the max minutes of ExploreRules");
        Tuning.def("exploreRules.walkTicks", 20 * 90, "rm-constants 0.39.u2 (was ExploreRules.WALK_TICKS)", "A walk to a chunk: until Baritone is done or this many ticks (90 s)");
        Tuning.def("exploreRules.arrived", 24, "rm-constants 0.39.u2 (was ExploreRules.ARRIVED)", "the arrived of ExploreRules");
        Tuning.def("exploreRules.gatherGapChunks", 2, "rm-constants 0.39.u2 (was ExploreRules.GATHER_GAP_CHUNKS)", "0.33.1: new chunks walked between two gathers");
        Tuning.def("exploreRules.gatherShare", 3, "rm-constants 0.39.u2 (was ExploreRules.GATHER_SHARE)", "0.33.1: new chunks walked between two gathers");
        Tuning.def("exploreRules.gatherEndTicks", 600, "rm-constants 0.39.u2 (was ExploreRules.GATHER_END_TICKS)", "the gather end ticks of ExploreRules");
        // exploreWords
        Tuning.def("exploreWords.defaultMinutes", 5, "rm-constants 0.39.u2 (was ExploreWords.DEFAULT_MINUTES)", "the default minutes of ExploreWords");
        Tuning.def("exploreWords.findMinutes", 10, "rm-constants 0.39.u2 (was ExploreWords.FIND_MINUTES)", "the find minutes of ExploreWords");
        Tuning.def("exploreWords.maxMinutes", 30, "rm-constants 0.39.u2 (was ExploreWords.MAX_MINUTES)", "the max minutes of ExploreWords");
        Tuning.def("exploreWords.rings", 24, "rm-constants 0.39.u2 (was ExploreWords.RINGS)", "the rings of ExploreWords");
        Tuning.def("exploreWords.maxFromStart", 16, "rm-constants 0.39.u2 (was ExploreWords.MAX_FROM_START)", "How far (chunks, either axis) from where it started it goes, so the walk home stays short (256 blocks)");
        Tuning.def("exploreWords.waterRings", 4, "0.39.z68 (owner 2026-10-25: wood on the surface; run Y 09:26-09:31: the explore went into the open sea)", "an explore for a surface target (GenWhere SURFACE) counts a chunk the client knows is water at its centre this many rings farther (it prefers land; an unseen chunk is not known: no extra)");
        Tuning.def("exploreWords.caveAir", 40, "rm-constants 0.39.u2 (was ExploreWords.CAVE_AIR)", "A cave under the bot");
        // failures
        Tuning.def("failures.retryMs", 10 * 60_000, "rm-constants 0.39.u2 (was Failures.RETRY_MS)", "the retry ms of Failures");
        Tuning.def("failures.retryMaxMs", 60 * 60_000, "rm-constants 0.39.u2 (was Failures.RETRY_MAX_MS)", "the retry max ms of Failures");
        Tuning.def("failures.cdBaseMs", 120_000, "rm-constants 0.39.u2 (was Failures.CD_BASE_MS)", "the cd base ms of Failures");
        Tuning.def("failures.cdMaxMs", 16 * 60_000, "rm-constants 0.39.u2 (was Failures.CD_MAX_MS)", "the cd max ms of Failures");
        Tuning.def("failures.moved", 16, "rm-constants 0.39.u2 (was Failures.MOVED)", "the moved of Failures");
        // farmPlant
        Tuning.def("farmPlant.waterR", 4, "rm-constants 0.39.u2 (was FarmPlant.WATER_R)", "Farmland within this many blocks (each way) of water stays wet");
        Tuning.def("farmPlant.maxSide", 33, "rm-constants 0.39.u2 (was FarmPlant.MAX_SIDE)", "The largest box side");
        // farmPlanting
        Tuning.def("farmPlanting.maxTicks", 20L * 60 * 5, "rm-constants 0.39.u2 (was FarmPlanting.MAX_TICKS)", "The longest planting job, in ticks (5 minutes)");
        // farmRules
        Tuning.def("farmRules.farmR", 6, "rm-constants 0.39.u2 (was FarmRules.FARM_R)", "Crops within this many blocks of the farm spot");
        Tuning.def("farmRules.farmFree", 4, "rm-constants 0.39.u2 (was FarmRules.FARM_FREE)", "A round that ends with this many free bag slots or fewer puts things away at the base");
        // fishRules
        Tuning.def("fishRules.defaultN", 4, "rm-constants 0.39.u2 (was FishRules.DEFAULT_N)", "the default n of FishRules");
        Tuning.def("fishRules.maxMinutes", 30, "rm-constants 0.39.u2 (was FishRules.MAX_MINUTES)", "the max minutes of FishRules");
        Tuning.def("fishRules.range", 16, "rm-constants 0.39.u2 (was FishRules.RANGE)", "the range of FishRules");
        Tuning.def("fishRules.minCast", 3, "rm-constants 0.39.u2 (was FishRules.MIN_CAST)", "the min cast of FishRules");
        Tuning.def("fishRules.maxCast", 9, "rm-constants 0.39.u2 (was FishRules.MAX_CAST)", "the max cast of FishRules");
        Tuning.def("fishRules.biteWait", 40 * 20L, "rm-constants 0.39.u2 (was FishRules.BITE_WAIT)", "Ticks: no bite for this long after a cast = reel in and cast again (the bobber may sit in a bad spot)");
        Tuning.def("fishRules.recastDelay", 15, "rm-constants 0.39.u2 (was FishRules.RECAST_DELAY)", "Ticks between a reel and the next cast (the bobber is gone)");
        Tuning.def("fishRules.countMax", 15 * 60 * 20L, "rm-constants 0.39.u2 (was FishRules.COUNT_MAX)", "A count run stops after this long (ticks), like hunt's 10 minutes, but fishing is slow");
        // fishing
        Tuning.def("fishing.idleEnd", 60 * 20, "rm-constants 0.39.u2 (was Fishing.IDLE_END)", "the idle end of Fishing");
        Tuning.def("fishing.maxWalks", 4, "rm-constants 0.39.u2 (was Fishing.MAX_WALKS)", "the max walks of Fishing");
        Tuning.def("fishing.walkTicks", 60, "rm-final 0.39.u3 (was an inline literal in Fishing)", "ticks the fish step gives Baritone to walk to the water before it looks again");
        Tuning.def("fishing.idleRecheck", 100, "rm-final 0.39.u3 (was an inline literal in Fishing)", "ticks between two looks for water when none is in reach");
        Tuning.def("fishing.handRetry", 20, "rm-final 0.39.u3 (was an inline literal in Fishing)", "ticks before the rod is tried to the hand again");
        Tuning.def("fishing.aimTicks", 5, "rm-final 0.39.u3 (was an inline literal in Fishing)", "ticks the camera gets to turn before a cast, and between a reel and the next step");
        Tuning.def("fishing.castRest", 10, "rm-final 0.39.u3 (was an inline literal in Fishing)", "ticks after a cast before the bobber is read");
        Tuning.def("fishing.scanDown", 4, "rm-final 0.39.u3 (was an inline literal in Fishing)", "blocks below the bot the water-surface scan reaches");
        Tuning.def("fishing.scanUp", 2, "rm-final 0.39.u3 (was an inline literal in Fishing)", "blocks above the bot the water-surface scan reaches");
        // fleeHeading
        Tuning.def("fleeHeading.clear", 2.5, "rm-constants 0.39.u2 (was FleeHeading.CLEAR)", "the clear of FleeHeading");
        // foodModel
        Tuning.def("foodModel.horizonMin", 60, "rm-constants 0.39.u2 (was FoodModel.HORIZON_MIN)", "the horizon min of FoodModel");
        Tuning.def("foodModel.minStock", 8, "rm-constants 0.39.u2 (was FoodModel.MIN_STOCK)", "the min stock of FoodModel");
        Tuning.def("foodModel.maxStock", 64, "rm-constants 0.39.u2 (was FoodModel.MAX_STOCK)", "the max stock of FoodModel");
        Tuning.def("foodModel.urgentFood", 6, "rm-constants 0.39.u2 (was FoodModel.URGENT_FOOD)", "At or below this the bar is urgent");
        Tuning.def("foodModel.stockBase", 25, "rm-constants 0.39.u2 (was FoodModel.STOCK_BASE)", "the stock base of FoodModel");
        Tuning.def("foodModel.stockW", 35, "rm-constants 0.39.u2 (was FoodModel.STOCK_W)", "the stock w of FoodModel");
        Tuning.def("foodModel.handMean", 0.4, "rm-constants 0.39.u2 (was FoodModel.HAND_MEAN)", "Energy points per minute when nothing is measured for a kind yet (hand values, replaced after 2 samples)");
        // foodOptions
        Tuning.def("foodOptions.herdMax", 400, "rm-constants 0.39.u2 (was FoodOptions.HERD_MAX)", "Herds this far or more are not offered (a round trip past the horizon)");
        Tuning.def("foodOptions.herdMinConf", 0.05, "rm-constants 0.39.u2 (was FoodOptions.HERD_MIN_CONF)", "Herds this far or more are not offered (a round trip past the horizon)");
        Tuning.def("foodOptions.eatCost", 2, "rm-constants 0.39.u2 (was FoodOptions.EAT_COST)", "the eat cost of FoodOptions");
        // foodPlan
        Tuning.def("foodPlan.low", 10, "rm-constants 0.39.u2 (was FoodPlan.LOW)", "Below this food level (of 20), check lists food first");
        // furnaceJobs
        Tuning.def("furnaceJobs.smeltMs", 10_000, "rm-constants 0.39.u2 (was FurnaceJobs.SMELT_MS)", "A vanilla furnace: 10 s an item");
        Tuning.def("furnaceJobs.slackMs", 2_000, "rm-constants 0.39.u2 (was FurnaceJobs.SLACK_MS)", "Added to a job's due time (the first item lights the furnace, the server's tick rate)");
        Tuning.def("furnaceJobs.expireMs", 30 * 60_000L, "rm-constants 0.39.u2 (was FurnaceJobs.EXPIRE_MS)", "A job is forgotten this long after it was due (package H's proposal), counted from this session's start at the earliest");
        Tuning.def("furnaceJobs.retryMs", 5 * 60_000L, "rm-constants 0.39.u2 (was FurnaceJobs.RETRY_MS)", "A pickup that couldn't run (busy, failed) is tried again after this");
        Tuning.def("furnaceJobs.stallMs", 60_000, "rm-constants 0.39.u2 (was FurnaceJobs.STALL_MS)", "Past its due time, no new output for this long while input is left");
        Tuning.def("furnaceJobs.busyWaitTicks", 1200, "rm-constants 0.39.u2 (was FurnaceJobs.BUSY_WAIT_TICKS)", "Every furnace busy: look again after this many ticks (a minute), at most BUSY_ROUNDS times");
        Tuning.def("furnaceJobs.busyRounds", 3, "rm-constants 0.39.u2 (was FurnaceJobs.BUSY_ROUNDS)", "the busy rounds of FurnaceJobs");
        Tuning.def("furnaceJobs.foreignFuelSmall", 16, "rm-constants 0.39.u2 (was FurnaceJobs.FOREIGN_FUEL_SMALL)", "Most a foreign fuel may smelt before the bot tops up with its own (16 items = 160 s of burning to wait out)");
        // goals
        Tuning.def("goals.high", 20, "rm-constants 0.39.u2 (was Goals.HIGH)", "the high of Goals");
        Tuning.def("goals.oreDefault", 8, "rm-constants 0.39.u2 (was Goals.ORE_DEFAULT)", "the ore default of Goals");
        Tuning.def("goals.legRestMs", 0, "0.39.z42 (run C 20:27:45-20:28:15: the order rested cooldown.noRunMs 30 s after its explore leg)", "ms an owner order waits after one of its legs ended done (an explore that found the source) before its next leg; 0: the next leg starts at the next pick");
        Tuning.def("goals.freshMs", 5 * 60_000,"rm-constants 0.39.u2 (was Goals.FRESH_MS)", "A fresh goal may interrupt the running task (once) within this time");
        // gridLoop
        Tuning.def("gridLoop.maxPerCell", 64, "rm-constants 0.39.u2 (was GridLoop.MAX_PER_CELL)", "A stack per cell at most (and never more than the item's own stack size)");
        Tuning.def("gridLoop.clearTicks", 4, "rm-constants 0.39.u2 (was GridLoop.CLEAR_TICKS)", "Ticks after a clear before the next fill (the cleared items settle in the bag)");
        Tuning.def("gridLoop.settleMin", 2, "rm-constants 0.39.u2 (was GridLoop.SETTLE_MIN)", "Ticks after the shift-click before the batch is counted when it all arrived");
        Tuning.def("gridLoop.settleMax", 40, "rm-constants 0.39.u2 (was GridLoop.SETTLE_MAX)", "Ticks after the shift-click before the batch is counted when it all arrived");
        // guardCore
        Tuning.def("guardCore.maxLeaseVolume", 4096, "rm-constants 0.39.u2 (was GuardCore.MAX_LEASE_VOLUME)", "The biggest box a lease may cover (the bridge's dig limit)");
        Tuning.def("guardCore.maxForceVolume", 64, "rm-constants 0.39.u2 (was GuardCore.MAX_FORCE_VOLUME)", "A force lease");
        Tuning.def("guardCore.leaseTimeoutTicks", 100, "rm-constants 0.39.u2 (was GuardCore.LEASE_TIMEOUT_TICKS)", "Ticks without a heartbeat after which a lease dies");
        // help
        Tuning.def("help.far", 48, "rm-constants 0.39.u2 (was Help.FAR)", "the far of Help");
        Tuning.def("help.comeFrom", 16, "rm-constants 0.39.u2 (was Help.COME_FROM)", "the come from of Help");
        Tuning.def("help.giveMin", 8, "rm-constants 0.39.u2 (was Help.GIVE_MIN)", "the give min of Help");
        Tuning.def("help.giveN", 32, "rm-constants 0.39.u2 (was Help.GIVE_N)", "the give n of Help");
        Tuning.def("help.torchesMin", 4, "rm-constants 0.39.u2 (was Help.TORCHES_MIN)", "the torches min of Help");
        Tuning.def("help.lightR", 8, "rm-constants 0.39.u2 (was Help.LIGHT_R)", "the light r of Help");
        Tuning.def("help.mobsMax", 3, "rm-constants 0.39.u2 (was Help.MOBS_MAX)", "the mobs max of Help");
        Tuning.def("help.cap", 74, "rm-constants 0.39.u2 (was Help.CAP)", "the cap of Help");
        // hitLog
        Tuning.def("hitLog.deathHits", 20, "rm-constants 0.39.u2 (was HitLog.DEATH_HITS)", "the death hits of HitLog");
        // holdRules
        Tuning.def("holdRules.defendR", 4, "rm-constants 0.39.u2 (was HoldRules.DEFEND_R)", "the defend r of HoldRules");
        Tuning.def("holdRules.guardR", 8, "rm-constants 0.39.u2 (was HoldRules.GUARD_R)", "the guard r of HoldRules");
        // hostileRules
        Tuning.def("hostileRules.cap", 100, "rm-constants 0.39.u2 (was HostileRules.CAP)", "At most this many ids on the list");
        Tuning.def("hostileRules.maxAttackers", 16, "rm-constants 0.39.u2 (was HostileRules.MAX_ATTACKERS)", "At most this many attackers are remembered at once (oldest dropped)");
        Tuning.def("hostileRules.strongHp", 100, "rm-constants 0.39.u2 (was HostileRules.STRONG_HP)", "A stranger with this much max health or more is fled from, not fought (the combat plan's boss bar, 2.1)");
        Tuning.def("hostileRules.strongHits", 10, "rm-constants 0.39.u2 (was HostileRules.STRONG_HITS)", "... or with this many times the bot's own weapon hit");
        // hotbarKeeper
        Tuning.def("hotbarKeeper.idleTicks", 40, "rm-constants 0.39.u2 (was HotbarKeeper.IDLE_TICKS)", "Ticks of quiet before an idle swap");
        Tuning.def("hotbarKeeper.gap", 10, "rm-constants 0.39.u2 (was HotbarKeeper.GAP)", "Ticks of quiet before an idle swap");
        Tuning.def("hotbarKeeper.startTicks", 200, "rm-constants 0.39.u2 (was HotbarKeeper.START_TICKS)", "Ticks of quiet before an idle swap");
        // houseGround
        Tuning.def("houseGround.maxDepth", 4, "rm-constants 0.39.u2 (was HouseGround.MAX_DEPTH)", "The deepest pillar under a floor cell");
        Tuning.def("houseGround.height", 5, "rm-constants 0.39.u2 (was HouseGround.HEIGHT)", "A house chosen from the terrain is this many blocks high (floor to roof)");
        // housePlan
        Tuning.def("housePlan.minSide", 7, "rm-constants 0.39.u2 (was HousePlan.MIN_SIDE)", "The smallest area: a 5x5 inside with 1-thick walls, floor and roof");
        Tuning.def("housePlan.minHeight", 5, "rm-constants 0.39.u2 (was HousePlan.MIN_HEIGHT)", "The smallest area: a 5x5 inside with 1-thick walls, floor and roof");
        Tuning.def("housePlan.digMax", 1000, "rm-constants 0.39.u2 (was HousePlan.DIG_MAX)", "A box dig over this many cells asks for confirm");
        Tuning.def("housePlan.scanRadius", 4, "rm-constants 0.39.u2 (was HousePlan.SCAN_RADIUS)", "The house's own scan");
        // hungerConserve
        // ironOptions
        Tuning.def("ironOptions.clear", 10, "rm-constants 0.39.u2 (was IronOptions.CLEAR)", "the clear of IronOptions");
        Tuning.def("ironOptions.placeBlock", 5, "rm-constants 0.39.u2 (was IronOptions.PLACE_BLOCK)", "the place block of IronOptions");
        Tuning.def("ironOptions.digBlock", 3, "rm-constants 0.39.u2 (was IronOptions.DIG_BLOCK)", "the dig block of IronOptions");
        Tuning.def("ironOptions.caveTime", 120, "rm-constants 0.39.u2 (was IronOptions.CAVE_TIME)", "the cave time of IronOptions");
        Tuning.def("ironOptions.stripTime", 200, "rm-constants 0.39.u2 (was IronOptions.STRIP_TIME)", "the strip time of IronOptions");
        Tuning.def("ironOptions.stale", 1.5, "rm-constants 0.39.u2 (was IronOptions.STALE)", "the stale of IronOptions");
        Tuning.def("ironOptions.caveFace", 2, "rm-constants 0.39.u2 (was IronOptions.CAVE_FACE)", "the cave face of IronOptions");
        Tuning.def("ironOptions.digDeepBlock", 6, "rm-constants 0.39.u2 (was IronOptions.DIG_DEEP_BLOCK)", "the dig deep block of IronOptions");
        Tuning.def("ironOptions.digHard", 40, "rm-constants 0.39.u2 (was IronOptions.DIG_HARD)", "the dig hard of IronOptions");
        Tuning.def("ironOptions.stripBlocks", 60, "rm-constants 0.39.u2 (was IronOptions.STRIP_BLOCKS)", "Tunnel cells a strip digs for one find (its wear term: each cell is IStripProcess.TUNNEL_HEIGHT blocks, feet and head)");
        Tuning.def("ironOptions.digMax", 16, "rm-constants 0.39.u2 (was IronOptions.DIG_MAX)", "the dig max of IronOptions");
        Tuning.def("ironOptions.pillarMinUp", 3, "rm-constants 0.39.u2 (was IronOptions.PILLAR_MIN_UP)", "the pillar min up of IronOptions");
        Tuning.def("ironOptions.smeltWalk", 24, "rm-constants 0.39.u2 (was IronOptions.SMELT_WALK)", "the smelt walk of IronOptions");
        Tuning.def("ironOptions.furnaceCobble", 8, "rm-constants 0.39.u2 (was IronOptions.FURNACE_COBBLE)", "the furnace cobble of IronOptions");
        Tuning.def("ironOptions.smeltHereCost", 10, "rm-constants 0.39.u2 (was IronOptions.SMELT_HERE_COST)", "the smelt here cost of IronOptions");
        Tuning.def("ironOptions.defaultN", 3, "rm-constants 0.39.u2 (was IronOptions.DEFAULT_N)", "the default n of IronOptions");
        // itemWorthSource
        Tuning.def("itemWorthSource.harmP", 0.5f, "rm-constants 0.39.u2 (was ItemWorthSource.HARM_P)", "A harmful effect that happens at least this often makes a food poison");
        // jobPort
        Tuning.def("jobPort.timeoutMs", 20 * 60_000, "rm-constants 0.39.u2 (was JobPort.TIMEOUT_MS)", "the timeout ms of JobPort");
        Tuning.def("jobPort.noProgressMs", 180_000, "rm-constants 0.39.u2 (was JobPort.NO_PROGRESS_MS)", "the no progress ms of JobPort");
        Tuning.def("jobPort.maxMs", 60 * 60_000, "rm-constants 0.39.u2 (was JobPort.MAX_MS)", "the max ms of JobPort");
        // jobs
        Tuning.def("jobs.travelFails", 3, "rm-constants 0.39.u2 (was Jobs.TRAVEL_FAILS)", "the travel fails of Jobs");
        // kelpRules
        Tuning.def("kelpRules.defaultN", 8, "rm-constants 0.39.u2 (was KelpRules.DEFAULT_N)", "the default n of KelpRules");
        // kelping
        // kit
        Tuning.def("kit.minRecover", 2, "rm-constants 0.39.u2 (was Kit.MIN_RECOVER)", "Under this missing worth there is nothing to go back for");
        Tuning.def("kit.minStash", 3, "rm-constants 0.39.u2 (was Kit.MIN_STASH)", "Under this loot worth there is nothing to stash");
        Tuning.def("kit.stashLead", 1_500, "rm-constants 0.39.u2 (was Kit.STASH_LEAD)", "The stash rises over this many ticks before dusk (75 s)");
        Tuning.def("kit.farTrip", 64, "rm-constants 0.39.u2 (was Kit.FAR_TRIP)", "A trip this far from the base is a far trip (blocks)");
        // ledger
        Tuning.def("ledger.confirmAfter", 5, "rm-constants 0.39.u2 (was Ledger.CONFIRM_AFTER)", "A pending break is looked at after this many ticks, and dropped when the cell is still full after the max");
        Tuning.def("ledger.confirmMax", 40, "rm-constants 0.39.u2 (was Ledger.CONFIRM_MAX)", "A pending break is looked at after this many ticks, and dropped when the cell is still full after the max");
        // lightGrid
        Tuning.def("lightGrid.step", 6, "rm-constants 0.39.u2 (was LightGrid.STEP)", "the step of LightGrid");
        Tuning.def("lightGrid.maxR", 32, "rm-constants 0.39.u2 (was LightGrid.MAX_R)", "the max r of LightGrid");
        Tuning.def("lightGrid.maxSpots", 64, "rm-constants 0.39.u2 (was LightGrid.MAX_SPOTS)", "the max spots of LightGrid");
        // litter
        Tuning.def("litter.surfaceS", 30, "rm-constants 0.39.u2 (was Litter.SURFACE_S)", "Seconds of litter per block left standing, by context");
        Tuning.def("litter.caveS", 5, "rm-constants 0.39.u2 (was Litter.CAVE_S)", "Seconds of litter per block left standing, by context");
        Tuning.def("litter.sealedS", 2, "rm-constants 0.39.u2 (was Litter.SEALED_S)", "Seconds of litter per block left standing, by context");
        Tuning.def("litter.nearBuild", 16, "rm-constants 0.39.u2 (was Litter.NEAR_BUILD)", "A block this close to a known place, area edge or player build is on show");
        Tuning.def("litter.far", 9999, "rm-constants 0.39.u2 (was Litter.FAR)", "A block this close to a known place, area edge or player build is on show");
        Tuning.def("litter.cleanupExtraS", 0.5, "rm-constants 0.39.u2 (was Litter.CLEANUP_EXTRA_S)", "Extra seconds per block to take it down on top of the break time (aim, drop, step)");
        Tuning.def("litter.unknownSavedS", 60, "rm-constants 0.39.u2 (was Litter.UNKNOWN_SAVED_S)", "Time saved by a crossing when the way around is unknown");
        Tuning.def("litter.placeS", 0.6, "rm-constants 0.39.u2 (was Litter.PLACE_S)", "Seconds to place one scaffold block (jump, look, place)");
        Tuning.def("litter.reachUp", 5, "rm-constants 0.39.u2 (was Litter.REACH_UP)", "Standing on the ground the bot reaches this many blocks above its feet's level with the trunk in sight");
        Tuning.def("litter.logValueS", 4, "rm-constants 0.39.u2 (was Litter.LOG_VALUE_S)", "What a log is worth when it has to be found elsewhere (seconds)");
        // mineNotes
        Tuning.def("mineNotes.retryMax", 6000, "rm-constants 0.39.u2 (was MineNotes.RETRY_MAX)", "S1: after a failed write the next try waits FLUSH_AFTER, doubling per failure, at most RETRY_MAX ticks (5 min)");
        // mineRules
        Tuning.def("mineRules.protectMargin", 16, "rm-constants 0.39.u2 (was MineRules.PROTECT_MARGIN)", "Policy: the distance Baritone's free mine keeps from protect boxes (the guard's no-break)");
        Tuning.def("mineRules.leaseMax", 4096, "rm-constants 0.39.u2 (was MineRules.LEASE_MAX)", "A lease covers at most this many blocks (GuardCore.MAX_LEASE_VOLUME)");
        Tuning.def("mineRules.atVein", 8, "rm-constants 0.39.u2 (was MineRules.AT_VEIN)", "The at form's vein: at most this many cells, the target included");
        // mining
        Tuning.def("mining.gatherMax", 8, "rm-constants 0.39.u2 (was Mining.GATHER_MAX)", "0.23.1: at most this many gathers (a tree, a surface vein) per explore/find run");
        Tuning.def("mining.gatherEvery", 40, "rm-constants 0.39.u2 (was Mining.GATHER_EVERY)", "0.23.1: at most this many gathers (a tree, a surface vein) per explore/find run");
        // mobDamage
        Tuning.def("mobDamage.alpha", 0.3, "rm-constants 0.39.u2 (was MobDamage.ALPHA)", "the alpha of MobDamage");
        Tuning.def("mobDamage.minSamples", 3, "rm-constants 0.39.u2 (was MobDamage.MIN_SAMPLES)", "the min samples of MobDamage");
        // moddedSolids
        Tuning.def("moddedSolids.low", 0.2, "rm-constants 0.39.u2 (was ModdedSolids.LOW)", "Collision shapes up to this high (carpets, plates, modded farmland edges) stay walk-through");
        // moveRules
        Tuning.def("moveRules.defaultDanger", 4, "rm-constants 0.39.u2 (was MoveRules.DEFAULT_DANGER)", "The owner's default (AREAS_PLAN 10.7)");
        Tuning.def("moveRules.outSlack", 2, "rm-constants 0.39.u2 (was MoveRules.OUT_SLACK)", "Slack beyond the shortest way out a cell may lie and still be walked (round obstacles)");
        // nearZone
        Tuning.def("nearZone.defaultR", 16, "rm-constants 0.39.u2 (was NearZone.DEFAULT_R)", "the default r of NearZone");
        Tuning.def("nearZone.minR", 4, "rm-constants 0.39.u2 (was NearZone.MIN_R)", "the min r of NearZone");
        Tuning.def("nearZone.maxR", 64, "rm-constants 0.39.u2 (was NearZone.MAX_R)", "the max r of NearZone");
        Tuning.def("nearZone.yHalf", 16, "rm-constants 0.39.u2 (was NearZone.Y_HALF)", "Blocks below and above the owner's feet the zone reaches");
        Tuning.def("nearZone.unknownNoteMs", 10 * 60_000L, "rm-constants 0.39.u2 (was NearZone.UNKNOWN_NOTE_MS)", "Owner's spot unknown this long while the zone is on (and the owner online)");
        // news
        Tuning.def("news.death", 4, "rm-constants 0.39.u2 (was News.DEATH)", "the death of News");
        Tuning.def("news.damage", 3, "rm-constants 0.39.u2 (was News.DAMAGE)", "the damage of News");
        Tuning.def("news.tool", 3, "rm-constants 0.39.u2 (was News.TOOL)", "the tool of News");
        Tuning.def("news.detour", 2, "rm-constants 0.39.u2 (was News.DETOUR)", "the detour of News");
        Tuning.def("news.hostile", 2, "rm-constants 0.39.u2 (was News.HOSTILE)", "the hostile of News");
        Tuning.def("news.time", 1, "rm-constants 0.39.u2 (was News.TIME)", "the time of News");
        // nightWork
        Tuning.def("nightWork.shaft", 2, "rm-constants 0.39.u2 (was NightWork.SHAFT)", "the shaft of NightWork");
        Tuning.def("nightWork.stairs", 24, "rm-constants 0.39.u2 (was NightWork.STAIRS)", "the stairs of NightWork");
        // options
        Tuning.def("options.maxSwitches", 4, "rm-constants 0.39.u2 (was Options.MAX_SWITCHES)", "the max switches of Options");
        Tuning.def("options.retryMs", 10 * 60_000, "rm-constants 0.39.u2 (was Options.RETRY_MS)", "A failed option is skipped this long per failure (at most an hour)");
        Tuning.def("options.retryMaxMs", 60 * 60_000, "rm-constants 0.39.u2 (was Options.RETRY_MAX_MS)", "A failed option is skipped this long per failure (at most an hour)");
        // oreDetour
        Tuning.def("oreDetour.cap", 8, "rm-constants 0.39.u2 (was OreDetour.CAP)", "the cap of OreDetour");
        Tuning.def("oreDetour.maxUp", 4, "rm-constants 0.39.u2 (was OreDetour.MAX_UP)", "the max up of OreDetour");
        // oreStats
        Tuning.def("oreStats.band", 8, "rm-constants 0.39.u2 (was OreStats.BAND)", "The peak is the busiest band of this many blocks");
        // oreValue
        Tuning.def("oreValue.dropS", 60, "rm-constants 0.39.u2 (was OreValue.DROP_S)", "the drop s of OreValue");
        Tuning.def("oreValue.digS", 1.2, "rm-constants 0.39.u2 (was OreValue.DIG_S)", "Dig time per ore block with the right tool (s)");
        // ownTable
        // ownerFix
        Tuning.def("ownerFix.maxAgeMs", 10_000, "rm-constants 0.39.u2 (was OwnerFix.MAX_AGE_MS)", "the max age ms of OwnerFix");
        Tuning.def("ownerFix.futureSlackMs", 2_000, "rm-constants 0.39.u2 (was OwnerFix.FUTURE_SLACK_MS)", "A fix 'from the future' (the clock was set back) is refused beyond this");
        // paperPlan
        // placeRules
        Tuning.def("placeRules.mobWaitTicks", 200, "rm-constants 0.39.u2 (was PlaceRules.MOB_WAIT_TICKS)", "0.30.7: a mob in the cell is waited for this long (ticks, 10 s) before the place step gives up");
        Tuning.def("placeRules.emptyCorpseWaitTicks", 1800, "rm-constants 0.39.u2 (was PlaceRules.EMPTY_CORPSE_WAIT_TICKS)", "0.30.7 (live probe): an emptied corpse the client still lists is waited for this long");
        Tuning.def("placeRules.leaseMax", 4096, "rm-constants 0.39.u2 (was PlaceRules.LEASE_MAX)", "The most one lease may cover (GuardCore.MAX_LEASE_VOLUME), and a force lease (MAX_FORCE_VOLUME)");
        Tuning.def("placeRules.forceMax", 64, "rm-constants 0.39.u2 (was PlaceRules.FORCE_MAX)", "The most one lease may cover (GuardCore.MAX_LEASE_VOLUME), and a force lease (MAX_FORCE_VOLUME)");
        Tuning.def("placeRules.bigDig", 300, "rm-constants 0.39.u2 (was PlaceRules.BIG_DIG)", "A dig bigger than this restocks its stone pickaxes first");
        Tuning.def("placeRules.stonePicksDefault", 3, "rm-constants 0.39.u2 (was PlaceRules.STONE_PICKS_DEFAULT)", "the stone picks default of PlaceRules");
        // placedPlan
        Tuning.def("placedPlan.defaultRadius", 24, "rm-constants 0.39.u2 (was PlacedPlan.DEFAULT_RADIUS)", "The walk-back limit of 'restore placed' without a radius");
        // planner
        // policyStats
                // predictions
        Tuning.def("predictions.tolerance", 0.25, "rm-constants 0.39.u2 (was Predictions.TOLERANCE)", "the tolerance of Predictions");
        Tuning.def("predictions.minSamples", 5, "rm-constants 0.39.u2 (was Predictions.MIN_SAMPLES)", "the min samples of Predictions");
        Tuning.def("predictions.last", 20, "rm-constants 0.39.u2 (was Predictions.LAST)", "the last of Predictions");
        // reconnectRules
        Tuning.def("reconnectRules.laterWait", 36000, "rm-constants 0.39.u2 (was ReconnectRules.LATER_WAIT)", "T4: the wait after those, in ticks");
        Tuning.def("reconnectRules.giveUpMs", 24L * 3_600_000L, "rm-constants 0.39.u2 (was ReconnectRules.GIVE_UP_MS)", "T4: it stops trying this long after it first found itself out of a world");
        Tuning.def("reconnectRules.perHour", 3, "rm-constants 0.39.u2 (was ReconnectRules.PER_HOUR)", "the per hour of ReconnectRules");
        Tuning.def("reconnectRules.timeoutDefaultS", 60, "rm-constants 0.39.u2 (was ReconnectRules.TIMEOUT_DEFAULT_S)", "the timeout default s of ReconnectRules");
        Tuning.def("reconnectRules.timeoutMinS", 15, "rm-constants 0.39.u2 (was ReconnectRules.TIMEOUT_MIN_S)", "the timeout min s of ReconnectRules");
        Tuning.def("reconnectRules.timeoutMaxS", 600, "rm-constants 0.39.u2 (was ReconnectRules.TIMEOUT_MAX_S)", "the timeout max s of ReconnectRules");
        // reflexNotes
        Tuning.def("reflexNotes.noFoodAt", 6, "rm-constants 0.39.u2 (was ReflexNotes.NO_FOOD_AT)", "the no food at of ReflexNotes");
        // reflexRules
        Tuning.def("reflexRules.eatFood", 14, "rm-constants 0.39.u2 (was ReflexRules.EAT_FOOD)", "eat at this food level or below");
        Tuning.def("reflexRules.goldenBelow", 12f, "rm-constants 0.39.u2 (was ReflexRules.GOLDEN_BELOW)", "health under 6 hearts");
        Tuning.def("reflexRules.look", 8, "rm-constants 0.39.u2 (was ReflexRules.LOOK)", "monsters within this many blocks count");
        Tuning.def("reflexRules.lookHurt", 24, "rm-constants 0.39.u2 (was ReflexRules.LOOK_HURT)", "... or this many after a hit");
        Tuning.def("reflexRules.hurtTicks", 100, "rm-constants 0.39.u2 (was ReflexRules.HURT_TICKS)", "'after a hit' lasts this long");
        Tuning.def("reflexRules.reach", 2.8, "rm-constants 0.39.u2 (was ReflexRules.REACH)", "attack from this close");
        Tuning.def("reflexRules.urgent", 5, "rm-constants 0.39.u2 (was ReflexRules.URGENT)", "a monster this close stops a bridge job (as the bridge did)");
        Tuning.def("reflexRules.eatUrgent", 6, "rm-constants 0.39.u2 (was ReflexRules.EAT_URGENT)", "aa-food: at or below this the bar is urgent");
        // reflexes
        Tuning.def("reflexes.forcedRange", 24, "rm-constants 0.39.u2 (was Reflexes.FORCED_RANGE)", "---- attack | nearest (C1, 0.20.5)");
        Tuning.def("reflexes.forcedTicks", 600, "rm-constants 0.39.u2 (was Reflexes.FORCED_TICKS)", "30 s");
        // replan
        Tuning.def("replan.refill", 0.05, "rm-constants 0.39.u2 (was Replan.REFILL)", "the refill of Replan");
        Tuning.def("replan.climbBlock", 3, "rm-constants 0.39.u2 (was Replan.CLIMB_BLOCK)", "the climb block of Replan");
        Tuning.def("replan.climbFix", 10, "rm-constants 0.39.u2 (was Replan.CLIMB_FIX)", "the climb fix of Replan");
        Tuning.def("replan.cheaper", 0.30, "rm-constants 0.39.u2 (was Replan.CHEAPER)", "the cheaper of Replan");
        Tuning.def("replan.minSave", 3, "rm-constants 0.39.u2 (was Replan.MIN_SAVE)", "the min save of Replan");
        Tuning.def("replan.everyMs", 5_000, "rm-constants 0.39.u2 (was Replan.EVERY_MS)", "the every ms of Replan");
        Tuning.def("replan.longStepMs", 15_000, "rm-constants 0.39.u2 (was Replan.LONG_STEP_MS)", "the long step ms of Replan");
        Tuning.def("replan.lockMs", 20_000, "rm-constants 0.39.u2 (was Replan.LOCK_MS)", "the lock ms of Replan");
        Tuning.def("replan.tunnelCap", 40, "rm-constants 0.39.u2 (was Replan.TUNNEL_CAP)", "the tunnel cap of Replan");
        Tuning.def("replan.ownBreak", 1, "rm-constants 0.39.u2 (was Replan.OWN_BREAK)", "the own break of Replan");
        Tuning.def("replan.foreignBreak", 6, "rm-constants 0.39.u2 (was Replan.FOREIGN_BREAK)", "the foreign break of Replan");
        Tuning.def("replan.upPlace", 0.05, "rm-constants 0.39.u2 (was Replan.UP_PLACE)", "the up place of Replan");
        Tuning.def("replan.tunnelBetter", 0.20, "rm-constants 0.39.u2 (was Replan.TUNNEL_BETTER)", "the tunnel better of Replan");
        Tuning.def("replan.lava", 1000, "rm-constants 0.39.u2 (was Replan.LAVA)", "Hazard costs per cell (walk-blocks)");
        Tuning.def("replan.water", 60, "rm-constants 0.39.u2 (was Replan.WATER)", "Hazard costs per cell (walk-blocks)");
        Tuning.def("replan.falling", 40, "rm-constants 0.39.u2 (was Replan.FALLING)", "Hazard costs per cell (walk-blocks)");
        Tuning.def("replan.overCap", 25, "rm-constants 0.39.u2 (was Replan.OVER_CAP)", "Hazard costs per cell (walk-blocks)");
        Tuning.def("replan.noBlock", 30, "rm-constants 0.39.u2 (was Replan.NO_BLOCK)", "Hazard costs per cell (walk-blocks)");
        Tuning.def("replan.wander", 24, "rm-constants 0.39.u2 (was Replan.WANDER)", "Wandered farther than this from the planned target during the ore step");
        // respawnHomes
        Tuning.def("respawnHomes.settleTicks", 100, "rm-constants 0.39.u2 (was RespawnHomes.SETTLE_TICKS)", "the settle ticks of RespawnHomes");
        Tuning.def("respawnHomes.maxHomes", 8, "rm-constants 0.39.u2 (was RespawnHomes.MAX_HOMES)", "the max homes of RespawnHomes");
        // restoreArgs
        Tuning.def("restoreArgs.maxRadius", 64, "rm-constants 0.39.u2 (was RestoreArgs.MAX_RADIUS)", "the max radius of RestoreArgs");
        // restorePlan
        Tuning.def("restorePlan.afterJob", 24, "rm-constants 0.39.u2 (was RestorePlan.AFTER_JOB)", "The walk-back limit after a job (further entries wait for 'restore now')");
        Tuning.def("restorePlan.nowDefault", 32, "rm-constants 0.39.u2 (was RestorePlan.NOW_DEFAULT)", "The walk-back limit after a job (further entries wait for 'restore now')");
        // 0.39.z75 put-back off (owner 2026-10-25 19:40: "turn off putting back blocks I broke on the way for now")
        Tuning.def("restore.putBack", 0, "0.39.z75 put-back off (owner 2026-10-25 19:40)", "1: a job's end puts back the blocks it broke on the way (as before z75); 0: no put-back run starts, said once per job end");
        // restoreRun
        Tuning.def("restoreRun.walkMax", 20 * 60, "rm-constants 0.39.u2 (was RestoreRun.WALK_MAX)", "the walk max of RestoreRun");
        Tuning.def("restoreRun.checkTicks", 6, "rm-constants 0.39.u2 (was RestoreRun.CHECK_TICKS)", "the check ticks of RestoreRun");
        Tuning.def("restoreRun.breakMax", 20 * 10, "rm-constants 0.39.u2 (was RestoreRun.BREAK_MAX)", "Seconds (ticks) one scaffold block may take to break");
        // rimPlan
        Tuning.def("rimPlan.maxTries", 2, "rm-constants 0.39.u2 (was RimPlan.MAX_TRIES)", "Tries per cell (a walk that ends out of reach or a click that did not stay both count)");
        Tuning.def("rimPlan.layerCapTicks", 90 * 20, "rm-constants 0.39.u2 (was RimPlan.LAYER_CAP_TICKS)", "The rim placer's cap per layer, in ticks (90 s)");
        // rungOptions
        Tuning.def("rungOptions.nothingSky", 8, "rm-constants 0.39.u2 (was RungOptions.NOTHING_SKY)", "S2 review (aa40b risk)");
        Tuning.def("rungOptions.climbBlock", 3, "rm-constants 0.39.u2 (was RungOptions.CLIMB_BLOCK)", "the climb block of RungOptions");
        Tuning.def("rungOptions.climbFix", 10, "rm-constants 0.39.u2 (was RungOptions.CLIMB_FIX)", "the climb fix of RungOptions");
        Tuning.def("rungOptions.pillarBlock", 1, "rm-constants 0.39.u2 (was RungOptions.PILLAR_BLOCK)", "the pillar block of RungOptions");
        Tuning.def("rungOptions.pillarFix", 5, "rm-constants 0.39.u2 (was RungOptions.PILLAR_FIX)", "the pillar fix of RungOptions");
        Tuning.def("rungOptions.skyWalk", 2, "rm-constants 0.39.u2 (was RungOptions.SKY_WALK)", "the sky walk of RungOptions");
        // safetyRules
        Tuning.def("safetyRules.protectEvery", 200, "rm-constants 0.39.u2 (was SafetyRules.PROTECT_EVERY)", "The protected list goes back into Baritone this often (and once as soon as the guard's floor is ready)");
        Tuning.def("safetyRules.netEvery", 200, "rm-constants 0.39.u2 (was SafetyRules.NET_EVERY)", "Breaking/placing with nobody owning it is turned off at this tick of every 200 (the bridge's 10 s net)");
        Tuning.def("safetyRules.netAt", 100, "rm-constants 0.39.u2 (was SafetyRules.NET_AT)", "Breaking/placing with nobody owning it is turned off at this tick of every 200 (the bridge's 10 s net)");
        // seen
        Tuning.def("seen.range", 24, "rm-constants 0.39.u2 (was Seen.RANGE)", "the range of Seen");
        Tuning.def("seen.raysPerSec", 128, "run EP (owner 2026-10-28: more rays to find caves)", "the rays per sec of Seen");
        Tuning.def("seen.coneDeg", 60, "rm-constants 0.39.u2 (was Seen.CONE_DEG)", "Half-angle of the view cone (degrees)");
        // selfCheck
        Tuning.def("selfCheck.worn", 0.10, "rm-constants 0.39.u2 (was SelfCheck.WORN)", "A tool with this share of its uses left or less is nearly broken");
        Tuning.def("selfCheck.bagLow", 4, "rm-constants 0.39.u2 (was SelfCheck.BAG_LOW)", "Free bag slots at or below this");
        Tuning.def("selfCheck.companionStaleMs", 120_000, "rm-constants 0.39.u2 (was SelfCheck.COMPANION_STALE_MS)", "The companion's position older than this while the owner is online");
        Tuning.def("selfCheck.bagFull", 2, "rm-constants 0.39.u2 (was SelfCheck.BAG_FULL)", "Free bag slots at or below this");
        Tuning.def("selfCheck.whisperEveryMs", 30 * 60_000L, "rm-constants 0.39.u2 (was SelfCheck.WHISPER_EVERY_MS)", "At most one self-check whisper this often, across restarts (commands.json selfCheck.lastWhisper)");
        // selfCheckLive
        Tuning.def("selfCheckLive.idleEveryMs", 30 * 60_000L, "rm-constants 0.39.u2 (was SelfCheckLive.IDLE_EVERY_MS)", "the idle every ms of SelfCheckLive");
        Tuning.def("selfCheckLive.idleLookMs", 60_000L, "rm-constants 0.39.u2 (was SelfCheckLive.IDLE_LOOK_MS)", "0.21.2: the idle check looks this often (it whispers at most every SelfCheck#WHISPER_EVERY_MS)");
        // sequencer
        Tuning.def("sequencer.k", 6, "rm-constants 0.39.u2 (was Sequencer.K)", "the k of Sequencer");
        Tuning.def("sequencer.max", 3, "rm-constants 0.39.u2 (was Sequencer.MAX)", "the max of Sequencer");
        Tuning.def("sequencer.save", 0.15, "rm-constants 0.39.u2 (was Sequencer.SAVE)", "the save of Sequencer");
        Tuning.def("sequencer.defaultHorizonS", 600, "rm-constants 0.39.u2 (was Sequencer.DEFAULT_HORIZON_S)", "the default horizon s of Sequencer");
        // serverCmds
        Tuning.def("serverCmds.maxWalkDefault", 2000, "rm-constants 0.39.u2 (was ServerCmds.MAX_WALK_DEFAULT)", "the max walk default of ServerCmds");
        // shelterJob
        Tuning.def("shelterJob.placeTicks", 6, "rm-constants 0.39.u2 (was ShelterJob.PLACE_TICKS)", "backbone step 3: OUT 3 -> 10 s (Baritone plans the step first)");
        Tuning.def("shelterJob.breakTicks", 800, "rm-constants 0.39.u2 (was ShelterJob.BREAK_TICKS)", "backbone step 3: OUT 3 -> 10 s (Baritone plans the step first)");
        Tuning.def("shelterJob.outTicks", 200, "rm-constants 0.39.u2 (was ShelterJob.OUT_TICKS)", "backbone step 3: OUT 3 -> 10 s (Baritone plans the step first)");
        Tuning.def("shelterJob.maxWait", 20 * 60 * 20, "rm-constants 0.39.u2 (was ShelterJob.MAX_WAIT)", "backbone step 3: OUT 3 -> 10 s (Baritone plans the step first)");
        Tuning.def("shelterJob.skipTicks", 60, "rm-constants 0.39.u2 (was ShelterJob.SKIP_TICKS)", "0.27.4: ticks between the passes over the skipped cells (3 s), and the passes after the first (3)");
        Tuning.def("shelterJob.skipRounds", 3, "rm-constants 0.39.u2 (was ShelterJob.SKIP_ROUNDS)", "the skip rounds of ShelterJob");
        // shelterPlan
        Tuning.def("shelterPlan.full", 10, "rm-constants 0.39.u2 (was ShelterPlan.FULL)", "Blocks the full shell takes (4 at the feet, 4 at the head, the roof's support, the roof)");
        // shoreWatch
        // sightings
        Tuning.def("sightings.animalRange", 32, "rm-constants 0.39.u2 (was Sightings.ANIMAL_RANGE)", "the animal range of Sightings");
        Tuning.def("sight.coverMax", 4, "job-sight (run JAH 00:29)", "the deepest cover (blocks over it) priced by its own cover block; deeper is priced as a dig of that many levels of stone (job-lookup: never left out)");
        Tuning.def("sight.maxCovered", 4096, "job-sight", "the most covered marks the sightings store keeps per dimension (oldest go first)");
        Tuning.def("sight.lookNearM", 32, "Tester 1 runs 02 and 07 (2026-11-20/21: an order waited 18 and 7 min on a tree 85 and 110 m away whose fact was not loaded)", "blocks within which the walk to a seen spot whose structure fact is not loaded ends (go and look; two chunks: the smallest view a client loads); nearer than this the chain waits for the fact as before");
        Tuning.def("sight.coverNear", 2, "jbf-1 (run JBF-T2 10:36-10:50: the walk to a covered spot went for the buried cell itself, 82 re-plans)", "blocks within which the walk to a covered spot ends of the top of its column (the first open cell over the cover)");
        Tuning.def("sightings.merge", 16,"rm-constants 0.39.u2 (was Sightings.MERGE)", "the merge of Sightings");
        Tuning.def("sightings.maxCaves", 400, "rm-constants 0.39.u2 (was Sightings.MAX_CAVES)", "the max caves of Sightings");
        Tuning.def("sightings.maxAnimals", 400, "rm-constants 0.39.u2 (was Sightings.MAX_ANIMALS)", "the max animals of Sightings");
        Tuning.def("sightings.maxTrees", 300, "rm-constants 0.39.u2 (was Sightings.MAX_TREES)", "the max trees of Sightings");
        Tuning.def("sightings.treeMerge", 6, "rm-constants 0.39.u2 (was Sightings.TREE_MERGE)", "the tree merge of Sightings");
        Tuning.def("sightings.treeMinLogs", 3, "rm-constants 0.39.u2 (was Sightings.TREE_MIN_LOGS)", "the tree min logs of Sightings");
        Tuning.def("sightings.confirmMs", 2000, "rm-constants 0.39.u2 (was Sightings.CONFIRM_MS)", "the confirm ms of Sightings");
        Tuning.def("sightings.confirmMaxMs", 30_000, "rm-constants 0.39.u2 (was Sightings.CONFIRM_MAX_MS)", "the confirm max ms of Sightings");
        Tuning.def("sightings.halfLifeMs", 10 * 60_000, "rm-constants 0.39.u2 (was Sightings.HALF_LIFE_MS)", "the half life ms of Sightings");
        Tuning.def("sightings.missConf", 0.1, "rm-constants 0.39.u2 (was Sightings.MISS_CONF)", "the miss conf of Sightings");
        Tuning.def("sightings.priorCaves", 0.3, "rm-constants 0.39.u2 (was Sightings.PRIOR_CAVES)", "The cave-chance prior");
        Tuning.def("sightings.priorHundreds", 5, "rm-constants 0.39.u2 (was Sightings.PRIOR_HUNDREDS)", "The cave-chance prior");
        // site
        Tuning.def("site.same", 16, "rm-constants 0.39.u2 (was Site.SAME)", "A site this near another counts as the same place");
        // sleepJob
        Tuning.def("sleepJob.maxTicks", 15 * 60 * 20, "rm-constants 0.39.u2 (was SleepJob.MAX_TICKS)", "the max ticks of SleepJob");
        Tuning.def("sleepJob.search", 24, "rm-constants 0.39.u2 (was SleepJob.SEARCH)", "the search of SleepJob");
        // stairPlan
        Tuning.def("stairPlan.max", 40, "rm-constants 0.39.u2 (was StairPlan.MAX)", "the max of StairPlan");
        Tuning.def("stairPlan.torchEvery", 6, "rm-constants 0.39.u2 (was StairPlan.TORCH_EVERY)", "the torch every of StairPlan");
        Tuning.def("stairPlan.shaftDrop", 3, "rm-constants 0.39.u2 (was StairPlan.SHAFT_DROP)", "the shaft drop of StairPlan");
        Tuning.def("stairPlan.shaftScan", 64, "rm-constants 0.39.u2 (was StairPlan.SHAFT_SCAN)", "the shaft scan of StairPlan");
        // steerRules
        Tuning.def("steerRules.drivingMs", 1000, "rm-constants 0.39.u2 (was SteerRules.DRIVING_MS)", "How long after the last remapped tick the human counts as driving (the views hold their yaw meanwhile)");
        Tuning.def("steerRules.turnRateDefault", 45f, "rm-constants 0.39.u2 (was SteerRules.TURN_RATE_DEFAULT)", "Degrees per second: the default and the range of watch turn rate N");
        Tuning.def("steerRules.turnRateMin", 5f, "rm-constants 0.39.u2 (was SteerRules.TURN_RATE_MIN)", "Degrees per second: the default and the range of watch turn rate N");
        Tuning.def("steerRules.turnRateMax", 180f, "rm-constants 0.39.u2 (was SteerRules.TURN_RATE_MAX)", "Degrees per second: the default and the range of watch turn rate N");
        Tuning.def("steerRules.full", 5, "rm-constants 0.39.u2 (was SteerRules.FULL)", "the full of SteerRules");
        Tuning.def("steerRules.every", 100, "rm-constants 0.39.u2 (was SteerRules.EVERY)", "the every of SteerRules");
        Tuning.def("steerRules.trip", 20, "rm-constants 0.39.u2 (was SteerRules.TRIP)", "the trip of SteerRules");
        Tuning.def("steerRules.windowMs", 60_000, "rm-constants 0.39.u2 (was SteerRules.WINDOW_MS)", "the window ms of SteerRules");
        // stepRun
        Tuning.def("stepRun.animalRange", 32, "rm-constants 0.39.u2 (was StepRun.ANIMAL_RANGE)", "Blocks round me the food facts count animals in");
        // stepTimes
        // steps
        Tuning.def("steps.maxExpansions", 16, "rm-constants 0.39.u2 (was Steps.MAX_EXPANSIONS)", "At most this many expansions (a plan in a plan) per run");
        // storage
        Tuning.def("storage.guiSettle", 8, "rm-constants 0.39.u2 (was Storage.GUI_SETTLE)", "the gui settle of Storage");
        Tuning.def("storage.potsR", 16, "rm-constants 0.39.u2 (was Storage.POTS_R)", "the pots r of Storage");
        Tuning.def("storage.driveR", 16, "rm-constants 0.39.u2 (was Storage.DRIVE_R)", "the drive r of Storage");
        Tuning.def("storage.drivesMax", 4, "rm-constants 0.39.u2 (was Storage.DRIVES_MAX)", "the drives max of Storage");
        // summaryBuilder
        Tuning.def("summaryBuilder.mineshaftBelow", 45, "rm-constants 0.39.u2 (was SummaryBuilder.MINESHAFT_BELOW)", "the mineshaft below of SummaryBuilder");
        // survivalRules
        // swimWatch
        Tuning.def("swimWatch.stallMs", 20_000, "rm-constants 0.39.u2 (was SwimWatch.STALL_MS)", "the stall ms of SwimWatch");
        // techTree
        Tuning.def("techTree.depth", 3, "rm-constants 0.39.u2 (was TechTree.DEPTH)", "the depth of TechTree");
        Tuning.def("techTree.discount", 0.5, "rm-constants 0.39.u2 (was TechTree.DISCOUNT)", "the discount of TechTree");
        // thing
        // threatFacts
        Tuning.def("threatFacts.shoreReach", 32, "rm-constants 0.39.u2 (was ThreatFacts.SHORE_REACH)", "AA_STEP3 A4: how far the shore scan looks (blocks, horizontally)");
        Tuning.def("threatFacts.lit", 8, "rm-constants 0.39.u2 (was ThreatFacts.LIT)", "Light this high is lit (spawning stops)");
        Tuning.def("threatFacts.litMaxDist", 24, "rm-constants 0.39.u2 (was ThreatFacts.LIT_MAX_DIST)", "Light this high is lit (spawning stops)");
        Tuning.def("threatFacts.rangedRange", 16, "rm-constants 0.39.u2 (was ThreatFacts.RANGED_RANGE)", "A melee mob hits once a second");
        // threatRules
        Tuning.def("threatRules.facingDeg", 35, "rm-constants 0.39.u2 (was ThreatRules.FACING_DEG)", "the facing deg of ThreatRules");
        Tuning.def("threatRules.creeperBar", 16, "rm-constants 0.39.u2 (was ThreatRules.CREEPER_BAR)", "the creeper bar of ThreatRules");
        Tuning.def("threatRules.creeperAlways", 6, "rm-constants 0.39.u2 (was ThreatRules.CREEPER_ALWAYS)", "the creeper always of ThreatRules");
        Tuning.def("threatRules.rangedRange", 16, "rm-constants 0.39.u2 (was ThreatRules.RANGED_RANGE)", "the ranged range of ThreatRules");
        Tuning.def("threatRules.teleportRange", 16, "rm-constants 0.39.u2 (was ThreatRules.TELEPORT_RANGE)", "the teleport range of ThreatRules");
        Tuning.def("threatRules.close", 3, "rm-constants 0.39.u2 (was ThreatRules.CLOSE)", "the close of ThreatRules");
        Tuning.def("threatRules.closeAny", 4, "rm-constants 0.39.u2 (was ThreatRules.CLOSE_ANY)", "0.23.2, the close rule");
        Tuning.def("threatRules.closingStep", 1, "rm-constants 0.39.u2 (was ThreatRules.CLOSING_STEP)", "Path distance must shrink by this much a sample (1 s) to count as closing in");
        Tuning.def("threatRules.sampleRadius", 24, "rm-constants 0.39.u2 (was ThreatRules.SAMPLE_RADIUS)", "Mobs further than this are not sampled at all (the reflexes look at most 24)");
        // threatRuntime
        Tuning.def("threatRuntime.r", 16, "rm-constants 0.39.u2 (was ThreatRuntime.R)", "the r of ThreatRuntime");
        Tuning.def("threatRuntime.down", 8, "rm-constants 0.39.u2 (was ThreatRuntime.DOWN)", "the down of ThreatRuntime");
        Tuning.def("threatRuntime.up", 8, "rm-constants 0.39.u2 (was ThreatRuntime.UP)", "the up of ThreatRuntime");
        Tuning.def("threatRuntime.period", 20, "rm-constants 0.39.u2 (was ThreatRuntime.PERIOD)", "the period of ThreatRuntime");
        Tuning.def("threatRuntime.fullTicks", 100, "rm-constants 0.39.u2 (was ThreatRuntime.FULL_TICKS)", "the full ticks of ThreatRuntime");
        Tuning.def("threatRuntime.freshMs", 12_000, "rm-constants 0.39.u2 (was ThreatRuntime.FRESH_MS)", "the fresh ms of ThreatRuntime");
        Tuning.def("threatRuntime.overrunMs", 5, "rm-constants 0.39.u2 (was ThreatRuntime.OVERRUN_MS)", "the overrun ms of ThreatRuntime");
        // toolWear
        Tuning.def("toolWear.craftS", 10, "rm-constants 0.39.u2 (was ToolWear.CRAFT_S)", "the craft s of ToolWear");
        Tuning.def("toolWear.gatherS", 120, "rm-constants 0.39.u2 (was ToolWear.GATHER_S)", "Review: with nothing to make one, a new pickaxe means gathering its materials first (~2 min), capped by its worth");
        Tuning.def("toolWear.stairBlocksPerUp", 3, "rm-constants 0.39.u2 (was ToolWear.STAIR_BLOCKS_PER_UP)", "Blocks a staircase digs per level up (the climb's 3-high headroom)");
        Tuning.def("toolWear.lowPct", 5, "rm-constants 0.39.u2 (was ToolWear.LOW_PCT)", "the low pct of ToolWear");
        Tuning.def("toolWear.nearLeft", 3, "rm-constants 0.39.u2 (was ToolWear.NEAR_LEFT)", "the near left of ToolWear");
        // tools
        Tuning.def("tools.oreTier", 3, "rm-constants 0.39.u2 (was Tools.ORE_TIER)", "The tier an ore pickaxe has to have under 'tools ores iron'");
        // tpRules
        Tuning.def("tpRules.homeR", 24, "rm-constants 0.39.u2 (was TpRules.HOME_R)", "The destination counts as 'near home' within this many blocks of the landing");
        Tuning.def("tpRules.across", 40, "rm-constants 0.39.u2 (was TpRules.ACROSS)", "Far: more than this many blocks across (x and z) from the destination");
        Tuning.def("tpRules.levels", 10, "rm-constants 0.39.u2 (was TpRules.LEVELS)", "...or more than this many levels up or down");
        Tuning.def("tpRules.retryTicks", 20 * 60, "rm-constants 0.39.u2 (was TpRules.RETRY_TICKS)", "No new /home this many ticks after one that didn't move the bot (1 minute)");
        Tuning.def("tpRules.waitTicks", 200, "rm-constants 0.39.u2 (was TpRules.WAIT_TICKS)", "A /home that hasn't moved the bot after this many ticks failed (10 s)");
        Tuning.def("tpRules.jumpSq", 64, "rm-constants 0.39.u2 (was TpRules.JUMP_SQ)", "The bot 'jumped' when it is more than this far");
        // upgrade
        Tuning.def("upgrade.margin", 1, "rm-constants 0.39.u2 (was Upgrade.MARGIN)", "Bag slots kept free in a round besides what the round needs (a pickup, a stray drop)");
        // utilitySelector
        Tuning.def("utilitySelector.bonus", 15, "rm-constants 0.39.u2 (was UtilitySelector.BONUS)", "the bonus of UtilitySelector");
        Tuning.def("utilitySelector.probeMs", 60_000, "rm-constants 0.39.u2 (was UtilitySelector.PROBE_MS)", "S0 (MINING_PLAN 12, the probe)");
        // veins
        Tuning.def("veins.maxVein", 24, "rm-constants 0.39.u2 (was Veins.MAX_VEIN)", "At most this many blocks per vein, and at most this far from the dug boxes");
        Tuning.def("veins.maxGap", 4, "rm-constants 0.39.u2 (was Veins.MAX_GAP)", "At most this many blocks per vein, and at most this far from the dug boxes");
        // walkEnd
        Tuning.def("walkEnd.tolerance", 3, "rm-constants 0.39.u2 (was WalkEnd.TOLERANCE)", "Blocks (straight line) from the goal a walk may end and still count as arrived");
        Tuning.def("walkEnd.xzTolerance", 5, "rm-constants 0.39.u2 (was WalkEnd.XZ_TOLERANCE)", "0.33.1: a two-number goto may end on top of a wall column or drift in a water column");
        Tuning.def("walkEnd.freeUp", 4, "rm-constants 0.39.u2 (was WalkEnd.FREE_UP)", "0.31.0 (5): how far up the same column, and how far around, a goto into a solid block looks for a free spot");
        Tuning.def("walkEnd.freeAround", 3, "rm-constants 0.39.u2 (was WalkEnd.FREE_AROUND)", "0.31.0 (5): how far up the same column, and how far around, a goto into a solid block looks for a free spot");
        Tuning.def("walkEnd.atGoal", 1.0, "rm-constants 0.39.u2 (was WalkEnd.AT_GOAL)", "Within this straight distance of the goal the walk counts as at it, whatever the goal cell is");
        // watchCamera
        Tuning.def("watchCamera.pitch", 25f, "rm-constants 0.39.u2 (was WatchCamera.PITCH)", "Camera pitch (degrees, positive = looking down) and the cap while watching");
        Tuning.def("watchCamera.watchFps", 60, "rm-constants 0.39.u2 (was WatchCamera.WATCH_FPS)", "the watch fps of WatchCamera");
        Tuning.def("watchCamera.moving", 0.03, "rm-constants 0.39.u2 (was WatchCamera.MOVING)", "Horizontal speed (blocks per tick) below which the bot counts as standing");
        Tuning.def("watchCamera.ease", 0.12f, "rm-constants 0.39.u2 (was WatchCamera.EASE)", "Share of the way to the walking direction covered per client tick (about 0.5 s to settle at 20 ticks/s)");
        // waterWays
        Tuning.def("waterWays.floatSlow", 5, "rm-constants 0.39.u2 (was WaterWays.FLOAT_SLOW)", "Blocks per second walking, swimming");
        // woodOptions
        Tuning.def("woodOptions.cutLog", 6, "rm-constants 0.39.u2 (was WoodOptions.CUT_LOG)", "the cut log of WoodOptions");
        Tuning.def("woodOptions.farMax", 256, "rm-constants 0.39.u2 (was WoodOptions.FAR_MAX)", "the far max of WoodOptions");
        // ---- inline literals that were hand numbers in a decision (rm-constants part 2)
        Tuning.def("aaDesires.coolMin", 5, "rm-constants 0.39.u2 (inline literal in AaDesires)", "minutes a desire cools after its way failed");
        Tuning.def("aaDesires.dangerBedMin", 3, "rm-constants 0.39.u2 (inline literal in AaDesires)", "minutes a danger bed task may run when it is not night");
        Tuning.def("aaDesires.hereDy", 3, "rm-constants 0.39.u2 (inline literal in AaDesires)", "blocks of height difference within which a bot counts as at a spot");
        Tuning.def("aaDesires.ironBase", 40, "rm-constants 0.39.u2 (inline literal in AaDesires)", "the iron need score floor");
        Tuning.def("aaDesires.ironSpan", 30, "rm-constants 0.39.u2 (inline literal in AaDesires)", "the iron need score span (scaled by the missing share of ingots)");
        Tuning.def("aaDesires.ownerBuildMin", 40, "rm-constants 0.39.u2 (inline literal in AaDesires)", "minutes an owner build task may run before it ends");
        Tuning.def("aaDesires.shareScore", 30, "rm-constants 0.39.u2 (inline literal in AaDesires)", "score of a desire per unit of its planned share");
        Tuning.def("aaRuntime.errorWindowMs", 60_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds an error count covers");
        Tuning.def("aaRuntime.errorsLogged", 3, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "errors logged in full before only their text is");
        Tuning.def("aaRuntime.haveEveryMs", 10_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two reads of the items had");
        Tuning.def("aaRuntime.herdSetupS", 60, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "seconds a herd hunt costs for setup");
        Tuning.def("aaRuntime.lightStep", 4, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks between two sampled points");
        Tuning.def("aaRuntime.maxArea", 4096, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "the most blocks of area a base may cover");
        Tuning.def("aaRuntime.minSide", 7, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks a base area must measure each way");
        Tuning.def("aaRuntime.movedBlocks", 8, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks moved that count as the bot having moved");
        Tuning.def("aaRuntime.slowCallUs", 2000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "microseconds a call may take before it is logged slow");
        Tuning.def("aaRuntime.slowLogMs", 10_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two logs of the same slow call");
        Tuning.def("aaRuntime.snapshotMs", 1000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two snapshots");
        Tuning.def("aaRuntime.statsSaveMs", 60_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two saves of the brain stats");
        Tuning.def("aaRuntime.threatMemoMs", 1000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds a threat reading is reused");
        Tuning.def("aaRuntime.torchDy", 4, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks up and down searched for torches");
        Tuning.def("aaRuntime.torchLight", 10, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "light level from which a block counts as a torch");
        Tuning.def("aaRuntime.torchMemoMs", 5000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds a torch count is reused");
        Tuning.def("aaRuntime.torchR", 16, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks round the bot searched for torches");
        Tuning.def("aaRuntime.treeEveryMs", 60_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two checks of the tech tree");
        Tuning.def("aaRuntime.waterNear", 12, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "blocks within which water counts as near");
        Tuning.def("aaRuntime.writeErrorMs", 60_000, "rm-constants 0.39.u2 (inline literal in AaRuntime)", "milliseconds between two logs of a write error");
        Tuning.def("aaScorer.bagBandWidth", 6, "rm-constants 0.39.u2 (inline literal in AaScorer)", "free slots between the bag need switching on and off");
        Tuning.def("breakPolicy.diveRiskK", 4, "rm-constants 0.39.u2 (inline literal in BreakPolicy)", "weight of the dive risk squared in the break price");
        Tuning.def("buildCount.fractionDiv", 10L, "rm-constants 0.39.u2 (inline literal in BuildCount)", "a build counts as done when it holds at least 1/this of what it needs");
        Tuning.def("clearEngine.breakSlack", 30, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "ticks of slack added to the expected break time");
        Tuning.def("clearEngine.failTries", 4, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "tries at one block before it is skipped");
        Tuning.def("clearEngine.failWindow", 10, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "blocks broken since a try within which a failure still counts");
        Tuning.def("clearEngine.maxBreakTicks", 600, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "ticks one block may take before it counts as unbreakable");
        Tuning.def("clearEngine.protectedCap", 200, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "protected blocks counted before the engine stops counting");
        Tuning.def("clearEngine.putBackTries", 3, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "times a server may put a block back before it is skipped");
        Tuning.def("clearEngine.reportEvery", 250, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "blocks broken between two progress reports");
        Tuning.def("clearEngine.sightDistSq", 16, "rm-constants 0.39.u2 (inline literal in ClearEngine)", "squared eye distance beyond which a block is not in sight (4 blocks)");
        Tuning.def("clearGrid.badWindow", 10, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks broken since a failed walk within which the spot is still avoided");
        Tuning.def("clearGrid.candCap", 24, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "standing spots priced per block");
        Tuning.def("clearGrid.climbMax", 3, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks up a standing spot may be found");
        Tuning.def("clearGrid.exposedCap", 60, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "exposed blocks looked at for a standing spot");
        Tuning.def("clearGrid.farPenalty", 1000, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "cost added to a spot that is not in reach, so a near one wins");
        Tuning.def("clearGrid.goodEnoughAt", 40, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "spots tried before a good enough one is taken");
        Tuning.def("clearGrid.nearCap", 8, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "near standing spots checked for sight");
        Tuning.def("clearGrid.reachMargin", 0.3, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks taken off the reach so a spot is well within it");
        Tuning.def("clearGrid.scanH", 6, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks up and down a column is scanned");
        Tuning.def("clearGrid.standR", 5, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks round a block searched for a standing spot");
        Tuning.def("clearGrid.standUp", 3, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks above a block searched for a standing spot");
        Tuning.def("clearGrid.vertSlack", 3, "rm-constants 0.39.u2 (inline literal in ClearGrid)", "blocks above and below the player the grid is cut to");
        Tuning.def("clearRun.approachTries", 5, "rm-constants 0.39.u2 (inline literal in ClearRun)", "tries to approach a block before it is skipped");
        Tuning.def("clearRun.atSpotTol", 1.5, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks from the standing spot within which the bot counts as there");
        Tuning.def("clearRun.breakGapTicks", 6, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks between two breaks");
        Tuning.def("clearRun.breakWaitTicks", 80, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks a break may take");
        Tuning.def("clearRun.collectEvery", 10, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks broken between two drop sweeps");
        Tuning.def("clearRun.collectR", 10, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks round the bot the drop sweep covers");
        Tuning.def("clearRun.depositEvery", 50, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks broken between two deposits");
        Tuning.def("clearRun.gapTicks", 5, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks without a tick call after which the job counts as interrupted");
        Tuning.def("clearRun.idleAfterTicks", 15, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks after which an idle walk ends the wait");
        Tuning.def("clearRun.minTicks", 20, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks a phase runs before its idle check");
        Tuning.def("clearRun.nearFar", 24, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks within which a block is walked to");
        Tuning.def("clearRun.pickTicks", 30, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks a phase waits before it picks the next block");
        Tuning.def("clearRun.rebreakTicks", 30, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks after a break before the same spot is tried again");
        Tuning.def("clearRun.stuckTicks", 160, "rm-constants 0.39.u2 (inline literal in ClearRun)", "ticks without a move after which the walk counts as stuck");
        Tuning.def("clearRun.walkFarS", 120, "rm-constants 0.39.u2 (inline literal in ClearRun)", "seconds a walk to a far block may take");
        Tuning.def("clearRun.walkNearS", 30, "rm-constants 0.39.u2 (inline literal in ClearRun)", "seconds a walk to a near block may take");
        Tuning.def("clearRun.waterFar", 64, "rm-constants 0.39.u2 (inline literal in ClearRun)", "blocks within which a water cut-off is checked");
        Tuning.def("clearing.baritonePlaceS", 10, "rm-constants 0.39.u2 (inline literal in Clearing)", "seconds Baritone is given to place");
        Tuning.def("clearing.beatTicks", 20, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks between two lease beats");
        Tuning.def("clearing.digS", 5, "rm-constants 0.39.u2 (inline literal in Clearing)", "seconds a dig may take");
        Tuning.def("clearing.dropMax", 8, "rm-constants 0.39.u2 (inline literal in Clearing)", "blocks beyond which a drop is not fetched");
        Tuning.def("clearing.dropMin", 1.2, "rm-constants 0.39.u2 (inline literal in Clearing)", "blocks a drop must be away to be fetched");
        Tuning.def("clearing.findDy", 3, "rm-constants 0.39.u2 (inline literal in Clearing)", "blocks above and below searched");
        Tuning.def("clearing.nearBox", 8, "rm-constants 0.39.u2 (inline literal in Clearing)", "blocks from the build box within which the bot counts as at it");
        Tuning.def("clearing.placeAgainS", 5, "rm-constants 0.39.u2 (inline literal in Clearing)", "seconds after which a placement is tried again");
        Tuning.def("clearing.placeTries", 3, "rm-constants 0.39.u2 (inline literal in Clearing)", "tries at one placement before it is skipped");
        Tuning.def("clearing.placeWaitTicks", 6, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks a placement waits before it is checked");
        Tuning.def("clearing.recountTicks", 20, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks between two recounts of the missing blocks");
        Tuning.def("clearing.stageWaitTicks", 10, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks a stage waits");
        Tuning.def("clearing.startWaitTicks", 60, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks a build waits after its start");
        Tuning.def("clearing.stillTicks", 200, "rm-constants 0.39.u2 (inline literal in Clearing)", "ticks Baritone may stand still before the build is nudged");
        Tuning.def("costs.armorCut", 0.6, "rm-constants 0.39.u2 (inline literal in Costs)", "the most full armour cuts the night danger by");
        Tuning.def("costs.foodNeedSpan", 14.0, "rm-constants 0.39.u2 (inline literal in Costs)", "food points short of full at which the food need counts as full");
        Tuning.def("costs.healthNeedSpan", 10.0, "rm-constants 0.39.u2 (inline literal in Costs)", "health points short of full at which the health need counts as full");
        Tuning.def("costs.hostileStep", 0.15, "rm-constants 0.39.u2 (inline literal in Costs)", "the night danger added per hostile near (up to 6)");
        Tuning.def("costs.torchGainStep", 4, "rm-constants 0.39.u2 (inline literal in Costs)", "torches added when the gain of stocking more is priced");
        Tuning.def("crafting.boxDy", 3, "rm-constants 0.39.u2 (inline literal in Crafting)", "blocks above and below the table the box covers");
        Tuning.def("crafting.closeTicks", 10, "rm-constants 0.39.u2 (inline literal in Crafting)", "ticks the crafting screen is given to close");
        Tuning.def("crafting.laterMin", 30, "rm-constants 0.39.u2 (inline literal in Crafting)", "minutes before a smelting job is looked at again");
        Tuning.def("crafting.lookTicks", 10, "rm-constants 0.39.u2 (inline literal in Crafting)", "ticks between two looks at the table");
        Tuning.def("crafting.nearR", 16, "rm-constants 0.39.u2 (inline literal in Crafting)", "blocks within which a station counts as near");
        Tuning.def("crafting.openWaitTicks", 80, "0.39.z77 furnace (run BN 11:39:27: Seq.openStep's inline literal, now counted from the click)", "client ticks a container's menu is given to come after the open step's click (then one more click, then the step fails)");
        Tuning.def("crafting.slotsTicks", 4, "rm-constants 0.39.u2 (inline literal in Crafting)", "ticks the slots are given to arrive");
        Tuning.def("crafting.tableWaitTicks", 60, "rm-constants 0.39.u2 (inline literal in Crafting)", "ticks a table is given to open");
        Tuning.def("curves.minSamples", 3, "rm-constants 0.39.u2 (inline literal in Curves)", "samples a rate needs before it is trusted over the prior");
        Tuning.def("dangerMoves.baseFar", 8, "rm-constants 0.39.u2 (inline literal in DangerMoves)", "blocks beyond which a base counts as far");
        Tuning.def("dangerMoves.seenDist", 2.5, "rm-constants 0.39.u2 (inline literal in DangerMoves)", "blocks within which a mob counts as seen without a line of sight");
        Tuning.def("dangerMoves.surfaceUp", 3, "rm-constants 0.39.u2 (inline literal in DangerMoves)", "blocks above the surface searched for a way out");
        Tuning.def("dangerMoves.wetUpMax", 64, "rm-constants 0.39.u2 (inline literal in DangerMoves)", "blocks up a water column is followed");
        Tuning.def("dangerOptions.damageMargin", 1.25, "rm-constants 0.39.u2 (inline literal in DangerOptions)", "margin on the damage a foe is expected to do");
        Tuning.def("dangerOptions.shooterDist", 3.5, "rm-constants 0.39.u2 (inline literal in DangerOptions)", "blocks beyond which a ranged foe counts as a shooter");
        Tuning.def("digCommands.forceBox", 64, "rm-constants 0.39.u2 (inline literal in DigCommands)", "the most blocks a force dig may hold");
        Tuning.def("digCommands.maxBox", 20000, "rm-constants 0.39.u2 (inline literal in DigCommands)", "the most blocks one dig or clear box may hold");
        Tuning.def("discovery.floorY", 58, "rm-constants 0.39.u2 (inline literal in Discovery)", "the lowest y (as -58) a discovery search digs to");
        Tuning.def("drownRisk.riskK", 4, "rm-constants 0.39.u2 (inline literal in DrownRisk)", "weight of the drown risk squared in the price");
        Tuning.def("engineProcess.errorsOff", 5, "rm-constants 0.39.u2 (inline literal in EngineProcess)", "errors after which the engine process switches itself off");
        Tuning.def("threatFacts.unknownHit", 5, "rm-final 0.39.u3 (was the table's default)", "raw damage per hit assumed for a mob kind the game data does not know");
        Tuning.def("threatFacts.shooterHit", 3, "rm-final 0.39.u3 (prior: no attribute exists)", "raw damage per shot assumed for a shooter: its arrow carries the damage, the game has no per-mob number (vanilla arrows hurt about 3 at Normal)");
        Tuning.def("threatFacts.unknownHealth", 20, "rm-final 0.39.u3 (was the table's default)", "health assumed for a mob kind the game data does not know (the player's own 20)");
        Tuning.def("exploreRules.endedNear", 4, "rm-constants 0.39.u2 (inline literal in ExploreRules)", "blocks from the start within which an explore counts as having ended where it started");
        Tuning.def("foodOptions.berryYieldK", 2.5, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "berry energy per bush visit, in sweet berries");
        Tuning.def("foodOptions.fishPerTrip", 4, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "fish one fishing trip brings");
        Tuning.def("foodOptions.kelpPerTrip", 8, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "dried kelp one kelp trip brings");
        Tuning.def("foodOptions.noGain", 0.1, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "energy gain under which a slow food way counts as stalled");
        Tuning.def("foodOptions.seedMin", 3, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "minutes a seed search takes");
        Tuning.def("foodOptions.seedsEnough", 4, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "seeds in the bag from which a wheat field needs no seed search");
        Tuning.def("foodOptions.wheatBucketMin", 7, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "minutes a wheat field made with a water bucket takes");
        Tuning.def("foodOptions.wheatFieldMin", 6, "rm-constants 0.39.u2 (inline literal in FoodOptions)", "minutes a wheat field by water takes");
        Tuning.def("freeSpots.maxRing", 3, "rm-constants 0.39.u2 (inline literal in FreeSpots)", "rings of cells round a spot the free-spot search looks through");
        Tuning.def("goals.maxN", 4096, "rm-constants 0.39.u2 (inline literal in Goals)", "the most items one goal may ask for");
        Tuning.def("guard.astarLogTicks", 100, "rm-constants 0.39.u2 (inline literal in Guard)", "ticks between two logs of the A* search");
        Tuning.def("guard.builtLogWalk", 96, "owner's ruling 2026-11-23 (village logs are protected; BuiltLogs)", "the most joined logs one walk visits to find a block only a build has; a bigger group with none among them is a tree");
        Tuning.def("guard.refusedCells", 512, "job-review-leftovers (worlds run 3, Tester 2 w072: 8,115 refused-break lines on one rail cell in about 60 s; a long run refuses thousands of cells, so the count store is bounded)", "the most cells the guard's refused-break count store holds; the oldest goes out first, its unsaid count said");
        Tuning.def("guard.builtLogMemoS", 2, "owner's ruling 2026-11-23 (village logs are protected; PolicyRuntime)", "seconds a log cell's built-thing answer is kept (a lookup asks every cell of a tree)");
        Tuning.def("help.giveWeight", 1.5, "rm-constants 0.39.u2 (inline literal in Help)", "weight of the give pick");
        Tuning.def("help.lightWeight", 1.25, "rm-constants 0.39.u2 (inline literal in Help)", "weight of the light pick");
        Tuning.def("help.perMob", 10, "rm-constants 0.39.u2 (inline literal in Help)", "score added per hostile near the owner");
        Tuning.def("hitLog.deathLookbackMs", 300_000, "rm-constants 0.39.u2 (inline literal in HitLog)", "milliseconds before a death that its hits still count");
        Tuning.def("hitWatch.saveEveryMs", 10_000, "rm-constants 0.39.u2 (inline literal in HitWatch)", "milliseconds between two saves of the damage table");
        Tuning.def("jobs.followFixMs", 1500, "rm-constants 0.39.u2 (inline literal in Jobs)", "milliseconds between two follow fixes");
        Tuning.def("jobs.homeDistSq", 64, "rm-constants 0.39.u2 (inline literal in Jobs)", "squared blocks within which the bot counts as home (8 blocks)");
        Tuning.def("jobs.startWaitTicks", 40, "rm-constants 0.39.u2 (inline literal in Jobs)", "ticks a job gives its first event");
        Tuning.def("jobs.stepGapTicks", 40, "rm-constants 0.39.u2 (inline literal in Jobs)", "ticks since the last step after which a job counts as idle");
        Tuning.def("lootBook.minChance", 0.01, "rm-constants 0.39.u2 (inline literal in LootBook)", "a player-drop chance under this is left out of the book");
        Tuning.def("miningTiers.swordBase", 3, "rm-constants 0.39.u2 (inline literal in MiningTiers)", "attack points below a sword hit that the weapon tier subtracts");
        Tuning.def("mobDamage.maxHit", 100, "rm-constants 0.39.u2 (inline literal in MobDamage)", "the most one hit may be worth before it is dropped as a glitch");
        Tuning.def("nightWork.torchesLow", 8, "rm-constants 0.39.u2 (inline literal in NightWork)", "torches under which the night work crafts more");
        Tuning.def("options.factErrorLogMs", 60_000, "rm-constants 0.39.u2 (inline literal in Options)", "milliseconds between two logs of the same facts error");
        Tuning.def("policyRuntime.waterColumnMax", 32, "rm-constants 0.39.u2 (inline literal in PolicyRuntime)", "blocks up a water column is followed");
        Tuning.def("reachGrid.climbMax", 3, "rm-constants 0.39.u2 (inline literal in ReachGrid)", "blocks a step may climb");
        Tuning.def("reachGrid.dropMax", 3, "rm-constants 0.39.u2 (inline literal in ReachGrid)", "blocks a step may drop");
        Tuning.def("reflexNotes.lowHealth", 6, "rm-constants 0.39.u2 (inline literal in ReflexNotes)", "health at or under which the note says low health");
        Tuning.def("reflexRules.seenDist", 2.5, "rm-constants 0.39.u2 (inline literal in ReflexRules)", "blocks within which a mob counts as seen without a line of sight");
        Tuning.def("reflexes.bitesMax", 10, "rm-constants 0.39.u2 (inline literal in Reflexes)", "bites one meal may take");
        Tuning.def("reflexes.eatCheckTicks", 6, "rm-constants 0.39.u2 (inline literal in Reflexes)", "eat ticks after which an unused item ends the try");
        Tuning.def("reflexes.eatCoolTicks", 200, "rm-constants 0.39.u2 (inline literal in Reflexes)", "ticks the eat reflex cools after a try");
        Tuning.def("reflexes.eatDoneCoolTicks", 600, "rm-constants 0.39.u2 (inline literal in Reflexes)", "ticks the eat reflex cools after a meal");
        Tuning.def("reflexes.eatMaxTicks", 60, "rm-constants 0.39.u2 (inline literal in Reflexes)", "ticks one meal may take");
        Tuning.def("reflexes.eatUseFrom", 2, "rm-constants 0.39.u2 (inline literal in Reflexes)", "eat tick from which use is held");
        Tuning.def("reflexes.eatUseTo", 50, "rm-constants 0.39.u2 (inline literal in Reflexes)", "eat tick until which use is held");
        Tuning.def("runLedger.lowFood", 6, "rm-constants 0.39.u2 (inline literal in RunLedger)", "food under which the run ledger counts the bot as hungry");
        Tuning.def("threatFacts.sprintFood", 6, "rm-constants 0.39.u2 (inline literal in ThreatFacts)", "food from which the bot may sprint (vanilla needs more than 6)");
        Tuning.def("threatRules.pathBudgetK", 1.6, "rm-constants 0.39.u2 (inline literal in ThreatRules)", "times the straight distance a path may take");
        Tuning.def("threatRuntime.errorLogMs", 60_000, "rm-constants 0.39.u2 (inline literal in ThreatRuntime)", "milliseconds between two error logs");
        Tuning.def("threatRuntime.errorsLogged", 5, "rm-constants 0.39.u2 (inline literal in ThreatRuntime)", "errors logged in full before only their rate is");
        Tuning.def("threatRuntime.fullEveryMs", 15_000, "rm-constants 0.39.u2 (inline literal in ThreatRuntime)", "milliseconds between two full scans while mobs are near");
        Tuning.def("threatRuntime.seenDist", 2.5, "rm-constants 0.39.u2 (inline literal in ThreatRuntime)", "blocks within which a mob counts as seen without a line of sight");
        Tuning.def("words.askMax", 5, "item-name matcher (brain plan 3, m0j 2026-11-29: a short ask-back, never a silent guess)", "the most items an ask-back question names (aa pick 1..n)");
        Tuning.def("words.shortlist", 30, "item-name matcher (brain plan 3 step 1: keep the best ~30 for the words helper)", "the most ranked items the matcher keeps for unclear words");
        Tuning.def("worth.baseShare", 0.8, "rm-constants 0.39.u2 (inline literal in Worth)", "a base is worth this share of a bed");
        Tuning.def("worth.bedBase", 20, "rm-constants 0.39.u2 (inline literal in Worth)", "the bed worth floor");
        Tuning.def("strip.slabLayers", 16, "0.39.z43 (owner: blocks per ore = 256 x 16 / expected)", "the Y layers a strip at the band's peak counts the expected ore in (OreBand)");
        Tuning.def("strip.maxBlocksPerOre", 2000, "0.39.z43", "the cap of the blocks a strip digs per ore block found (a near-empty band is not priced as infinite)");
        Tuning.def("explore.retryS", 20, "0.39.z47 (run H: 374 explore restarts in 3 min)", "seconds an order waits after its chain explore ended with no new source before it explores again (said once: no new source; next explore in N s)");
        Tuning.def("cave.exploreTowardM", 128, "0.39.z48 (owner 2026-10-24: explore toward the possible cave positions)", "blocks from the bot within which an ore need's explore aims at the nearest unvisited cave candidate instead of the next unexplored chunk");
        Tuning.def("replan.switchMarginS", 10, "0.39.z48 (runs I/J: 12-24 re-price job ends a run)", "a mid-job re-price switches the order's pick (at the next step boundary) only when the new way is cheaper by at least this many seconds");
        Tuning.def("debug.walkProbe", 0, "0.39.z54 B (run M 19:00:59: the strip leg's walk ended at y 70 short of y 16 while its priced path was complete)", "1: one '[entropybot] probe walk:' line per client tick while a walk step runs, every Baritone path event, the priced path at its landing and every unreachable answer, in latest.log; 0: off, no cost");
        Tuning.def("interact.stuckTicks", 200, "0.39.z56 review 3 (run O 22:11:55-22:14:51: the craft's walk to its table bobbed y 62/63 in water for 180 s with no reason said; the fork's interactStuckTicks default)", "client ticks the feet may stay on one spot (their column, y within one) while a station use walks to its stand before the use ends 'stuck'; 200 ticks = 10 s; handed to the fork per use, never written to Baritone's settings");
        Tuning.def("debug.scenarioOnFail", 0, "sim step 1 2026-11-13 (owner: \"give in information, it does calculations, spits out an answer\"; to-do/simulator-plan.md)", "1: a simulator scenario file (entropybot/scenarios/*.json.gz: the blocks round the feet, the bag, the orders and status) is written when an order or a job ends failed, one per 5 s at most, each said in the log; 0: off, only aa scenario writes one");
        Tuning.def("debug.scenarioRadius", 24, "sim step 1 2026-11-13 (a guess: a deposit's stuck walk was 20 blocks from its chest; 49 x 49 x 49 = 117,649 block reads on the game thread, once)", "the blocks each way from the feet a scenario file holds (a cube of 2r+1 a side, cut at the world's floor and ceiling)");
        Tuning.def("debug.stepProbe", 0, "0.39.z56 item 1 (run O 22:11:46-22:14:51: the craft's walk to its table said nothing for 3 min, then 'no progress 180 s at craft furnace 1')", "1: '[entropybot] probe step:' lines for every step - its start, each sub-phase change (status, job hands, Baritone's process in control, goal), a still line once per debug.probeEveryTicks while it makes no progress, its path events, cancels and end; 0: off, no cost");
        Tuning.def("debug.loadProbe", 0, "0.39.z56 item 3 (owner 2026-10-24: very low frame rates at times)", "1: one '[entropybot] probe load:' line per debug.probeEveryTicks (fps, client tick and mod ms, frames, path searches, recorder, heap, GC) and a 'probe slowtick:' line for every client tick over debug.slowTickMs; 0: off, no cost");
        Tuning.def("debug.slowTickMs", 50, "0.39.z56 item 3 (a client tick is 50 ms at 20 TPS)", "a client tick longer than this (ms) gets its own 'probe slowtick:' line while debug.loadProbe is on");
        Tuning.def("debug.probeEveryTicks", 20, "0.39.z56 items 1 and 3 (once a second)", "client ticks between a step probe's still lines and between load lines");
        Tuning.def("debug.stepProbePhaseGapTicks", 5, "0.39.z56 item 1 (an interact's 'aiming at ...' words change every tick)", "the fewest client ticks between two step phase lines; the changes in between are counted on the next line");
        Tuning.def("debug.toolProbe", 0, "0.39.z77 hotbar (to-do candidate-strip-pace, runs CW-DI: no log line named the tool in hand while a strip dug; DI strip 1 4.9 s/cell with the stone pickaxe in the bag)", "1: one '[entropybot] probe tool:' line per break stage of the block being broken (the stage, the block, the item in hand and its speed, the bag's fastest item for that block and its slot, LOWER when the bag holds a faster one), in latest.log; 0: off, no cost");
        Tuning.def("debug.stripRefuseMaxLines", 500, "0.39.z77 mineintent (run DB 01:08:24: a strip searched as TRAVEL; a no-path search may refuse thousands of cells)", "the most probe strip refuse lines one search says while a strip runs with debug.walkProbe or debug.stepProbe on; the next line says the rest are not printed");
        Tuning.def("cave.mergeM", 8, "0.39.z50 (owner: one feature = one candidate)", "candidates within this many blocks merge into one, the lowest point kept");
        Tuning.def("cave.exploreMinutes", 10, "0.39.z44", "the minutes the mine-in-the-cave way explores a mouth for the ore at most");
        Tuning.def("cave.passageCells", 4096, "D15 2026-11-08 (runs JZ / JAE: the caving step read a cave as 1277 cell groups)", "the most walkable cells one passage flood from the feet holds; past it the passage's end is CAPPED (not known, walked to see)");
        Tuning.def("cave.doneExplored", 0.9, "D15 pass three 2026-11-08 (run JAK: DONE at 12% explored, the flood's slice judged as the cave)", "a caving step whose passage flood hit cave.passageCells is DONE only once this fraction of the cave's cells is seen, or no capped end is left to flood again from");
        Tuning.def("cave.passageDrop", 3,"D15 2026-11-08", "the most blocks a passage joins straight down (and up: Baritone pillars) between two floors; Baritone's own fall without water is 3");
        Tuning.def("cave.passageForkLayers", 3, "D15 2026-11-08 (the owner's eye: a bump in a wall is not a branch)", "a split of the flood's layer is a fork only when each arm goes on this many layers; a shorter arm is folded into its passage");
        Tuning.def("cave.pocketFraction", 0.1, "D15 pass four 2026-11-08 (run JAM: the lip's flood held 2 cells, the record promised 38 open passages)", "the step's flood from the lip is a pocket when it holds fewer cells than this fraction of the cells the record's open passages (from its entries) promise, and the step asks Baritone down to the cave's nearest unseen cell");
        Tuning.def("cave.pocketTries", 4, "D15 pass four 2026-11-08 (run JAM: NO_BRANCH twice in one second from the same feet)", "the cave's unseen cells (nearest first) the step asks Baritone to reach from a pocket, or before an end with no move and no flood from a new cell, before it ends");
        Tuning.def("cave.passageNear", 2, "D15 2026-11-08", "the caving step's goal at a passage's far end: Baritone's GoalNear radius in blocks round that cell");
        Tuning.def("cave.passageLipNear", 5, "D15 pass two 2026-11-08 (run JAJ: the lip at -124 64 -32, 4 blocks from the entry, found no passage)", "at the lip (no walkable cave cell under the feet) the passage flood starts at the nearest walkable cave cell within this many blocks; the lip walk ends with the entry in reach (about 4.5), so a little more");
        Tuning.def("cave.passageRoomWidth", 8, "D15 pass two 2026-11-08 (a bot in a room's middle read it as one passage)", "a layer piece of the passage flood wider than this many walkable cells is a room: the passage ends there and each exit of the room is an arm");
        Tuning.def("cave.passageSecPerCell", 0.5, "D15 2026-11-08", "the seconds a passage's price counts per layer walked from the feet to its far end (a cave walk: about 2 blocks a second with the turns)");
        Tuning.def("cave.dearerTimes", 5, "cave-guard 2026-11-10 (run JBP-T1: a cave walk priced 8.5 s ran 7 min for 0 ore; a guess, no run measured it)", "a caving step ends DEARER once it has been inside this many times the seconds its price gave for the walk inside and the ore, with the need unmet (0: off)");
        Tuning.def("cave.orePerCellNotKnown", 0.01, "job-price 2026-11-08 (a guess, said in the line: the old cave.orePerUnseenCell; used only when no placement fact and no seen ore exist)", "ore per unseen cave cell when the order's ore has no placement fact and the record saw none of it (rule 15: not known, the price line says so)");
        Tuning.def("band.facesPerBreak", 3, "job-band 2026-11-08 (a 1 x 2 tunnel: each step forward breaks 2 blocks and opens 6 faces, 2 a side wall, the roof and the floor)", "the rock faces one broken block exposes in the band way's dig (BandPrice: faces a second = this / one break's seconds)");
        Tuning.def("band.caveSpanY", 8, "job-band2 2026-11-08 (the cave's Y span is read from its record: its Y, its openings' and passages' ends; this only widens a record holding one Y - about a vanilla cave carver tunnel's height, still a guess, no run measured it)", "the band way takes a known cave at the band when the band's Y is in the cave's recorded Y span; a record with one Y is widened this many levels each way");
        Tuning.def("band.caveReachM", 64, "job-band2 2026-11-08 (the reach in seconds is a fact: a cave is taken only when its lip walk from the dig's end, Baritone's estimate plus the dig charge per level, is under the band's own dig for the ore; this metre ring only bounds which caves are estimated, about the loaded cave index's near ring)", "the band way estimates the lip walk only for known caves within this many metres of the feet");
        Tuning.def("band.sideStepNear", 2, "job-side 2026-11-08 (run JAY 07:27: the exact cell inside stone ended the walk twice; any value 1+ makes it Baritone's near goal, no run measured the radius)", "the side-step to another dig column is a near walk with this radius (Baritone picks the stand; never the mod's exact-cell free-spot test)");
        Tuning.def("band.sideStepM", 6, "job-band2 2026-11-08 (a guess: past a lava or water pool's usual edge and out of the held column's fall; no run measured it)", "a dig to the band that ended short holds its column; the next band price digs from a column this many metres away");
        Tuning.def("band.notKnownTries", 3, "job-dig3 2026-11-08 (run JAV: one column ended not known 100+ times; a guess: three ends is a fact about the cell, rule 15)", "a dig leg that ends not known at the same column this many times within band.notKnownWindowS holds that column; the side-step picks another");
        Tuning.def("band.notKnownWindowS", 30, "job-dig3 2026-11-08 (run JAV: the ends came every 2 s; a guess covering a few re-plans)", "the window in seconds for band.notKnownTries");
        Tuning.def("tunnel.maxLength", 64, "job-tunnel 2026-11-08 (run JAS: the band way's explore refused to dig; a guess: four chunks of rock a tunnel, then the planner prices again)", "the band way's tunnel step: the most blocks one tunnel runs (its length is the band price's faces model, capped here)");
        Tuning.def("tunnel.unseenReachM", 64, "job-tunnel 2026-11-08 (a guess: the tunnel's own cap)", "the tunnel's heading pick looks this many blocks along each heading for a never-seen chunk (rule 22)");
        Tuning.def("tunnel.caveSeeM", 3, "job-tunnel 2026-11-08 (a guess: air one block past a broken face, round the feet and the head)", "while tunnelling, air this many blocks round the feet that the tunnel did not open is cave air: the tunnel ends and the planner prices the cave");
        Tuning.def("tunnel.caveMinCells", 40, "job-caveair 2026-11-08 (run JBA: the tunnel ended on air the index never credited; a guess: a carver tunnel of ~3x3 for ~4 blocks)", "air a tunnel breaks into is a cave (handed to the cave index, the tunnel ends) when its volume has this many cells; fewer is a pocket and the tunnel goes on");
        Tuning.def("tunnel.heldNearM", 8, "job-tunnel2 2026-11-08 (run JAT; a guess: the tunnel step's own 8-block start cell)", "a held tunnel heading counts for a band way's dig end within this many blocks of the held tunnel's start (same Y)");
        Tuning.def("band.legCarryS", 600, "job-tunnel2 2026-11-08 (run JAT: the dig's end said 1 level of 46 after re-plans; a guess: the step watch's order of time)", "a dig-down leg re-started toward the same Y within this many seconds of the last one counts on from the first start (levels, seconds, blocks broken)");
        Tuning.def("tunnel.fluidAheadM", 2, "job-tunnel 2026-11-08 (a guess: the next two steps of the tunnel)", "while tunnelling, water or lava within this many blocks ahead (feet and head level) ends the tunnel and holds its heading");
        Tuning.def("tunnel.legBlocks", 6, "job-tunnel3 2026-11-08 (run JAW: 51-block goals timed out (TIME) or hit CHUNKS on all four headings; a guess: a dig path the price ask lands in 1-2 s)", "the tunnel digs in legs: each leg is one priced-path walk to the cell this many blocks ahead along the heading");
        Tuning.def("tunnel.shortLegBlocks", 2, "job-tunnel3 2026-11-08 (a guess: one step and the next)", "a tunnel leg that ends short is retried once from the feet with its goal this many blocks ahead; only a second short end holds the heading");
        Tuning.def("planner.maxWays", 20000, "job-plan-budget 2026-11-25 (worlds run 4: w003, w052, w066, w075, w079, w080, w084 out of a 3 GB heap while the planner resolved one trip; needChain.maxTrials ends a search only once a way stands; review 2: the 100 worlds' largest resolve 3981 ways (w005), a pack with eight more pickaxes and six more woods 9856 in PlanBudgetTest under ground, about 0.3 to 1.2 s and 55 MB at most on the test JVM)", "ways one resolve may price, reused nodes' counted; past it the resolve fails \"plan too large\" with its deepest chain (rule 7), never an out-of-heap");
        Tuning.def("planner.dropsBeforeTake", 5, "job-freeze 2026-11-08 (run JAP: 293 results in a row dropped, the order stood 2:28 and parked)", "after this many worker results in a row dropped for the same changed fact, the next result is taken and said (rule 7: a planner that cannot settle says so and acts)");
        Tuning.def("cave.seenMarginM", 4, "D15 2026-11-08 (run JAD: 66 re-plans in 4 minutes on sightings of the same ore)", "while a caving step runs, a new sighting re-prices the order only when it is this many blocks closer than the step's current target");
        Tuning.def("replan.unchangedHoldS", 15, "0.39.z51 (run L: 66 explore-until-stone starts in ~5 s, 2 a second)", "an explore whose until-source was already known when it started (nothing changed) holds this many seconds before it ends on that source; the order's re-price still cancels it the moment its pick changes");
        Tuning.def("worth.bedSpan", 60, "rm-constants 0.39.u2 (inline literal in Worth)", "the bed worth span (scaled by the night danger)");
        Tuning.def("tools.maxSpares", 3, "0.39.z62 review 3 (run S's 335-block strip needed 2 spare stone pickaxes)", "At most this many spare pickaxes HELD for a way's wear (0.39.z77 spares, run CA: the bag's other pickaxes of the tier count, as new ones of the kind made; unknown uses count 0); more means the rough blocks-per-ore estimate dominates, so the rest is re-planned on the bag of that moment when a pickaxe breaks (said in aa debug)");
        Tuning.def("debug.aaTickMs", 20, "0.39.z62 item 4 (run S 04:57:07-12: client ticks of 3050 and 5586 ms in 'guard+commands (aa)'; design D3a 3.1)", "while debug.loadProbe is on, an AA tick slower than this (ms) gets a 'probe aatick:' line with its sections and the chain resolves in it; 20 ms = 40% of a 50 ms client tick");
        // 0.39.z64 item 4 (runs S-U: every heading from one origin; run U's area: 969 faces, 0 iron): the strip's yield as a fact of the area
        Tuning.def("strip.areaSize", 16, "0.39.z64 item 4 (run U: 251 cells in one ~26x27 area)", "the side of the square (blocks, at one Y) the strip's seen faces and ores are kept per (StripAreas); 16 = a chunk");
        Tuning.def("strip.areaPriorFaces", 200, "0.39.z64 item 4 (run U: 969 faces, 0 iron -> the band's estimate x 5.85)", "how many faces the band's expected ore counts as when blended with an area's seen faces: fewer = the seen faces weigh sooner");
        Tuning.def("strip.areaLookCells", 24, "0.39.z64 item 4", "how far along its heading (cells) a strip way looks at the areas its main tunnel would run through for their seen yield");
        Tuning.def("strip.areaMinFaces", 100, "0.39.z64 item 4", "the seen faces along a heading from which strips from fresh ground (strip.freshStartBlocks away) are offered as ways too, priced by Baritone's walk there and their own areas");
        Tuning.def("strip.freshStartBlocks", 48, "0.39.z64 item 4 (run U: the three headings stayed within ~26 blocks of the origin)", "the farthest (blocks, each heading) a strip from fresh ground may start from the origin; it starts at the nearest cell whose area square has no face seen at that Y (review 6: the offset follows the area facts)");
        // 0.39.z71 (design D2 3.2 / 3.5, Job B): the step monitor
        Tuning.def("monitor.everyTicks", 20, "0.39.z71 (D2 3.5: one look a second, 20 ticks = 1 s)", "ticks between two looks of the step monitor at the running step's signals (cheap compares only)");
        Tuning.def("monitor.stallS", 30, "0.39.z71 (D2 3.5, a guess: run O 180 s silent, run P 36+ s churn; Brain's fast watch 40 s sits above it)", "seconds a judged step may go with no new best in any of its signals (goal, feet, made, break stage, placed, explored) before the monitor re-plans it on a typed fact");
        Tuning.def("monitor.silentS", 45, "job-mon (run JAI 00:46:42-00:52:42: the chop said 'no face in sight' once, then 6 min with no move, no break, no word; the 180 s outer watch fired twice)", "seconds a judged step may go with no move of the feet, no break, no bag gain, no placed block and no new Baritone line before the monitor ends it with what Baritone last said (well under jobPort.noProgressMs, the outer watch)");
        Tuning.def("monitor.noPathFails", 3, "0.39.z71 (D2 3.5, a guess: run P 00:04:15-21 CALC_FAILED every ~5 s on one target)", "Baritone's failed path searches since the step's last new best, with nothing executing, before the monitor re-plans it ('Baritone found no path N times')");
        Tuning.def("debug.monitorProbe", 0, "0.39.z71 (D2 3.6)", "1: one '[entropybot] probe monitor:' line per verdict change, per look while stalled and per look whose signals are not loaded (feet, step, verdict, goal and its best, made, break stage, placed, failed searches, executing, the reason); 0: off");
        Tuning.def("debug.surfaceProbe", 0, "job-surface (run JAL 01:43:18 'under ground (surface 7 up)' at a spawn said to be under a tree)", "1: one '[entropybot] probe surface:' line per cell read as under ground (the block the leaf-free top stopped on, its y, the client's MOTION_BLOCKING and WORLD_SURFACE); 0: off");
        // 0.39.z76 J3-mod (rule 14: each with its run and reason)
        Tuning.def("steps.carIdleTicks", 80, "0.39.z76 J3-mod item 0 (run AL 21:06:51 'probe stall: process INACTIVE, goal null'; run AK 20:49:42-20:50:10: the goal null 1-5 ticks after each CALC_FAILED, the explore sets it again within 20 ticks; the travel walk sees an idle Baritone only after jobs.startWaitTicks 40 + its once-a-second check = 60 ticks): above the longest gap a working step leaves, far under monitor.stallS", "ticks Baritone may stand idle with no goal, no process in control, nothing executing and no search running under a step that drives it before the step ends with Baritone's own reason (which process dropped the goal, after a failed search or not, or 'the goal was never set') - instead of the monitor's monitor.stallS");
        Tuning.def("pathCost.pricedTop", 2, "0.39.z76 J3-mod item 2 (rule 18 amended 2026-10-25 late evening, owner: rank rough, walk exact; runs P-AB: slow ticks of 2-5 s while the planner priced whole chains, run AD notes 3; run AL's probe load: a priced search per known source before the first step)", "the known sources of one need ranked by Baritone's estimate (IPathEstimate, no search; the straight metres when it is not known) that get a full priced path; the rest are 'ranked' (no ask, never a price; aa why says so). A source whose walk Baritone found unreachable does not use a place");
        Tuning.def("pathCost.askFactor", 2, "job-start (run JAK 01:28:31: 7 first answers pending in the fork while the bot stood 40 s before its first move; asks queue first come behind pathCost.maxPending)", "a way of one need is asked for a priced path only when Baritone's estimate is at most this many times the estimate of the first way asked; past it the way is 'ranked' (no ask, never a price), so the search slots go to the ways that can win");
        // nav step 9c, the route checker (the ghost body from dry-run package 1, m0j 2026-11-27: "bring its parts into a 9c branch")
        Tuning.def("ghost.check", 1, "nav step 9c (m0j 2026-11-27, report only)", "1: a ghost flies each part of an aa nav go trip first and the books compare it with the real walk (aa nav status); 0: off");
        Tuning.def("ghost.ticksPerTick", 200, "dry-run package 3 (package 1: about 0.01-0.03 ms per ghost tick)", "the most ghost ticks one game tick may run");
        Tuning.def("ghost.msPerTick", 2, "dry-run plan (m0j 2026-11-26: under 2 ms per game tick on average)", "milliseconds of ghost work one game tick may spend; it stops at the first step past it");
        Tuning.def("ghost.deadlineTicks", 40, "dry-run package 3, a guess (2 s: a part is usually still being walked)", "game ticks a part may wait for the ghost's verdict before it is marked unchecked (never pass)");
        // ghost steering S1 (plan to-do/nav-steer.md, m0j 2026-11-27: "do what you think makes sense"); first guesses, set by the S4 water course
        Tuning.def("nav.front", 1, "front door F3 (m0j 2026-11-28: every walk through our own route and steering, Baritone behind a switch)", "1: a travel walk to a fixed cell (goto, come, home on foot, AA's walk steps) is driven by our nav, walk only; 0: Baritone drives every walk as before");
        Tuning.def("nav.parkour", 1, "front door, gap jumps (m0j 2026-11-28: the gap lanes fell back to Baritone)", "1: our nav's walks jump gaps (up to 3 air cells with a sprint, as the fork's parkour; never placing mid-jump); 0: walks go round or fall back");
        Tuning.def("nav.longJump", 0, "4-block jumps (m0j 2026-11-29: curious about 4 block jumps; off by default: 8 of 10 landed in cloud lane 12, the take-off depends on where the last ground tick falls)", "1: with nav.parkour on, our walks also jump a 4-air gap (a sprint jump off the last sliver of the block, the longest flat jump in vanilla); 0: at most 3 air, as the fork");
        Tuning.def("nav.diagJump", 1, "diagonal jumps (m0j 2026-11-29: we also need diagonal jumps, a diagonal length of 2 and up one)", "1: with nav.parkour on, our walks jump 2 by 2 over one empty corner cell, level or one up; 0: no diagonal jumps");
        Tuning.def("nav.diagLetGo", 1.0, "cloud diagonal course (m0j 2026-11-29: diagonal jumps; held keys flew a level jump past the 1x1 landing, 11 of 11 runs clean at 1.0)", "a level diagonal jump lets go of the keys once this far along the jump (blocks from the start's centre) in the air; air drag lands it about 1.5 on per axis");
        Tuning.def("nav.hands", 1, "front door, no Baritone (m0j 2026-11-29: chose to let our nav break and place on walks; with the backup off, every failed cloud lane needed a break or a place)", "1: our nav's walks may break and place (the guard prices which blocks may go); 0: walk only, as before");
        Tuning.def("nav.plug", 1, "water plugging (m0j 2026-11-29: plug the hole the water comes from instead of swimming it; placing is a choice the bot may make, later weighed against griefing)", "1: with hands on (nav.hands 1) and a full block in the bag, the planner also prices plugging the holes that feed flowing water on the route; 0: never plugs");
        Tuning.def("nav.plugSources", 2, "water plugging, a guess (more is a river)", "the most source holes one stretch of flowing water may come from and still be plugged");
        Tuning.def("nav.plugCells", 64, "water plugging, a guess", "the most water cells walked upstream to find the holes");
        Tuning.def("nav.plugReach", 4.5, "water plugging (the game's block reach)", "a hole is plugged from the start of a route move whose eyes are within this many blocks of it");
        Tuning.def("nav.plugTicks", 40, "water plugging, a guess (a place plus the drain: water flows a cell every 5 ticks)", "ticks priced for each hole plugged");
        Tuning.def("nav.plugCost", 20, "water plugging (m0j 2026-11-29: placing should one day be weighed against griefing; this is that weight for now)", "extra ticks priced for each block left in the world by a plug; raise it to plug only when much better");
        Tuning.def("nav.plugWait", 100, "water plugging, a guess (8 cells of flow drain in about 40 ticks)", "ticks a plug step waits for the route's wet cells to dry before the move fails and plans again without plugging");
        Tuning.def("nav.plugFaceTicks", 20, "water plugging, a guess", "ticks a plug step may go without a face next to the hole in sight before it fails (the trip plans again without plugging)");
        Tuning.def("nav.retries", 3, "no Baritone (m0j 2026-11-29: be reliable without Baritone as a backup; cloud lane 11 failed at a second place with one block in the bag)", "a failed move plans again from where the body stands, at most this many times a trip, before the trip fails");
        Tuning.def("nav.fallback", 0, "no Baritone (m0j 2026-11-29: chose off by default, keep the code; backup off passed lanes 42/42, water 12/12, random trips 45/45, diagonal course 11/11)", "1: a walk our nav refuses or fails is taken over by Baritone from there, logged with our reason and counted in aa nav status; 0: the walk fails with our reason");
        Tuning.def("steer.on", 1, "steering S2 (m0j 2026-11-27)", "1: in water, or more than 2 blocks off the route, an aa nav go trip is steered by trying key choices on the ghost first; 0: the moves drive as before");
        Tuning.def("steer.horizon", 15, "steering S1, a guess (m0j 2026-11-27: 8 options x 10-20 ticks, about 3 ms at 0.02 ms a ghost tick)", "ticks each key choice is tried in the ghost before the steerer compares them");
        Tuning.def("steer.tripDrift", 0.5, "steer-only trip (m0j 2026-11-29: watch the steerer navigate the whole way first)", "blocks the real body may be off the ghost's track while it plays the steered keys back; past it the rest is steered again from where the body is");
        Tuning.def("steer.tripMaxTicks", 2400, "steer-only trip, a guess (2 minutes of walking)", "ghost ticks the steerer may take for one route part before the steer trip fails");
        Tuning.def("steer.tripReplans", 10, "steer-only trip (cloud swims: the body drifts 0.5 off the ghost about every 60 played ticks in water, 3-5 times a 19-block swim)", "times one steer trip may steer the rest again after the body drifted, before it fails");
        Tuning.def("steer.tripMs", 6, "steer-only trip (cloud: at the walk ghost's 2 ms a 130-tick swim took 2 s to work out while the body sank)", "milliseconds a game tick may spend steering the steer trip's ghost (the body waits meanwhile)");
        Tuning.def("steer.tripWait", 40, "steer-only trip (cloud: the body drifted 0.6-1.6 blocks in water while the plan was worked out)", "ticks the steer trip's ghost first stands with no keys, mirroring the real body's wait; playback starts at the frame for the ticks really waited");
        Tuning.def("steer.refine", 0, "scenario library step 1 (m0j 2026-11-29: make the steerer more precise); off for walks until it is measured there", "1: the walk steerer also tries the best plain choices again with a second part (let go, brake); 0: plain choices only");
        Tuning.def("steer.refineTop", 2, "scenario library step 1, a guess", "how many of the best plain choices get the finer two-part tries");
        Tuning.def("steer.refineStep", 3, "scenario library step 1, a guess (a jump's air time is about 12 ticks)", "a finer try's second part may start every this many ticks into the try");
        Tuning.def("steer.tripRefine", 1, "scenario library step 1 (m0j 2026-11-29)", "1: a steer-only trip (aa nav steer) uses the finer two-part tries; 0: plain choices only");
        Tuning.def("steer.tripSettle", 6, "scenario library step 1 (cloud pillar course: a sprint jump passing through the landing cell mid-air scored as there and fell past it)", "a steer trip's try that reaches a target cell runs this many ticks more and counts only if still in one; 0: off");
        Tuning.def("steer.library", 1, "scenario library (m0j 2026-11-29: save simulated scenarios, find one that is similar)", "1: the walk steerer (water, back to the route) asks the world's scenario book first and fills it; 0: the full search every time (aa nav steer always uses the book)");
        Tuning.def("steer.bookMisses", 2, "scenario library, a guess", "a kept try that fails to get there this many times in a row is dropped from the book");
        Tuning.def("steer.bookMax", 20000, "scenario library, a guess (a line is about 150 bytes: 3 MB)", "the most spots the scenario book keeps per world; full, it keeps what it has");
        Tuning.def("steer.bookPerSpot", 3, "scenario library (m0j 2026-11-29: keep the ones that work as backups)", "the most kept tries for one target offset and body state; each matching one is tried, most used first, before the full search");
        Tuning.def("steer.every", 2, "steering S1, a guess", "the steerer re-tests its options every this many game ticks");
        Tuning.def("steer.hold", 4, "steering S1, a guess (keeps it from flip-flopping)", "a newly picked key choice is kept at least this many ticks, unless the held one now hurts");
        Tuning.def("steer.giveUpTicks", 60, "steering S1 plan, error catching (3 s)", "ticks the real body may go without getting closer to the aim before the steerer gives up with a reason");
        Tuning.def("steer.progress", 0.25, "steering S1, a guess (a quarter block)", "blocks closer to the aim that count as progress for steer.giveUpTicks");
        Tuning.def("steer.upWeight", 1, "steering S1, a guess (height counts like distance across)", "how much a block of height weighs against a block across in the steerer's distance");
        Tuning.def("steer.hurtCost", 20, "steering S1, a guess (worse than any miss within the horizon)", "blocks added to a try that hurts (lava, fire, a hard fall, drowning); low air adds up to this much more");
        Tuning.def("steer.airLow", 100, "steering S1, a guess (a third of the lungs, about 5 s of air)", "air (300 = full) under which a try costs more as the air runs out");
        Tuning.def("steer.keepBonus", 0.1, "steering S1, a guess", "blocks taken off the held choice's score, so a near-tie does not switch");
        // brain plan 6 step 1 (m0j 2026-11-28: the planner must not loop or freeze on a big modpack; keep the old search behind a switch)
        Tuning.def("recipeMap.on", 1, "brain plan step 1 (m0j 2026-11-28)", "1: an item's recipes are trimmed by the bottom-up recipe map (the cheapest recipeMap.ways by the map's price kept, ties too; ones it cannot price kept after) before the planner prices them; 0: every recipe, the old search");
        Tuning.def("recipeMap.ways", 4, "brain plan step 1, a guess (keeps coal and charcoal both in for a torch)", "recipes of one item the planner still prices by time after the recipe map's trim");
        Tuning.def("strip.areaMinFactor", 0.5, "0.39.z64 review 5 (a vein is several ore blocks together - 1.21 ore_iron_middle size 9 - so one vein in few faces is clumping, not a richer area)", "the lowest an area's seen yield may scale the band's blocks per ore: 0.5 = at most twice as rich as the band says, so one vein cannot make a strip look 30x richer");
    }
}
