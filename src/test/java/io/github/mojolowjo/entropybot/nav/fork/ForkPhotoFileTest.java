package io.github.mojolowjo.entropybot.nav.fork;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Off Baritone 9h: the photo's reader: a difference is found and named, a changes line covers it and only it, a dead line fails. */
class ForkPhotoFileTest {
    static final String PHOTO = "# about\n=yes|1.0\n=no|2.0\na[b=c]\t0*2 1\n=yes|3.0\nd\t2 0\n";
    static final ForkPhoto.Names NAMES = new ForkPhoto.Names(i -> "at " + i, "may", "cost");

    static ForkPhoto.Seen compare(List<String> changes, List<String> a, List<String> d) throws Exception {
        return ForkPhoto.compare("t", NAMES, out -> {
            out.row("a[b=c]", a);
            if (d != null) out.row("d", d);
        }, ForkPhoto.changes(changes), new BufferedReader(new StringReader(PHOTO)));
    }

    static final List<String> A = List.of("yes|1.0", "yes|1.0", "no|2.0"), D = List.of("yes|3.0", "yes|1.0");

    @Test void theSameAnswersPass() throws Exception { assertEquals(new ForkPhoto.Seen(2, 5, 0), compare(List.of(), A, D)); }

    @Test void aDifferenceIsNamedAsAChangesLine() {
        AssertionError e = assertThrows(AssertionError.class, () -> compare(List.of(), List.of("yes|1.0", "yes|1.5", "no|2.0"), D));
        assertTrue(e.getMessage().contains("a[b=c] at 1 cost\t1.5\t(the fork: 1.0)"), e.getMessage());
    }

    @Test void aChangesLineCoversItsDifferenceOnly() throws Exception {
        List<String> a = List.of("yes|1.0", "yes|1.5", "no|2.0");
        assertEquals(1, compare(List.of("# why", "a[b=c] at 1 cost\t1.5\tours is cheaper on purpose"), a, D).changed());
        assertEquals(2, compare(List.of("a* cost\t*\tours is cheaper on purpose"), List.of("yes|1.4", "yes|1.5", "no|2.0"), D).changed());
        assertThrows(AssertionError.class, () -> compare(List.of("a* cost\t1.5\tr"), List.of("yes|1.4", "yes|1.5", "no|2.0"), D), "1.4 is not covered");
    }

    @Test void aDeadLineOrOneWithNoReasonFails() {
        assertTrue(assertThrows(AssertionError.class, () -> compare(List.of("d at 0 cost\t9\tr"), A, D)).getMessage().contains("take it out"));
        assertThrows(AssertionError.class, () -> ForkPhoto.changes(List.of("d at 0 cost\t9")));
        assertThrows(AssertionError.class, () -> ForkPhoto.changes(List.of("d at 0 cost\t9\t(the fork: 3.0)")), "a printed difference pasted as it is");
    }

    @Test void moreOrFewerCasesFail() {
        assertThrows(AssertionError.class, () -> compare(List.of(), A, null), "a row less");
        assertThrows(AssertionError.class, () -> compare(List.of(), A.subList(0, 2), D), "an answer less");
        assertThrows(AssertionError.class, () -> compare(List.of(), A, List.of("yes|3.0", "yes|1.0", "yes|1.0")), "an answer more");
    }
}
