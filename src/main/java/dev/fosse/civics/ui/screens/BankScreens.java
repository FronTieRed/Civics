package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.bank.BankService.Quote;
import dev.fosse.civics.core.bank.InventoryPort;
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
import java.util.logging.Level;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Bank & money (E§9): Balance · Deposit · Withdraw · Pay · My debt. Deposit and Withdraw need a bank block nearby
 * and are greyed with the reason elsewhere, so both editions see the same list; every button is greyed while the
 * player has an unfinished bank action. Every money movement ends in a Confirm, and the bank re-checks the
 * inventory and balance at that moment, not as the menu showed them. Balances and debt shown are the viewer's own.
 */
public final class BankScreens {
    private BankScreens() {}

    /** The bank screen, or the main menu when the economy module is off. */
    public static ListScreen screen(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        Money m = ctx.money();
        UUID me = p.getUniqueId();
        boolean pending = m.bank().hasPending(me);
        String pendingReason = ctx.plain("bank.recovery-pending");
        boolean near = m.nearBank().test(p);
        long balance = balance(ctx, me);
        List<Button> b = new ArrayList<>();

        b.add(pending ? Button.disabled(ctx.plain("screen.bank.balance"), Material.GOLD_NUGGET, pendingReason)
            : Button.of(ctx.plain("screen.bank.balance"), Material.GOLD_NUGGET, () -> {
                if (ctx.economy()) {
                    ctx.tell(p, "screen.bank.balance-line", ctx.amount(balance(ctx, me)));
                }
                ctx.open(p, screen(ctx, p));
            }));

        String deposit = ctx.plain("screen.bank.deposit");
        String withdraw = ctx.plain("screen.bank.withdraw");
        if (pending) {
            b.add(Button.disabled(deposit, Material.DIAMOND, pendingReason));
            b.add(Button.disabled(withdraw, Material.DIAMOND_ORE, pendingReason));
        } else if (!near) {
            b.add(Button.disabled(deposit, Material.DIAMOND, ctx.plain("bank.go-to-bank")));
            b.add(Button.disabled(withdraw, Material.DIAMOND_ORE, ctx.plain("bank.go-to-bank")));
        } else {
            b.add(Button.of(deposit, Material.DIAMOND, () -> depositInput(ctx, p)));
            b.add(Button.of(withdraw, Material.DIAMOND_ORE, () -> withdrawInput(ctx, p)));
        }

        String pay = ctx.plain("screen.bank.pay");
        if (pending) {
            b.add(Button.disabled(pay, Material.EMERALD, pendingReason));
        } else if (balance <= 0) {
            b.add(Button.disabled(pay, Material.EMERALD, ctx.plain("screen.reason.no-money")));
        } else {
            b.add(Button.of(pay, Material.EMERALD, () -> ctx.open(p, payPicker(ctx, p))));
        }

        String debt = ctx.plain("screen.bank.debt");
        b.add(pending ? Button.disabled(debt, Material.PAPER, pendingReason)
            : Button.of(debt, Material.PAPER, () -> ctx.open(p, debtScreen(ctx, p))));

        String body = pending ? pendingReason : ctx.plain("screen.bank.body", ctx.amount(balance));
        return new ListScreen(ctx.plain("screen.bank.title"), body, b, () -> MainMenu.open(ctx, p));
    }

    public static void open(Ctx ctx, Player p) {
        ctx.open(p, screen(ctx, p));
    }

    private static long balance(Ctx ctx, UUID player) {
        return ctx.money().ledger().balance(Ledger.account(player));
    }

    /** At most what an int field can hold. */
    static int cap(long max) {
        return (int) Math.min(Integer.MAX_VALUE, max);
    }

    // ---------------------------------------------------------------- deposit and withdraw

