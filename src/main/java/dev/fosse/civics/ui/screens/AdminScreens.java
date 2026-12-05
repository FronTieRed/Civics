package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.election.ElectionPhase;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

/** Admin tools (needs {@code civics.admin}): locations, first election, alt flag, pause / resume. */
public final class AdminScreens {
    /** How far away the block an admin looks at may be. */
    static final int REACH = 5;

    private AdminScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        boolean admin = Ctx.isAdmin(p);
        String noPerm = ctx.plain("screen.reason.admin-only");
        List<Button> b = new ArrayList<>();

        b.add(gate(admin, noPerm, Button.of(ctx.plain("screen.admin.townhall"), Material.BELL,
            () -> setLocation(ctx, p, Kind.TOWN_HALL))));
        b.add(gate(admin, noPerm, Button.of(ctx.plain("screen.admin.lectern"), Material.LECTERN,
            () -> setLocation(ctx, p, Kind.LAW_LECTERN))));

        String first = ctx.plain("screen.admin.first-election");
        if (admin && ctx.elections().view().phase() != ElectionPhase.NONE) {
            b.add(Button.disabled(first, Material.BELL, ctx.plain("screen.reason.election-exists")));
        } else {
            b.add(gate(admin, noPerm, Button.of(first, Material.BELL, () -> ctx.open(p, openFirstConfirm(ctx, p)))));
        }

        String alt = ctx.plain("screen.admin.alt");
        if (admin && ctx.citizenship().citizens().isEmpty()) {
            b.add(Button.disabled(alt, Material.NAME_TAG, ctx.plain("screen.reason.no-citizens")));
        } else {
            b.add(gate(admin, noPerm, Button.of(alt, Material.NAME_TAG, () -> ctx.open(p, altPicker(ctx, p)))));
        }

        boolean paused = ctx.pause().paused();
        String pause = paused ? ctx.plain("screen.admin.resume") : ctx.plain("screen.admin.pause");
        b.add(gate(admin, noPerm, Button.of(pause, paused ? Material.LIME_DYE : Material.RED_DYE,
            () -> ctx.open(p, pauseConfirm(ctx, p)))));

        return new ListScreen(ctx.plain("screen.admin.title"),
            paused ? ctx.plain("screen.admin.body-paused") : ctx.plain("screen.admin.body"), b,
            () -> MainMenu.open(ctx, p));
    }

    private static Button gate(boolean allowed, String reason, Button b) {
        return allowed ? b : Button.disabled(b.label(), b.icon(), reason);
    }

    /** Runs an admin action only if the player still has the permission (it may have been revoked meanwhile). */
    private static void guarded(Ctx ctx, Player p, Supplier<Outcome> call) {
        if (!Ctx.isAdmin(p)) {
            ctx.tell(p, "screen.reason.admin-only");
            MainMenu.open(ctx, p);
            return;
        }
        ctx.act(p, call, () -> screen(ctx, p));
    }

    // ---------------------------------------------------------------- locations

    public static void setLocation(Ctx ctx, Player p, Kind kind) {
        Block block = p.getTargetBlockExact(REACH);
        if (block == null) {
            ctx.tell(p, "screen.admin.no-block", String.valueOf(REACH));
            ctx.open(p, screen(ctx, p));
            return;
        }
        if (kind == Kind.LAW_LECTERN && block.getType() != Material.LECTERN) {
            ctx.tell(p, "screen.admin.not-lectern");
            ctx.open(p, screen(ctx, p));
            return;
        }
        BlockPos pos = new BlockPos(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
        guarded(ctx, p, () -> ctx.locations().set(p.getUniqueId(), kind, pos));
    }

    // ---------------------------------------------------------------- first election

    public static ConfirmScreen openFirstConfirm(Ctx ctx, Player p) {
        return ctx.confirm(ctx.plain("screen.admin.first-election"), ctx.plain("screen.admin.first-election-confirm"),
            () -> guarded(ctx, p, () -> ctx.elections().openFirst(p.getUniqueId())),
            () -> ctx.open(p, screen(ctx, p)));
    }

    // ---------------------------------------------------------------- alt flag

    public static ListScreen altPicker(Ctx ctx, Player p) {
        List<Button> b = new ArrayList<>();
        for (UUID u : ctx.citizenship().citizens()) {
            String label = ctx.citizenship().isAlt(u) ? ctx.plain("screen.admin.alt-entry-on", u.toString())
                : ctx.plain("screen.pick.player", u.toString());
            b.add(Button.of(label, Material.PLAYER_HEAD, () -> ctx.open(p, altInput(ctx, p, u))));
        }
        String body = b.isEmpty() ? ctx.plain("screen.pick.nobody") : ctx.plain("screen.admin.alt-body");
        return new ListScreen(ctx.plain("screen.admin.alt"), body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static InputScreen altInput(Ctx ctx, Player p, UUID target) {
        Field toggle = new Field.ToggleField(ctx.plain("screen.admin.alt-toggle"), ctx.citizenship().isAlt(target));
        return new InputScreen(ctx.plain("screen.admin.alt-title", target.toString()), List.of(toggle),
            v -> ctx.open(p, altConfirm(ctx, p, target, (Boolean) v.get(0))),
            () -> ctx.open(p, altPicker(ctx, p)));
    }

    public static ConfirmScreen altConfirm(Ctx ctx, Player p, UUID target, boolean alt) {
        String body = alt ? ctx.plain("screen.admin.alt-confirm-on", target.toString())
            : ctx.plain("screen.admin.alt-confirm-off", target.toString());
        return ctx.confirm(ctx.plain("screen.admin.alt"), body,
            () -> guarded(ctx, p, () -> ctx.citizenship().setAlt(p.getUniqueId(), target, alt)),
            () -> ctx.open(p, altPicker(ctx, p)));
    }

    // ---------------------------------------------------------------- pause

    public static ConfirmScreen pauseConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        if (ctx.pause().paused()) {
            return ctx.confirm(ctx.plain("screen.admin.resume"), ctx.plain("screen.admin.resume-confirm"),
                () -> guarded(ctx, p, () -> ctx.pause().resume(me)), () -> ctx.open(p, screen(ctx, p)));
        }
        return ctx.confirm(ctx.plain("screen.admin.pause"), ctx.plain("screen.admin.pause-confirm"),
            () -> guarded(ctx, p, () -> ctx.pause().pause(me)), () -> ctx.open(p, screen(ctx, p)));
    }
}
