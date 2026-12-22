package io.github.mojolowjo.entropybot.nav.drive;

import io.github.mojolowjo.entropybot.commands.AirLive;
import io.github.mojolowjo.entropybot.nav.rules.AirBudget;
import io.github.mojolowjo.entropybot.nav.rules.SearchContext;
import io.github.mojolowjo.entropybot.nav.search.Breath;
import io.github.mojolowjo.entropybot.nav.search.Path;
import io.github.mojolowjo.entropybot.nav.util.BetterBlockPos;
import net.minecraft.client.player.LocalPlayer;

/**
 * Off-baritone step 3: the pilot's breath in the live game: the route's cells through the search's own rules ({@link Breath}),
 * the air of this tick from the player. Not pure (the game side). Loader notes: vanilla LocalPlayer.
 */
record RouteAir(LocalPlayer p, SearchContext c) implements Pilot.Air {
    @Override public double stretch(Path path, int index) { return Breath.stretch(c, path, index, c.airWork); }

    @Override public boolean fromAir(Path path, int index) {
        BetterBlockPos s = path.positions().get(index);
        return !Breath.under(c.bsi, s.x, s.y, s.z);
    }

    private AirBudget air() { return AirLive.budget(p); }

    @Override public double now() { AirBudget a = air(); return a == null ? Double.POSITIVE_INFINITY : a.now(); }

    @Override public double toNone() { AirBudget a = air(); return a == null ? Double.POSITIVE_INFINITY : a.toNone(); }

    @Override public boolean full() { AirBudget a = air(); return a == null || a.isFull(); }

    @Override public double fillTicks() { AirBudget a = air(); return a == null ? 0 : a.fillTicks((a.max() - a.air()) / a.loss()); }

    @Override public boolean inWater() { return p.isInWater(); }
}
