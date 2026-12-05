package dev.fosse.civics.core.law;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Pure pagination of the law book for the lectern. Page 1 is an index; each law starts on a new page. */
public final class LawBookPages {
    public static final int PAGE_CHARS = 240;
    public static final int MAX_PAGES = 100;
    private static final String ELLIPSIS = "…";

    private LawBookPages() {}

    public static List<String> render(List<Law> laws, Instant now, Function<String, String> text) {
        List<Law> shown = laws.stream().filter(l -> l.status(now) != Law.Status.REPEALED).toList();
        String pendingMark = text.apply("lawbook.pending");

        List<String> pages = new ArrayList<>();
        pages.add(index(shown, now, text.apply("lawbook.index"), pendingMark));
        for (Law law : shown) {
            String head = "#" + law.number() + " " + law.title()
                + (law.status(now) == Law.Status.PENDING ? " (" + pendingMark + ")" : "");
            split(head + "\n" + law.text(), pages);
        }
        if (pages.size() > MAX_PAGES) {
            List<String> cut = new ArrayList<>(pages.subList(0, MAX_PAGES - 1));
            cut.add(text.apply("lawbook.continued"));
            return cut;
        }
        return pages;
    }

    private static String index(List<Law> shown, Instant now, String header, String pendingMark) {
        StringBuilder sb = new StringBuilder(header);
        for (Law law : shown) {
            sb.append('\n').append('#').append(law.number()).append(' ').append(law.title());
            if (law.status(now) == Law.Status.PENDING) {
                sb.append(" (").append(pendingMark).append(')');
            }
        }
        if (sb.length() <= PAGE_CHARS) {
            return sb.toString();
        }
        return sb.substring(0, PAGE_CHARS - ELLIPSIS.length()) + ELLIPSIS;
    }

    /**
     * Splits text into pages of at most {@link #PAGE_CHARS} characters: greedy at whitespace, a word longer than a
     * page is hard-split, newlines inside a page are kept. Blank text gives no pages.
     */
    public static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        split(s, out);
        return out;
    }

    /** Greedy split at whitespace; a word longer than a page is hard-split. Newlines inside a page are kept. */
    private static void split(String s, List<String> out) {
        int pos = 0;
        int n = s.length();
        while (pos < n) {
            while (pos < n && Character.isWhitespace(s.charAt(pos))) {
                pos++;
            }
            if (pos >= n) {
                break;
            }
            int end;
            if (n - pos <= PAGE_CHARS) {
                end = n;
            } else if (Character.isWhitespace(s.charAt(pos + PAGE_CHARS))) {
                end = pos + PAGE_CHARS;
            } else {
                end = -1;
                for (int i = pos + PAGE_CHARS - 1; i > pos; i--) {
                    if (Character.isWhitespace(s.charAt(i))) {
                        end = i;
                        break;
                    }
                }
                if (end < 0) {
                    end = pos + PAGE_CHARS;
                }
            }
            String page = s.substring(pos, end).stripTrailing();
            if (!page.isEmpty()) {
                out.add(page);
            }
            pos = end;
        }
    }
}
