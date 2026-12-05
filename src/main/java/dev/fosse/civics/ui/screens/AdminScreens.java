package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.bank.JournalEntry;
import dev.fosse.civics.core.election.ElectionPhase;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Screen;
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

/**
 * Admin tools (needs {@code civics.admin}): locations, first election, alt flag, pause / resume; with the economy
 * module also bank blocks, balance adjustment and disputed bank actions (E§8).
 */
public final class AdminScreens {
    /** How far away the block an admin looks at may be. */
    static final int REACH = 5;
    /** Longest reason for a balance adjustment; it is shown in the public record. */
    static final int ADJUST_REASON_MAX = 100;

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

        if (ctx.economy()) {
            b.add(gate(admin, noPerm, Button.of(ctx.plain("screen.admin.bank"), Material.GOLD_BLOCK,
                () -> ctx.open(p, bankScreen(ctx, p)))));
            b.add(gate(admin, noPerm, Button.of(ctx.plain("screen.admin.adjust"), Material.GOLD_INGOT,
                () -> ctx.open(p, adjustTargets(ctx, p)))));
            String disputed = ctx.plain("screen.admin.disputed");
            if (admin && ctx.money().bank().disputed().isEmpty()) {
                b.add(Button.disabled(disputed, Material.CAULDRON, ctx.plain("screen.reason.no-disputes")));
            } else {
                b.add(gate(admin, noPerm, Button.of(disputed, Material.CAULDRON,
                    () -> ctx.open(p, disputedList(ctx, p)))));
            }
        }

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

    // ---------------------------------------------------------------- bank blocks (E§4.1)

    /** Set or unset the block the admin looks at. */
    public static ListScreen bankScreen(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        List<Button> b = List.of(
            Button.of(ctx.plain("screen.admin.bank-set"), Material.GOLD_BLOCK, () -> setBank(ctx, p, true)),
            Button.of(ctx.plain("screen.admin.bank-unset"), Material.BARRIER, () -> setBank(ctx, p, false)));
        return new ListScreen(ctx.plain("screen.admin.bank"), ctx.plain("screen.admin.bank-body", String.valueOf(REACH)),
            b, () -> ctx.open(p, screen(ctx, p)));
    }

