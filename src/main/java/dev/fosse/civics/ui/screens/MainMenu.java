package dev.fosse.civics.ui.screens;

import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.UiText;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The root menu. Same list for everyone; Government and Admin are greyed with a reason when not allowed. With the
 * economy module, "Bank & money" follows "Law book" (E§9).
 */
public final class MainMenu {
    private MainMenu() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        List<Button> b = new ArrayList<>();
        b.add(Button.of(ctx.plain("screen.main.citizenship"), Material.NAME_TAG,
            () -> ctx.open(p, CitizenshipScreens.screen(ctx, p))));
        b.add(Button.of(ctx.plain("screen.main.elections"), Material.BELL,
            () -> ctx.open(p, ElectionScreens.screen(ctx, p))));
        b.add(Button.of(ctx.plain("screen.main.laws"), Material.WRITABLE_BOOK,
            () -> ctx.open(p, LawScreens.screen(ctx, p))));
        if (ctx.economy()) {
            b.add(Button.of(ctx.plain("screen.main.bank"), Material.GOLD_INGOT, () -> BankScreens.open(ctx, p)));
        }
        String gov = ctx.plain("screen.main.government");
        // With the economy, Police open Government too: its Debtors list is theirs as well (E§2.5).
        b.add(ctx.isLeader(p) || ctx.economy() && ctx.isPolice(p)
            ? Button.of(gov, Material.GOLDEN_HELMET, () -> ctx.open(p, GovernmentScreens.screen(ctx, p)))
            : Button.disabled(gov, Material.GOLDEN_HELMET,
                ctx.plain("screen.reason.leader-only", ctx.settings().get().leaderTitle())));
        b.add(Button.of(ctx.plain("screen.main.record"), Material.BOOKSHELF,
            () -> ctx.open(p, RecordScreens.screen(ctx, p))));
        int unread = ctx.notifier().unread(me).size();
        b.add(Button.of(ctx.plain("screen.main.inbox", String.valueOf(unread)), Material.CHEST,
            () -> InboxScreens.open(ctx, p)));
        String admin = ctx.plain("screen.main.admin");
        b.add(Ctx.isAdmin(p)
            ? Button.of(admin, Material.COMMAND_BLOCK, () -> ctx.open(p, AdminScreens.screen(ctx, p)))
            : Button.disabled(admin, Material.COMMAND_BLOCK, ctx.plain("screen.reason.admin-only")));

        String status = UiText.strip(ctx.citizenship().isCitizen(me)
            ? ctx.plain("screen.main.citizen") : ctx.plain("screen.main.not-citizen"));
        String leader = ctx.offices().leader().map(UUID::toString)
            .orElseGet(() -> UiText.strip(ctx.plain("screen.main.no-leader")));
        String body = ctx.plain("screen.main.body", status, ctx.settings().get().leaderTitle(), leader);
        return new ListScreen(ctx.plain("screen.main.title"), body, b, null);
    }

    public static void open(Ctx ctx, Player p) {
        ctx.open(p, screen(ctx, p));
    }
}
