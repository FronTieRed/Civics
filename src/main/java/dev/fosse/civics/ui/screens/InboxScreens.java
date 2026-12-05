package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.notify.InboxEntry;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;

/** Unread messages kept while the player was offline. Opening the inbox marks them read. */
public final class InboxScreens {
    private InboxScreens() {}

    /** Builds the page of unread entries and marks them read (they have now been shown). */
    public static TextScreen screen(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        List<InboxEntry> unread = ctx.notifier().unread(me);
        List<String> entries = unread.stream()
            .map(e -> ctx.plain("screen.entry", ctx.when(e.createdAt()), UiText.strip(ctx.plain(e.key(), e.args()))))
            .toList();
        ctx.notifier().markRead(me);
        return new TextScreen(ctx.plain("screen.inbox.title"), ctx.pages(entries, ctx.plain("screen.inbox.empty")),
            () -> MainMenu.open(ctx, p));
    }

    public static void open(Ctx ctx, Player p) {
        ctx.open(p, screen(ctx, p));
    }
}
