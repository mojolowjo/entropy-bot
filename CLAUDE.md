# Entropy Bot (the mod)

A client-side NeoForge mod for Minecraft 1.21.1 that drives one Minecraft account as a HELPER bot for its owner. The
owner gives orders (`aa want <item>`); the brain runs them in the order given as a task stack, plans each one by pricing
ways from the game's own data (recipes, tags, loot tables, world-gen, burn times; never name lists), runs the plan as
typed steps and re-plans on facts. Walks and taking blocks run on our own code (`nav/`, `take/`). The mod is moving off
Baritone (branch `claude/off-baritone`): placing, station use and a few small walks still run on our Baritone fork.
This file describes commit ea003bb; the move is in progress, so check the code.

Sessions are run from the PRIVATE operator repo `..\minecraft-bot`: read its `CLAUDE.md` (session rules) and the current
plans and maps under `project-files/` (start at `START-HERE.md`) before touching code here. Design docs live in that
repo; this file links them by relative path. This repo is PUBLIC.

## Build and run
- JDK 21. Linux / macOS: `./gradlew test build`. Windows: `$env:JAVA_HOME="C:\Program Files\Java\jdk-21"`, then
  `.\gradlew.bat test build --offline`. About 3600 JUnit test methods. Jar in `build/libs/entropybot-<mod_version>.jar`
  (`mod_version` is in `gradle.properties`).
- The fork jar is STILL NEEDED to compile: copy `baritone-unoptimized-neoforge-1.11.3-entropy.jar` into `libs/` (never
  committed, never downloaded). Gradle also fetches the stock jar and checks its sha1, but the code uses fork-only APIs.
- The "matches the fork" tests read saved answers in `src/test/resources/fork-photo/` (differences on purpose go in
  `<name>.changes.txt` with a reason). `-PforkPhoto` takes the photo anew from the jar (`nav/forkjar`).
- `.\gradlew.bat runClient` starts a dev client with Baritone. Test games are launched from the operator repo:
  `..\minecraft-bot\tools\test_world.ps1 -Fresh -World <w> -Template peaceful -Port 8768 -Jar <jar>`, driven by
  `..\minecraft-bot\bridge.ps1`, log at `<instance>\minecraft\logs\latest.log`.
- Install: the mod jar plus ONE Baritone jar (the fork) in the client's `mods`. Client only; the server never sees it.
- CI (`.github/workflows/build.yml`) runs `gradlew build` on pushes to `main`, on tags and on pull requests. It has only
  the stock jar. Release steps: `..\minecraft-bot\docs\RELEASING.md`.

