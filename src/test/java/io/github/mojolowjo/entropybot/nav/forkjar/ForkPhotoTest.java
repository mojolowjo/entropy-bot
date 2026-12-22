package io.github.mojolowjo.entropybot.nav.forkjar;

import static org.junit.jupiter.api.Assertions.assertFalse;

import io.github.mojolowjo.entropybot.baritone.CostAdvisorHook;
import io.github.mojolowjo.entropybot.nav.config.NavConfigTest;
import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.nav.moves.MovesMatchForkTest;
import io.github.mojolowjo.entropybot.nav.price.PricingMatchForkTest;
import io.github.mojolowjo.entropybot.nav.rules.RulesMatchForkTest;
import io.github.mojolowjo.entropybot.nav.rules.SearchContextTest;
import io.github.mojolowjo.entropybot.nav.rules.ToolSetTest;
import io.github.mojolowjo.entropybot.nav.search.SearchMatchForkTest;
import io.github.mojolowjo.entropybot.nav.world.ScanMatchForkTest;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Off Baritone, step 9h: while the fork's jar is in {@code libs/}, the photo of its answers is still what it answers. With
 * {@code -PforkPhoto} each test takes its part of the photo anew instead (nav/fork/ForkPhoto says where it is kept):
 * {@code ./gradlew test --tests '*ForkPhotoTest*' -PforkPhoto}. Goes with the jar (step 9i); the photo and the tests that
 * read it stay.
 */
class ForkPhotoTest {
    private static final boolean TAKE = Boolean.getBoolean("forkPhoto");

    @BeforeAll
    static void boot() { GameBoot.boot(); }

    private static void photo(String name, String about, ForkPhoto.Names names, ForkPhoto.Cases fork) throws Exception {
        if (TAKE) ForkPhoto.take(name, about, fork);
        else ForkPhoto.compareExact(name, names, fork);
    }

    @Test void settings() throws Exception {
        Function<String, Object> s = ForkSides.settings();
        photo("settings", "The defaults of its settings that NavConfig has too (NavConfigTest).", NavConfigTest.names(),
                out -> NavConfigTest.ask((name, ours) -> s.apply(name), out));
    }

    @Test void toolSpeeds() throws Exception {
        photo("tool-speeds", "ToolSet.calculateSpeedVsBlock, a row per block (ToolSetTest).", ToolSetTest.names(),
                out -> ToolSetTest.ask(baritone.utils.ToolSet::calculateSpeedVsBlock, out));
    }

    @Test void prices() throws Exception {
        photo("prices", "CalculationContext's prices of a place and a break (SearchContextTest).", SearchContextTest.names(), ForkSides::prices);
    }

    @Test void rules() throws Exception {
        photo("rules", "MovementHelper's answers, a row per config, neighbourhood and block state (RulesMatchForkTest).", RulesMatchForkTest.names(),
                out -> RulesMatchForkTest.ask(ForkSides::rules, out));
    }

    @Test void rulesKept() throws Exception {
        photo("rules-kept", "A cell a job keeps, KeepCells (RulesMatchForkTest).", RulesMatchForkTest.keptNames(), ForkSides::kept);
    }

    @Test void rulesFalling() throws Exception {
        photo("rules-falling", "Mining under a falling block with an advisor (RulesMatchForkTest).", RulesMatchForkTest.fallingNames(), ForkSides::falling);
    }

    @Test void moveCatalog() throws Exception {
        photo("move-catalog", "Its Moves in order: name, offsets, dynamicXZ, dynamicY (MovesMatchForkTest).", new ForkPhoto.Names(i -> "move " + i),
                out -> out.row("Moves", ForkSides.catalog()));
    }

    @Test void moves() throws Exception {
        photo("moves", "Where every move ends and what it costs, a row per setup and random world (MovesMatchForkTest).", MovesMatchForkTest.names(),
                out -> MovesMatchForkTest.ask(ForkSides::moves, out));
    }

    @Test void search() throws Exception {
        photo("search", "Its A* on the sim's worlds, a row per world and goal (SearchMatchForkTest).", SearchMatchForkTest.names(),
                out -> SearchMatchForkTest.ask(ForkSides.search(), out));
    }

    @Test void pricing() throws Exception {
        photo("pricing", "Its moves' cells, kept path and path memory on those routes (PricingMatchForkTest).", PricingMatchForkTest.names(),
                out -> PricingMatchForkTest.ask(ForkSides::route, out));
    }

    @Test void scan() throws Exception {
        photo("scan", "Its FasterWorldScanner on the sim's worlds, a row per world and block set (ScanMatchForkTest).", ScanMatchForkTest.names(),
                out -> ScanMatchForkTest.ask(ForkScan::find, out));
    }

    /** CPU item 5: CostAdvisorHook.Direct implements the fork's CostAdvisor (no Proxy); it goes with the hook. */
    @Test void theHookIsACostAdvisor() {
        baritone.pathing.movement.CostAdvisor a = new CostAdvisorHook.Direct();
        assertFalse(java.lang.reflect.Proxy.isProxyClass(a.getClass()), "the fork's advisorKind() says direct");
    }
}
