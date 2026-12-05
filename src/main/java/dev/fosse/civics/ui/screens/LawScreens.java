package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.law.Law;
import dev.fosse.civics.core.law.LawBookPages;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** The law book: one button per law in force or pending, each opening the law's text. */
public final class LawScreens {
    private LawScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        List<Law> shown = current(ctx);
        List<Button> b = new ArrayList<>();
        for (Law law : shown) {
            b.add(Button.of(label(ctx, law), Material.BOOK, () -> ctx.open(p, text(ctx, p, law))));
        }
        String body = shown.isEmpty() ? ctx.plain("screen.laws.empty")
            : ctx.plain("screen.laws.body", String.valueOf(shown.size()));
        return new ListScreen(ctx.plain("screen.laws.title"), body, b, () -> MainMenu.open(ctx, p));
    }

    /** Laws not repealed, by number. */
    public static List<Law> current(Ctx ctx) {
        return ctx.laws().all().stream().filter(l -> l.repealedAt() == null).toList();
    }

    /** {@code #n title}, with a pending mark during the notice period. */
    public static String label(Ctx ctx, Law law) {
        String n = String.valueOf(law.number());
        return law.status(ctx.clock().instant()) == Law.Status.PENDING
            ? ctx.plain("screen.laws.entry-pending", n, law.title())
            : ctx.plain("screen.laws.entry", n, law.title());
    }

    public static TextScreen text(Ctx ctx, Player p, Law law) {
        Instant now = ctx.clock().instant();
        List<String> rendered = LawBookPages.render(List.of(law), now, key -> UiText.strip(ctx.plain(key, List.of())));
        // Page 1 is the book's index; a single law starts on page 2. Player text never carries colour codes.
        List<String> pages = new ArrayList<>();
        for (String page : rendered.subList(Math.min(1, rendered.size()), rendered.size())) {
            pages.add(page.replace("§", ""));
        }
        if (pages.isEmpty()) {
            pages.add(law.text().replace("§", ""));
        }
        return new TextScreen(label(ctx, law), pages, () -> ctx.open(p, screen(ctx, p)));
    }
}