## Project map (`src/main/java/io/github/mojolowjo/entropybot/`)
| Package | Responsibility | Key classes |
|---|---|---|
| root | mod entry and wiring | `EntropyBot` (NeoForge events), `Core` (the client tick), `JarPacks` (the client's jars as data packs), `Quiet` (no silent catch) |
| `aa/` | the planner and the needs | `NeedChain` (THE planner: "I need N of X"), `Playbook`, `Nearby`, `FoodOptions`, `AaDesires` (orders and helpers), `AaTree` (thin root) |
| `aa/brain/` | the brain, orders, game knowledge | `Brain` (task stack), `Goals` (orders), `BatchWay`, `Failures`, `ItemWorth`, `TechTree`, `LootBook`, `OreBand`, `Tuning` + `TuningDefs` |
| `aa/judge/` | what may cut or join the order | `TaskStack`, `DeathLine`, `FoodForecast`, `HeartForecast`, `ToolForecast`, `Deaths`, `CutCounter` |
| `aa/moves/` | typed steps | `Step` (sealed), `Steps` (step machine), `AirWatch`, `DriveCount`, `JobHands` + `BaritoneHand` (place, use), `BaritoneCar` |
| `aa/core/`, `aa/door/`, `aa/trail/` | blackboard; who may start a job; the way home | `Blackboard`, `Inputs`, `JobPort`, `Door`, `Driver`, `Trail` |
| `commands/` | game-side adapters and verbs | `Commands`, `AaCommands`, `AaRuntime`, `StepRun`, `StepHands`, `Jobs`, `GoalWalk`, `TakeBlocks`, `VeinMine`, `SmallDig`, `PlannerPort`, `PlannerWorker`, `AnswerWorks`, `LivePathPrice`, `NavPricedPath` |
| `nav/` | our own pathing | `search/AStarPathFinder`, `moves/`, `rules/`, `world/BlockScan`, `drive/` (`DriveLive`, `Pilot`, `WalkRules`, `NavPricing`), `steer/Steerer`, `price/PriceQueue` |
| `ghost/` | a throwaway player copy for dry runs | `GhostPlayer` |
| `take/` | which cells a job breaks, which drops it picks up | `TakePlan`, `DropPlan`, `TakeFails` |
| `craft/`, `craft/map/` | crafting, smelting, the bottom-up recipe map | `CraftPlanner`, `CraftJob`, `FurnaceJobs`, `McRecipes`, `FuelWood`; `MapBuilder`, `RecipeMaps` |
| `sense/`, `cave/`, `poi/`, `world/` | what the bot has seen, caves, surface height | `ChunkPass`, `OreIndex`, `Seen`, `Sightings`, `CaveRecord`; `CaveWalk`, `MineRules`; `Pois`; `SurfaceHeight` |
| `guard/`, `restore/` | may this block go, and put it back | `BreakPolicy` (the one authority), `GuardCore`, `Guard`, `PolicyRuntime`; `Ledger`, `RestorePlan` |
| `baritone/`, `engine/` | Baritone hooks; hands and body facts | `BaritoneHook`, `CostAdvisorHook`, `SafetyNet`; `Reflexes` (facts, asked-for attack and eat; no reflexes), `EngineProcess`, `DangerMoves` (`pillar`) |
| `threat/` | hit log and hostile reach (facts) | `ThreatRuntime`, `ThreatFacts`, `ReachGrid` |
| `clear/`, `camp/`, `farm/`, `move/`, `vocab/`, `storage/`, `gui/` | older engines and rules that steps still call | `ClearEngine`, `FarmRound`, `Stock`, `SurfaceSeal`; check callers before deleting |
| `fast/`, `api/`, `events/`, `io/`, `memory/` | HTTP channel, script face, event ring, files | `FastServer` (127.0.0.1, key header), `BotAPI`, `EventRing`, `BotFiles`, `WorldState`, `Knowledge` |
| `recorder/`, `watchview/`, `surface/`, `map/`, `view/`, `screen/`, `blind/` | owner tools | `FlightRecorder`, `TunnelView`, `SurfaceExport`, `TerrainMap`, `ReplyShaper`, `DashboardProcess` |
| `sim/`, `plan/` | saved game moments; the old action table | `Scenario`, `ActionTable` |
| `mixin/` | 13 mixins (default `require = 1`; recorder and watch hooks use 0) | `GuardMixinGameMode`, `GuardMixinCalculationContext`, `RecorderMixinClientLevel`, `GhostMixinEntityAccess` |

Tests: `src/test/java` mirrors the packages (about 660 files). Pure classes are tested with fakes. Scenario tests
`Z<nn>...Test` and `*ScenariosTest` mirror `..\minecraft-bot\docs\SCENARIOS.md`. `src/test/.../sim/` plays an order with
the real brain, planner and step machine on a fake world (`SimWorldsTest` runs only with `SIM_WORLDS=1`).

## How the decisions work (game state -> decision -> action)
The tick (`Core.onClientTick`): guard, `Commands.tick` (typed steps every tick, `AaRuntime` every 5 client ticks, jobs),
the chunk pass, recorder, policy snapshot. Our nav drives in `ClientTickEvent.Pre`. Details: `docs/ARCHITECTURE.md`.

1. **Facts.** `AaRuntime` fills the `Blackboard`: `SenseRuntime.sense()` every 10 ticks (health, food, bag, light,
   time), plus lazy suppliers for the planner's world (`needWorld`) and food facts. A fact is loaded, empty or NOT
   LOADED (rule 15): never treat "not loaded" as "none".
2. **Brain.** `Brain` is a task stack: the owner's orders run in the order given. At a step end the food, heart and
   tool forecasts may push one helper. The death line (lava, fire, a deadly fall, unexplained heart loss) may cut a step
   at once. `aa pause`, `aa resume`, `aa skip`. Nothing is scored. The old reflexes are gone.
3. **Plan.** `NeedChain` asks: have it; craft it; smelt it; dig it; hunt it; else explore until a source is known. Each
   way is priced in rough seconds. Walk prices come from our nav (`nav.price` 1). Planning runs on a background thread.
   An answer is taken if it STILL WORKS (`AnswerWorks`), even when facts it read have moved (owner, 2026-12-21).
4. **Act.** `Steps` runs typed `Step`s on `StepHands`. Walks: `GoalWalk` / `DriveLive`. Breaking and drops:
   `TakeBlocks`. Placing and station use: `JobHands` on the Baritone fork. No class under `aa/` builds a command string.
5. **Re-plan.** A failed step becomes a fact; the order repairs or re-plans without that source. The same try failing
   twice parks the order and tells the owner. A parked order wakes when a fact it waits on changes.

**Eating.** Nothing eats on its own. The food need (`FoodModel`, `FoodOptions`) runs as the stack's helper when the
forecast says so; the eat hand is in `engine/Reflexes`.

**Air.** Routes carry an air budget (`nav/search/Breath`); `AirWatch` covers steps that no route of ours covers.

**Finding.** `ChunkPass` reads each chunk once into `OreIndex`; a block is a SOURCE only with an exposed face or when a
ray from the eyes saw it (`Seen`, `Sightings`, rule 17: no x-ray). `NearbyLive` scans loaded chunks with `BlockScan`.

## Conventions
- **Pure core, thin adapters.** Decision classes have no Minecraft types and a JUnit test; the game side is a
  `*Runtime` / `*Live` / `*Hands` class in `commands/`. Every class javadoc ends with "Pure (JUnit: X). Loader notes:
  ..." naming the vanilla or NeoForge API it touches (Fabric port in mind).
- **Comments cite the cause**: "0.39.z51 item 3 (run L 16:30: ...)". `z<NN>` numbers are old 0.39 versions; `mod_version`
  is now 0.40.0.
- **Every hand number is a `Tuning` entry** (`TuningDefs`: name, default, the run that set it, why); `aa tune` changes
  it per world; `src/test/resources/tuning-defaults.txt` fails the build when a default moves. `// structural:` marks
  the few constants that are geometry, not tuning.
- **No name lists** (`NoNameListsTest`): items, blocks, tools, food by tags, recipes, loot and components only.
- **No silent failure** (`NoSilentCatchTest`, `Quiet.warn`): every "no" has a readable reason; a step ends on an
  observed state with a timeout and a named failure, never on "I clicked".
- **One pair of hands** (`MoversTest`): key presses, camera setting, block breaking and `useItemOn` live only in
  `aa/moves/` and `nav/drive/`. Outside them the test keeps an exact count per file that may only shrink. New walks use
  our nav; do not add Baritone calls.
- **Logging**: `[entropybot]` prefix, rate-limited; `LOG.info` for decisions the owner reads in `latest.log`.
- **Scenario first**: a fix starts as a scenario test with hand-computed seconds, then code, then the owner's watch.
- **Planner answers** are taken if they still work. The older "never act on a stale answer" rule no longer holds for
  them (owner, 2026-12-21). "Loaded / empty / NOT LOADED" still holds.
- Rules 1-19 with their checkers (private repo): `..\minecraft-bot\docs\RULES.md`. Owner wording: `..\minecraft-bot\docs\OWNER_SAYS.md`.

## Rules for working here
- **You cannot see the game world. Never guess what happens in-game.** If you are unsure, add a clear `[entropybot]`
  log line and ask the owner to run the game and paste the output. A test run's notes contain only what the game LOGGED.
- **Before changing a system, read the related code and explain how it currently works** (the class javadocs are
  the map; `aa why`, `aa debug want <item>` and `aa status` show the live decision).
- **Make small, focused changes rather than large rewrites.** One job, one commit. Branch from the current working
  branch and open a draft PR (the old `job-z<NN>`-from-`main` naming is history).
- The owner does nothing by hand: do every edit, build and install yourself. Plans before builds; get the yes once per
  job, then run it to its end. Agents never launch a game.
- Never put the server address or the dashboard key in this repo, and never print the key.
- Keep `..\minecraft-bot\docs\COMMANDS.md` and `MENU.md` current for every verb (`VerbTableTest` checks
  `COMMANDS.md` only when the operator repo is checked out beside this one as `..\minecraft-bot`).
