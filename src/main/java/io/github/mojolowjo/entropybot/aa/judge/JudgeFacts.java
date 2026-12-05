package io.github.mojolowjo.entropybot.aa.judge;

/**
 * Judgment step 1: the facts a decider sees each tick, in the game's own units (no scores). Health and food are the
 * game's half-point numbers (0..20); {@code foodCarried} is the nutrition of the food in the bag (bread = 5);
 * {@code workLeftS} is the running order's work still to do, in seconds (the forecast's input; NaN = not known).
 * {@code night} and {@code surface} feed the old night shelter only; {@code threat} = a hostile is close (the old danger
 * desire's input; the task stack only reacts through the death line, step 4). {@code drainPerS} is the food (energy:
 * food + saturation) the running work uses per second (FoodModel's measured rate; NaN = not known, or hunger does not
 * drain: peaceful); {@code atStepEnd} = the running order stands between two of its steps (step 3: meals go there).
 *
 * <p>Pure (JUnit: JudgeScenariosTest). Loader notes: none (the game side fills it from LocalPlayer's FoodData and
 * health in a later step).
 */
public record JudgeFacts(long ms, int food, float saturation, float health, int foodCarried, double workLeftS,
                         boolean night, boolean surface, boolean threat, double drainPerS, boolean atStepEnd) {}
