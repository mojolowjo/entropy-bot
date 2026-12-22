package io.github.mojolowjo.entropybot.nav.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.mojolowjo.entropybot.nav.fork.ForkPhoto;
import io.github.mojolowjo.entropybot.sim.GameBoot;
import java.lang.reflect.RecordComponent;
import java.util.List;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** nav step 2: every NavConfig default equals the same-named setting's default in the fork's baritone.api.Settings (its photo). */
public class NavConfigTest {
    @BeforeAll
    static void boot() { GameBoot.boot(); }

    /** One side's default of each setting we have, in our order: a row per setting. A setting the side lacks answers why. */
    public static void ask(BiFunction<String, Object, Object> valueOf, ForkPhoto.Rows out) throws Exception {
        NavConfig cfg = NavConfig.defaults();
        for (RecordComponent group : NavConfig.class.getRecordComponents()) {
            Object g = group.getAccessor().invoke(cfg);
            for (RecordComponent c : g.getClass().getRecordComponents()) {
                out.row(c.getName(), List.of(String.valueOf(valueOf.apply(c.getName(), c.getAccessor().invoke(g)))));
            }
        }
    }

    public static ForkPhoto.Names names() { return new ForkPhoto.Names(i -> "default"); }

    @Test
    void everyDefaultIsBaritones() throws Exception {
        ForkPhoto.Seen seen = ForkPhoto.compare("settings", names(), out -> ask((name, ours) -> ours, out));
        assertEquals(62, seen.rows(), "the planning half reads 62 settings (to-do/nav-steps-1-6.md step 2)");
    }
}
