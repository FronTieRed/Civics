package dev.fosse.civics.core.law;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LawBookPagesTest {
    static final Instant now = Instant.parse("2026-01-05T00:00:00Z");

    static Law law(int n, String title, String text) {
        return new Law(n, title, text, 0, 0, new UUID(0, 1), now.minusSeconds(200000), now.minusSeconds(100000), null);
    }

    static Law pending(int n, String title, String text) {
        return new Law(n, title, text, 0, 0, new UUID(0, 1), now, now.plusSeconds(86400), null);
    }

    static Law repealed(int n, String title, String text) {
        return new Law(n, title, text, 0, 0, new UUID(0, 1), now.minusSeconds(200000), now.minusSeconds(100000), now);
    }

    @Test void pagesSplitAtWordsAndStayWithin240() {
        List<String> pages = LawBookPages.render(List.of(law(1, "T", "word ".repeat(300))), now, k -> k);
        assertTrue(pages.size() > 2);
        assertTrue(pages.stream().allMatch(p -> p.length() <= 240));
        assertFalse(pages.get(1).endsWith("wor"));
        for (String p : pages.subList(1, pages.size())) {
            assertTrue(p.endsWith("word"), p);
        }
    }

    @Test void overlongWordIsHardSplit() {
        List<String> pages = LawBookPages.render(List.of(law(1, "T", "y".repeat(600))), now, k -> k);
        assertTrue(pages.stream().allMatch(p -> p.length() <= 240));
        String joined = String.join("", pages.subList(1, pages.size()));
        assertEquals(600, joined.chars().filter(ch -> ch == 'y').count());
    }

    @Test void newlinesInTextAreKept() {
        List<String> pages = LawBookPages.render(List.of(law(1, "T", "one\ntwo\n\nthree")), now, k -> k);
        assertEquals(2, pages.size());
        assertTrue(pages.get(1).contains("one\ntwo\n\nthree"), pages.get(1));
    }

    @Test void eachLawStartsOnANewPage() {
        List<String> pages = LawBookPages.render(
            List.of(law(1, "First", "aaa"), law(2, "Second", "bbb")), now, k -> k);
        assertEquals(3, pages.size());
        assertTrue(pages.get(1).contains("First") && pages.get(1).contains("aaa") && !pages.get(1).contains("bbb"));
        assertTrue(pages.get(2).contains("Second") && pages.get(2).contains("bbb"));
        assertTrue(pages.get(0).contains("#1 First") && pages.get(0).contains("#2 Second"));
        assertTrue(pages.get(0).startsWith("lawbook.index"));
    }

    @Test void hundredPageCapEndsWithContinuedNotice() {
        List<Law> many = new ArrayList<>();
        for (int i = 1; i <= 150; i++) {
            many.add(law(i, "Law " + i, "text " + i));
        }
        List<String> pages = LawBookPages.render(many, now, k -> k);
        assertEquals(100, pages.size());
        assertEquals("lawbook.continued", pages.get(99));
        assertTrue(pages.stream().allMatch(p -> p.length() <= 240));
        assertTrue(pages.get(0).endsWith("…"));
    }

    @Test void exactlyHundredPagesIsNotTruncated() {
        List<Law> laws = new ArrayList<>();
        for (int i = 1; i <= 99; i++) {
            laws.add(law(i, "L", "t"));
        }
        List<String> pages = LawBookPages.render(laws, now, k -> k);
        assertEquals(100, pages.size());
        assertNotEquals("lawbook.continued", pages.get(99));
    }

    @Test void repealedLawsAreOmittedPendingAreMarked() {
        List<String> pages = LawBookPages.render(
            List.of(repealed(1, "Gone", "old"), law(2, "Live", "now"), pending(3, "Soon", "later")), now, k -> k);
        assertEquals(3, pages.size());
        String all = String.join("|", pages);
        assertFalse(all.contains("Gone"));
        assertFalse(all.contains("old"));
        assertTrue(pages.get(0).contains("#2 Live"));
        assertFalse(pages.get(0).contains("#2 Live (lawbook.pending)"));
        assertTrue(pages.get(0).contains("#3 Soon (lawbook.pending)"));
        assertTrue(pages.get(2).contains("lawbook.pending"));
        assertFalse(pages.get(1).contains("lawbook.pending"));
    }

    @Test void emptyBookHasOnePage() {
        assertEquals(1, LawBookPages.render(List.of(), now, k -> k).size());
    }

    @Test void onlyRepealedLawsGivesOnlyIndex() {
        assertEquals(1, LawBookPages.render(List.of(repealed(1, "Gone", "old")), now, k -> k).size());
    }

    @Test void markupInTextIsLiteral() {
        List<String> pages = LawBookPages.render(List.of(law(1, "<red>T§c", "<bold>x\n§l")), now, k -> k);
        assertTrue(pages.get(1).contains("<red>T§c"));
        assertTrue(pages.get(1).contains("<bold>x\n§l"));
    }
}
