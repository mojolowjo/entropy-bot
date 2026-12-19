package io.github.mojolowjo.entropybot.aa.judge;

import java.util.List;

/**
 * Judgment step 1 (m0j 2026-12-05, private_playground plans/judgment.md): the face every decider shows to the judgment
 * scenarios. The owner gives orders ({@link #order}); each tick the decider is handed the facts and answers what runs
 * now; the world reports back when the thing that ran is finished ({@link #done}) or could not be done
 * ({@link #failed}). Today's scored brain (behind an adapter in the tests) and the task stack (step 2) both answer
 * through it, so the same scenarios measure both: how often the bot switches, and how often it cuts something off
 * half done.
 *
 * <p>What runs is one of: {@link #orderId(String) "order:<id>"}, {@link #EAT}, {@link #SAFE} (get out of danger),
 * {@link #HIDE} (the old night shelter; the stack has none), {@link #IDLE}.
 *
 * <p>Pure (JUnit: JudgeScenariosTest). Loader notes: none.
 */
public interface Judge {
    String EAT = "eat";
    String SAFE = "safe";
    String HIDE = "hide";
    String IDLE = "idle";
    String ORDER = "order:";

    /** The id of an order as the judge answers it. */
    static String orderId(String id) { return ORDER + id; }

    /** The owner gives an order (run in the order given, m0j 2026-12-05 question 2). */
    void order(String id);

    /** The thing that ran ({@link #tick}'s answer) is finished: the order is met, the meal eaten, the danger gone. */
    void done(String what);

    /** The thing that ran could not be done (no food in the bag, no way out). */
    void failed(String what, String why);

    /** What runs now, given the facts. */
    String tick(JudgeFacts f);

    /** The lines said to the owner so far (warnings, "starting ...", "stuck"), oldest first. */
    List<String> told();
}