    /** Makes the block looked at a bank ({@code set}) or stops it being one; tells the admin either way. */
    public static void setBank(Ctx ctx, Player p, boolean set) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        if (!Ctx.isAdmin(p)) {
            ctx.tell(p, "screen.reason.admin-only");
            MainMenu.open(ctx, p);
            return;
        }
        Block block = p.getTargetBlockExact(REACH);
        if (block == null) {
            ctx.tell(p, "screen.admin.no-block", String.valueOf(REACH));
        } else {
            String[] at = {block.getWorld().getName(), String.valueOf(block.getX()), String.valueOf(block.getY()),
                String.valueOf(block.getZ())};
            if (set) {
                ctx.tell(p, ctx.money().banks().add(block) ? "admin.bank-set" : "admin.bank-already", at);
            } else {
                ctx.tell(p, ctx.money().banks().remove(block) ? "admin.bank-unset" : "admin.bank-not-bank", at);
            }
        }
        ctx.open(p, bankScreen(ctx, p));
    }

    // ---------------------------------------------------------------- exchange rate (E§2.4)

    /** {@code /civics admin rate <new>}: only possible while every balance is zero (the service re-checks). */
    public static ConfirmScreen rateConfirm(Ctx ctx, Player p, long rate) {
        String now = String.valueOf(ctx.economy() ? ctx.money().bank().rate() : 0);
        return ctx.confirm(ctx.plain("screen.admin.rate"),
            ctx.plain("screen.admin.rate-confirm", String.valueOf(rate), now),
            () -> moneyGuarded(ctx, p, () -> ctx.money().admin().changeRate(p.getUniqueId(), rate)),
            () -> ctx.open(p, screen(ctx, p)));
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

    // ---------------------------------------------------------------- money (E§8)

    /** As {@link #guarded}, and only while the economy module is on. */
    private static void moneyGuarded(Ctx ctx, Player p, Supplier<Outcome> call) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        guarded(ctx, p, call);
    }

    /** The Treasury first, then every known player. */
    public static ListScreen adjustTargets(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        List<Button> b = new ArrayList<>();
        b.add(Button.of(ctx.plain("screen.admin.adjust-treasury"), Material.GOLD_BLOCK,
            () -> ctx.open(p, adjustInput(ctx, p, Ledger.TREASURY))));
        for (UUID u : ctx.directory().all()) {
            b.add(Button.of(ctx.plain("screen.pick.player", u.toString()), Material.PLAYER_HEAD,
                () -> ctx.open(p, adjustInput(ctx, p, Ledger.account(u)))));
        }
        return new ListScreen(ctx.plain("screen.admin.adjust"), ctx.plain("screen.admin.adjust-body"), b,
            () -> ctx.open(p, screen(ctx, p)));
    }

    /** "Treasury" or the player's UUID string (rendered as the name). */
    private static String accountName(Ctx ctx, String account) {
        return Ledger.TREASURY.equals(account) ? ctx.plain("screen.admin.adjust-treasury") : account;
    }

    /** Add or remove, the amount and the reason. The title shows the current balance (admins may read it, E§3). */
    public static Screen adjustInput(Ctx ctx, Player p, String account) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        long balance = ctx.money().ledger().balance(account);
        List<Field> fields = List.of(
            new Field.ChoiceField(ctx.plain("screen.admin.adjust-direction"),
                List.of(ctx.plain("screen.admin.adjust-add"), ctx.plain("screen.admin.adjust-remove")), 0),
            new Field.NumberField(ctx.plain("screen.bank.amount"), 1, Integer.MAX_VALUE, 1, 1),
            new Field.TextField(ctx.plain("screen.admin.adjust-reason"), ctx.plain("screen.admin.adjust-reason-hint"),
                ADJUST_REASON_MAX, false));
        return new InputScreen(ctx.plain("screen.admin.adjust-title", accountName(ctx, account), ctx.amount(balance)),
            fields, v -> {
                long amount = (Integer) v.get(1);
                long delta = (Integer) v.get(0) == 0 ? amount : -amount;
                ctx.open(p, adjustConfirm(ctx, p, account, delta, (String) v.get(2)));
            }, () -> ctx.open(p, adjustTargets(ctx, p)));
    }

    public static ConfirmScreen adjustConfirm(Ctx ctx, Player p, String account, long delta, String reason) {
        String body = ctx.plain(delta > 0 ? "screen.admin.adjust-confirm-add" : "screen.admin.adjust-confirm-remove",
            ctx.amount(Math.abs(delta)), accountName(ctx, account), reason);
        return ctx.confirm(ctx.plain("screen.admin.adjust"), body,
            () -> moneyGuarded(ctx, p, () -> ctx.money().admin().adjust(p.getUniqueId(), account, delta, reason)),
            () -> ctx.open(p, adjustTargets(ctx, p)));
    }

    /** DISPUTED bank actions, oldest first (E§4.3). */
    public static ListScreen disputedList(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        List<Button> b = new ArrayList<>();
        for (JournalEntry e : ctx.money().bank().disputed()) {
            b.add(Button.of(ctx.plain("screen.admin.disputed-entry", String.valueOf(e.id()), e.player().toString(),
                "withdraw".equals(e.kind()) ? ctx.plain("screen.admin.kind-withdraw")
                    : ctx.plain("screen.admin.kind-deposit"), String.valueOf(e.diamonds())), Material.PAPER,
                () -> ctx.open(p, disputedChoice(ctx, p, e))));
        }
        String body = b.isEmpty() ? ctx.plain("screen.admin.disputed-none") : ctx.plain("screen.admin.disputed-body");
        return new ListScreen(ctx.plain("screen.admin.disputed"), body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static ListScreen disputedChoice(Ctx ctx, Player p, JournalEntry e) {
        List<Button> b = List.of(
            Button.of(ctx.plain("screen.admin.complete"), Material.LIME_DYE,
                () -> ctx.open(p, resolveConfirm(ctx, p, e, true))),
            Button.of(ctx.plain("screen.admin.void"), Material.RED_DYE,
                () -> ctx.open(p, resolveConfirm(ctx, p, e, false))));
        return new ListScreen(ctx.plain("screen.admin.disputed"), ctx.plain("screen.admin.disputed-choice",
            String.valueOf(e.id())), b, () -> ctx.open(p, disputedList(ctx, p)));
    }

    public static ConfirmScreen resolveConfirm(Ctx ctx, Player p, JournalEntry e, boolean complete) {
        String id = String.valueOf(e.id());
        String body = complete ? ctx.plain("screen.admin.complete-confirm", id, e.player().toString())
            : ctx.plain("screen.admin.void-confirm", id, e.player().toString());
        return ctx.confirm(ctx.plain("screen.admin.disputed"), body,
            () -> moneyGuarded(ctx, p, () -> ctx.money().bank().resolve(p.getUniqueId(), e.id(), complete)),
            () -> ctx.open(p, disputedChoice(ctx, p, e)));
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
