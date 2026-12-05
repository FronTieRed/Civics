package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.election.ElectionView;
import dev.fosse.civics.core.time.Durations;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Become a citizen or leave (confirmed), and a status page. */
public final class CitizenshipScreens {
    private CitizenshipScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        boolean citizen = ctx.citizenship().isCitizen(me);
        Button first = citizen
            ? Button.of(ctx.plain("screen.citizenship.leave"), Material.IRON_DOOR,
                () -> ctx.open(p, leaveConfirm(ctx, p)))
            : Button.of(ctx.plain("screen.citizenship.join"), Material.EMERALD,
                () -> ctx.act(p, () -> ctx.citizenship().join(me), () -> screen(ctx, p)));
        Button status = Button.of(ctx.plain("screen.citizenship.status"), Material.PAPER,
            () -> ctx.open(p, status(ctx, p)));
        String body = citizen ? ctx.plain("screen.main.citizen") : ctx.plain("screen.citizenship.join-body");
        return new ListScreen(ctx.plain("screen.citizenship.title"), body, List.of(first, status),
            () -> MainMenu.open(ctx, p));
    }

    public static ConfirmScreen leaveConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.citizenship.leave"),
            ctx.plain("screen.citizenship.leave-confirm", Durations.format(ctx.settings().get().rejoinCooldown())),
            () -> ctx.act(p, () -> ctx.citizenship().leave(me), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static TextScreen status(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        List<String> lines = new ArrayList<>();
        boolean citizen = ctx.citizenship().isCitizen(me);
        lines.add(citizen ? ctx.plain("screen.status.citizen") : ctx.plain("screen.status.not-citizen"));
        if (citizen && ctx.citizenship().isAlt(me)) {
            lines.add(ctx.plain("screen.status.alt"));
        }
        ctx.offices().officeOf(me).ifPresentOrElse(
            o -> lines.add(ctx.plain("screen.status.office", ctx.officeName(o))),
            () -> lines.add(ctx.plain("screen.status.no-office")));
        ElectionView v = ctx.elections().view();
        if (v.candidates().stream().anyMatch(c -> c.uuid().equals(me))) {
            lines.add(ctx.plain("screen.status.candidate"));
        }
        if (v.phase().isVoting()) {
            lines.add(ctx.elections().hasVoted(me) ? ctx.plain("screen.status.voted")
                : ctx.plain("screen.status.not-voted"));
        }
        return new TextScreen(ctx.plain("screen.citizenship.status"),
            ctx.pages(List.of(String.join("\n", lines)), ""), () -> ctx.open(p, screen(ctx, p)));
    }
}