    /** Back to the bank screen with a reason unless the economy is on, nothing is pending and a bank is near. */
    private static boolean atBank(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return false;
        }
        Money m = ctx.money();
        if (m.bank().hasPending(p.getUniqueId())) {
            ctx.tell(p, "bank.recovery-pending");
        } else if (!m.nearBank().test(p)) {
            ctx.tell(p, "bank.go-to-bank");
        } else {
            return true;
        }
        open(ctx, p);
        return false;
    }

    public static void depositInput(Ctx ctx, Player p) {
        if (!atBank(ctx, p)) {
            return;
        }
        int held = ctx.money().inventory().apply(p).plainDiamonds();
        if (held < 1) {
            ctx.tell(p, "bank.no-diamonds");
            open(ctx, p);
            return;
        }
        Field amount = new Field.NumberField(ctx.plain("screen.bank.diamonds"), 1, held, 1, 1, true);
        ctx.open(p, new InputScreen(ctx.plain("screen.bank.deposit"), List.of(amount),
            v -> ctx.open(p, depositConfirm(ctx, p, (Integer) v.get(0))), () -> open(ctx, p)));
    }

    public static Screen depositConfirm(Ctx ctx, Player p, int diamonds) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        long units = Math.multiplyExact(diamonds, ctx.money().bank().rate());
        return ctx.confirm(ctx.plain("screen.bank.deposit"),
            ctx.plain("screen.bank.deposit-confirm", String.valueOf(diamonds), ctx.amount(units)),
            () -> bankAction(ctx, p, (m, inv) -> m.bank().deposit(p.getUniqueId(), inv, diamonds)),
            () -> open(ctx, p));
    }

    public static void withdrawInput(Ctx ctx, Player p) {
        if (!atBank(ctx, p)) {
            return;
        }
        Money m = ctx.money();
        InventoryPort inv = m.inventory().apply(p);
        int room = inv.roomForDiamonds();
        int max = maxWithdraw(m, balance(ctx, p.getUniqueId()), room);
        if (max < 1) {
            ctx.tell(p, room < 1 ? "bank.inventory-full" : "bank.insufficient");
            open(ctx, p);
            return;
        }
        Field amount = new Field.NumberField(ctx.plain("screen.bank.diamonds"), 1, max, 1, 1, true);
        ctx.open(p, new InputScreen(ctx.plain("screen.bank.withdraw"), List.of(amount),
            v -> ctx.open(p, withdrawConfirm(ctx, p, (Integer) v.get(0))), () -> open(ctx, p)));
    }

    /** The most diamonds the balance pays for (units plus fee) and the inventory holds. */
    static int maxWithdraw(Money m, long balance, int room) {
        long rate = m.bank().rate();
        int lo = 0;
        int hi = cap(Math.min(room, balance / rate));
        while (lo < hi) { // the total cost grows with the count: find the largest affordable count
            int mid = (int) (((long) lo + hi + 1) / 2);
            if (m.bank().quoteWithdraw(mid).total() <= balance) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        return lo;
    }

    /**
     * Shows the diamonds, the units, the fee and the total of the period in force now. At Yes the quote is taken
     * again: if the fee (or rate) changed meanwhile, nothing is withdrawn and the Confirm re-opens with the new
     * figures, so the player never pays a fee they were not shown (E§4.4).
     */
    public static Screen withdrawConfirm(Ctx ctx, Player p, int diamonds) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        Quote q = ctx.money().bank().quoteWithdraw(diamonds);
        return ctx.confirm(ctx.plain("screen.bank.withdraw"),
            ctx.plain("screen.bank.withdraw-confirm", String.valueOf(diamonds), ctx.amount(q.units()),
                ctx.amount(q.fee()), ctx.amount(q.total())),
            () -> {
                if (ctx.economy() && !ctx.money().bank().quoteWithdraw(diamonds).equals(q)) {
                    ctx.tell(p, "bank.fee-changed");
                    ctx.open(p, withdrawConfirm(ctx, p, diamonds));
                    return;
                }
                bankAction(ctx, p, (m, inv) -> m.bank().withdraw(p.getUniqueId(), inv, diamonds));
            },
            () -> open(ctx, p));
    }

    private interface BankCall {
        Outcome run(Money m, InventoryPort inv);
    }

    /**
     * Runs a confirmed deposit or withdrawal. The bank may throw after an in-process failure it has already settled
     * (completed or voided, and told the player): then nothing is claimed, the player is asked to check.
     */
    private static void bankAction(Ctx ctx, Player p, BankCall call) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        Money m = ctx.money();
        if (!m.nearBank().test(p)) {
            ctx.tell(p, "bank.go-to-bank");
            open(ctx, p);
            return;
        }
        Outcome outcome;
        try {
            outcome = call.run(m, m.inventory().apply(p));
        } catch (RuntimeException e) {
            p.getServer().getLogger().log(Level.WARNING, "Civics: bank action of " + p.getName() + " failed", e);
            ctx.tell(p, "bank.check-balance");
            open(ctx, p);
            return;
        }
        ctx.tell(p, outcome);
        open(ctx, p);
    }

    // ---------------------------------------------------------------- pay

    /** Everyone who has ever joined, except the payer. */
    public static ListScreen payPicker(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        List<Button> b = new ArrayList<>();
        for (UUID u : ctx.directory().all()) {
            if (u.equals(p.getUniqueId())) {
                continue;
            }
            b.add(Button.of(ctx.plain("screen.pick.player", u.toString()), Material.PLAYER_HEAD,
                () -> payInput(ctx, p, u)));
        }
        String body = b.isEmpty() ? ctx.plain("screen.pick.nobody") : ctx.plain("screen.pick.body");
        return new ListScreen(ctx.plain("screen.bank.pay"), body, b, () -> open(ctx, p));
    }

    public static void payInput(Ctx ctx, Player p, UUID target) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        long balance = balance(ctx, p.getUniqueId());
        if (balance < 1) {
            ctx.tell(p, "money.insufficient");
            open(ctx, p);
            return;
        }
        Field amount = new Field.NumberField(ctx.plain("screen.bank.amount"), 1, cap(balance), 1, 1);
        ctx.open(p, new InputScreen(ctx.plain("screen.bank.pay-title", target.toString()), List.of(amount),
            v -> ctx.open(p, payConfirm(ctx, p, target, (Integer) v.get(0))), () -> ctx.open(p, payPicker(ctx, p))));
    }

    public static ConfirmScreen payConfirm(Ctx ctx, Player p, UUID target, int amount) {
        return ctx.confirm(ctx.plain("screen.bank.pay"),
            ctx.plain("screen.bank.pay-confirm", ctx.amount(amount), target.toString()),
            () -> moneyAction(ctx, p, () -> ctx.money().payments().pay(p.getUniqueId(), target, amount)),
            () -> ctx.open(p, payPicker(ctx, p)));
    }

    /**
     * Runs a confirmed money action if the economy is still on and no bank action is pending (as the greyed
     * buttons say), tells the outcome and re-opens the bank.
     */
    private static void moneyAction(Ctx ctx, Player p, Supplier<Outcome> call) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        if (ctx.money().bank().hasPending(p.getUniqueId())) {
            ctx.tell(p, "bank.recovery-pending");
            open(ctx, p);
            return;
        }
        ctx.act(p, call, () -> screen(ctx, p));
    }

    // ---------------------------------------------------------------- debt

    /** The viewer's own debt only. */
    public static ListScreen debtScreen(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        UUID me = p.getUniqueId();
        long owed = ctx.money().debts().owed(me);
        long balance = balance(ctx, me);
        String repay = ctx.plain("screen.bank.repay");
        Button button;
        if (owed <= 0) {
            button = Button.disabled(repay, Material.EMERALD, ctx.plain("screen.reason.no-debt"));
        } else if (balance <= 0) {
            button = Button.disabled(repay, Material.EMERALD, ctx.plain("screen.reason.no-money"));
        } else {
            button = Button.of(repay, Material.EMERALD, () -> repayInput(ctx, p));
        }
        String body = owed > 0 ? ctx.plain("screen.bank.debt-body", ctx.amount(owed))
            : ctx.plain("screen.bank.no-debt-body");
        return new ListScreen(ctx.plain("screen.bank.debt"), body, List.of(button), () -> open(ctx, p));
    }

    public static void repayInput(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        UUID me = p.getUniqueId();
        long max = Math.min(ctx.money().debts().owed(me), balance(ctx, me));
        if (max < 1) {
            ctx.open(p, debtScreen(ctx, p));
            return;
        }
        Field amount = new Field.NumberField(ctx.plain("screen.bank.amount"), 1, cap(max), 1, 1);
        ctx.open(p, new InputScreen(ctx.plain("screen.bank.repay"), List.of(amount),
            v -> ctx.open(p, repayConfirm(ctx, p, (Integer) v.get(0))), () -> ctx.open(p, debtScreen(ctx, p))));
    }

    public static ConfirmScreen repayConfirm(Ctx ctx, Player p, int amount) {
        return ctx.confirm(ctx.plain("screen.bank.repay"),
            ctx.plain("screen.bank.repay-confirm", ctx.amount(amount)),
            () -> moneyAction(ctx, p, () -> ctx.money().debts().repay(p.getUniqueId(), amount)),
            () -> ctx.open(p, debtScreen(ctx, p)));
    }
}
