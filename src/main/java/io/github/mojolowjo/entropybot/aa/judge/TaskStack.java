package io.github.mojolowjo.entropybot.aa.judge;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Judgment step 2 (m0j 2026-12-05, plans/judgment.md): the task stack. The owner's orders sit at the bottom in the
 * order given (question 2: run them in order; a new order waits its turn); helper jobs (eat, heal, get a tool: step 3
 * on) sit on top of the order they serve. Only the top runs. Nothing scores, nothing competes with the order: the
 * next thing to run changes only when the running one ends, is cancelled, or cannot run now (parked, cooling), and
 * then the next order in line is tried. With no order the bot stands idle (decided 2026-11-28).
 *
 * <p>The ids are the brain's desire ids (an order is {@code goal.<item>} today); the stack keeps only ids and order,
 * the desires and their nodes stay where they are (Brain). m0j 2026-12-16: the stack is the one picker (the switch
 * {@code judge.stack} and the old scored picking are gone).
 *
 * <p>Pure (JUnit: TaskStackTest, JudgeScenariosTest). Loader notes: none.
 */
public final class TaskStack {
    private final List<String> orders = new ArrayList<>();
    /** Step 3: the helper on top of the orders (one at a time for now: eat or get food), its reason, or null. */
    private String helper, helperWhy;

    /** A helper goes on top (it runs before the next order step); replaces one already there. */
    public void push(String id, String why) {
        helper = id;
        helperWhy = why;
    }

    /** The helper is done (or could not be done): the order under it runs again. */
    public void pop() {
        helper = null;
        helperWhy = null;
    }

    /** The helper on top, or null. */
    public String helper() { return helper; }

    /** The owner gives an order: it joins the end of the line; one already in line keeps its place (a re-given order). */
    public void order(String id) {
        if (id != null && !orders.contains(id)) orders.add(id);
    }

    /** The order leaves the line (met, cancelled, replaced); false when it was not in line. */
    public boolean remove(String id) { return orders.remove(id); }

    /** The orders in line, first given first. */
    public List<String> orders() { return List.copyOf(orders); }

    /**
     * What may run, in the order to try it: the orders in line that can run now ({@code runnable}), first given first.
     * An order that cannot run now (parked: no source yet; cooling after a failure) is passed over, not dropped: it is
     * tried again on the next pick.
     */
    public List<String> tryOrder(Predicate<String> runnable) {
        List<String> out = new ArrayList<>();
        for (String id : orders) if (runnable.test(id)) out.add(id);
        return out;
    }

    /** The stack for aa why: "stack: goal.iron (running) > goal.coal (waits)", or "stack: empty (idle)". */
    public String text(String running, Predicate<String> runnable) {
        StringBuilder b = new StringBuilder("stack: ");
        if (helper != null) {
            b.append(helper).append(helper.equals(running) ? " (running" : " (next").append(": ").append(helperWhy).append(")");
            if (orders.isEmpty()) return b.toString();
            b.append(" > ");
        } else if (orders.isEmpty()) return "stack: no order (idle)";
        for (int i = 0; i < orders.size(); i++) {
            String id = orders.get(i);
            if (i > 0) b.append(" > ");
            b.append(id).append(id.equals(running) ? " (running)" : runnable.test(id) ? " (waits its turn)" : " (cannot run now)");
        }
        return b.toString();
    }
}
