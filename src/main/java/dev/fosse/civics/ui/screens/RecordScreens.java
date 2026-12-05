package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.notify.RecordEntry;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The public record: laws, election results and admin overrides, newest first, as paged text; with the economy
 * module also the Treasury and the Treasury ledger ({@link TreasuryScreens}).
 */
public final class RecordScreens {
    /** Entries read per record type. */
    static final int SHOWN = 100;

    private RecordScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        String laws = ctx.plain("screen.record.laws");
        String elections = ctx.plain("screen.record.elections");
        String admin = ctx.plain("screen.record.admin");
        List<Button> b = new ArrayList<>(List.of(
            Button.of(laws, Material.BOOK, () -> ctx.open(p, text(ctx, p, RecordType.LAW, laws))),
            Button.of(elections, Material.PAPER, () -> ctx.open(p, text(ctx, p, RecordType.ELECTION, elections))),
            Button.of(admin, Material.COMMAND_BLOCK, () -> ctx.open(p, text(ctx, p, RecordType.ADMIN, admin)))));
        if (ctx.economy()) {
            b.add(Button.of(ctx.plain("screen.treasury.title"), Material.GOLD_BLOCK,
                () -> ctx.open(p, TreasuryScreens.treasury(ctx, p))));
            b.add(Button.of(ctx.plain("screen.treasury.ledger"), Material.WRITABLE_BOOK,
                () -> ctx.open(p, TreasuryScreens.ledger(ctx, p))));
        }
        return new ListScreen(ctx.plain("screen.record.title"), ctx.plain("screen.record.body"), b,
            () -> MainMenu.open(ctx, p));
    }

    public static TextScreen text(Ctx ctx, Player p, RecordType type, String title) {
        List<String> entries = ctx.notifier().records(type, SHOWN, 0).stream().map(e -> entry(ctx, e)).toList();
        return new TextScreen(title, ctx.pages(entries, ctx.plain("screen.record.empty")),
            () -> ctx.open(p, screen(ctx, p)));
    }

    /** {@code date: message}, the stored message rendered with names resolved and its formatting removed. */
    static String entry(Ctx ctx, RecordEntry e) {
        return ctx.plain("screen.entry", ctx.when(e.at()), UiText.strip(ctx.plain(e.key(), e.args())));
    }
}
