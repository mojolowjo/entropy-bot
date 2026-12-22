package io.github.mojolowjo.entropybot.cave;

import java.util.function.IntPredicate;

/**
 * The lowest level the feet can be on (off-baritone step 1a). The six item 02 games asked 15 times for a dig down to y -64,
 * the bedrock floor: the ore curve's peak is there and nothing held it above the floor, so the bot stood at -60 to -63 until
 * something gave up. The rule: going up from the world's bottom, the first level where neither the feet's layer nor the
 * head's holds an unbreakable block, above the bottom layer (the feet need a floor). Only the run at the bottom counts: an
 * unbreakable block higher up changes nothing. "Unbreakable" is the game's own fact, never a block's name.
 * Pure (JUnit: LowestFeetTest). Loader notes: none; the reader is commands/LowestFeetLive.
 */
public final class LowestFeet {
    private LowestFeet() {}

    /**
     * {@code minY}: the world's bottom layer; {@code maxY}: the first level over its top; {@code unbreakable}: the layer holds
     * an unbreakable block. Null: no level fits (every layer holds one).
     */
    public static Integer of(int minY, int maxY, IntPredicate unbreakable) {
        boolean feet = unbreakable.test(minY + 1);
        for (int y = minY + 1; y < maxY - 1; y++) {
            boolean head = unbreakable.test(y + 1);
            if (!feet && !head) return y;
            feet = head;
        }
        return null;
    }

    /** The level {@code y} held at or above {@code lowest} (null: not known, nothing held). */
    public static int hold(int y, Integer lowest) { return lowest == null ? y : Math.max(y, lowest); }
}
