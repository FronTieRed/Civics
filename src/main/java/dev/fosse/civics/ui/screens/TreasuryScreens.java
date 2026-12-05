package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.PublicLedger.Line;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.tax.TaxRates;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.time.Durations;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The government's money (E§9): the Leader's Taxes, Salaries and Grant screens and the Debtors list (Police and
 * Leader), added to Government; the public Treasury and Treasury ledger pages, added to the Public record.
 */
public final class TreasuryScreens {
    /** Longest grant reason; it is shown in the public ledger. */
    static final int GRANT_REASON_MAX = 100;
    /** Public ledger lines shown. */
    static final int LEDGER_SHOWN = 200;

    private TreasuryScreens() {}

    /** The Government buttons added by the economy: Taxes · Salaries · Grant · Debtors. */
    static List<Button> governmentButtons(Ctx ctx, Player p) {
        boolean leader = ctx.isLeader(p);
        String notLeader = ctx.plain("screen.reason.leader-only", ctx.settings().get().leaderTitle());
        List<Button> b = new ArrayList<>();
        String taxes = ctx.plain("screen.treasury.taxes");
        b.add(leader ? Button.of(taxes, Material.GOLD_INGOT, () -> ctx.open(p, taxInput(ctx, p)))
            : Button.disabled(taxes, Material.GOLD_INGOT, notLeader));
        String salaries = ctx.plain("screen.treasury.salaries");
        b.add(leader ? Button.of(salaries, Material.CLOCK, () -> ctx.open(p, salaryInput(ctx, p)))
            : Button.disabled(salaries, Material.CLOCK, notLeader));
        String grant = ctx.plain("screen.treasury.grant");
        if (!leader) {
            b.add(Button.disabled(grant, Material.EMERALD, notLeader));
        } else if (treasury(ctx) <= 0) {
            b.add(Button.disabled(grant, Material.EMERALD, ctx.plain("screen.reason.treasury-empty")));
        } else {
            b.add(Button.of(grant, Material.EMERALD, () -> ctx.open(p, grantPicker(ctx, p))));
        }
        String debtors = ctx.plain("screen.treasury.debtors");
        b.add(maySeeDebts(ctx, p) ? Button.of(debtors, Material.IRON_BARS, () -> ctx.open(p, debtors(ctx, p)))
            : Button.disabled(debtors, Material.IRON_BARS, ctx.plain("screen.reason.police-or-leader",
                ctx.settings().get().leaderTitle())));
        return b;
    }

    private static boolean maySeeDebts(Ctx ctx, Player p) {
        return ctx.isLeader(p) || ctx.isPolice(p);
    }

    private static long treasury(Ctx ctx) {
        return ctx.money().ledger().balance(Ledger.TREASURY);
    }

    /** The rates a change starts from: the pending ones if any, else those in force now. */
    private static TaxRates base(Ctx ctx) {
        TaxService tax = ctx.money().tax();
        return tax.pending().map(TaxService.Pending::rates).orElseGet(() -> tax.ratesFor(tax.currentPeriod()));
    }

    /** Runs a confirmed Leader action if the economy is still on, tells the outcome and re-opens Government. */
    private static void govAction(Ctx ctx, Player p, Supplier<Outcome> call) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        ctx.act(p, call, () -> GovernmentScreens.screen(ctx, p));
    }

    // ---------------------------------------------------------------- taxes and salaries

    /** Flat tax, wealth tax and bank fee, each bounded by its Charter cap. Percentages are in basis points. */
    public static Screen taxInput(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        Settings.Economy e = ctx.settings().get().economy();
        TaxRates now = base(ctx);
        List<Field> fields = List.of(
            new Field.NumberField(ctx.plain("screen.treasury.flat"), 0, BankScreens.cap(e.maxFlatTax()), 1,
                BankScreens.cap(now.flat())),
            new Field.NumberField(ctx.plain("screen.treasury.wealth"), 0, e.maxWealthBp(), 1, now.wealthBp()),
            new Field.NumberField(ctx.plain("screen.treasury.fee"), 0, e.maxBankFeeBp(), 1, now.feeBp()));
        return new InputScreen(ctx.plain("screen.treasury.taxes"), fields,
            v -> ctx.open(p, taxConfirm(ctx, p, (Integer) v.get(0), (Integer) v.get(1), (Integer) v.get(2))),
            () -> ctx.open(p, GovernmentScreens.screen(ctx, p)));
    }

    public static ConfirmScreen taxConfirm(Ctx ctx, Player p, int flat, int wealthBp, int feeBp) {
        return ctx.confirm(ctx.plain("screen.treasury.taxes"),
            ctx.plain("screen.treasury.taxes-confirm", ctx.amount(flat), Ctx.percent(wealthBp), Ctx.percent(feeBp),
                Durations.format(ctx.settings().get().economy().rateNotice())),
            () -> govAction(ctx, p, () -> {
                TaxRates now = base(ctx); // salaries as they are at Confirm
                return ctx.money().tax().set(p.getUniqueId(), new TaxRates(flat, wealthBp, feeBp,
                    now.salaryLeader(), now.salaryJudge(), now.salaryPolice()));
            }),
            () -> ctx.open(p, GovernmentScreens.screen(ctx, p)));
    }

    /** One salary per office (Leader, Judge, Police), each bounded by the Charter cap. */
    public static Screen salaryInput(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        int max = BankScreens.cap(ctx.settings().get().economy().maxSalary());
        TaxRates now = base(ctx);
        List<Field> fields = new ArrayList<>();
        for (Office office : List.of(Office.LEADER, Office.JUDGE, Office.POLICE)) {
            fields.add(new Field.NumberField(ctx.plain("screen.treasury.salary", ctx.officeName(office)), 0, max, 1,
                BankScreens.cap(now.salary(office))));
        }
        return new InputScreen(ctx.plain("screen.treasury.salaries"), fields,
            v -> ctx.open(p, salaryConfirm(ctx, p, (Integer) v.get(0), (Integer) v.get(1), (Integer) v.get(2))),
            () -> ctx.open(p, GovernmentScreens.screen(ctx, p)));
    }

    public static ConfirmScreen salaryConfirm(Ctx ctx, Player p, int leader, int judge, int police) {
        return ctx.confirm(ctx.plain("screen.treasury.salaries"),
            ctx.plain("screen.treasury.salaries-confirm", ctx.officeName(Office.LEADER), ctx.amount(leader),
                ctx.amount(judge), ctx.amount(police),
                Durations.format(ctx.settings().get().economy().rateNotice())),
            () -> govAction(ctx, p, () -> {
                TaxRates now = base(ctx); // taxes as they are at Confirm
                return ctx.money().tax().set(p.getUniqueId(),
                    new TaxRates(now.flat(), now.wealthBp(), now.feeBp(), leader, judge, police));
            }),
            () -> ctx.open(p, GovernmentScreens.screen(ctx, p)));
    }

    // ---------------------------------------------------------------- grant

    /** Every known player; the Leader only when the Charter allows a self-grant. */
    public static ListScreen grantPicker(Ctx ctx, Player p) {
        if (!ctx.economy()) {
            return MainMenu.screen(ctx, p);
        }
        boolean self = ctx.settings().get().economy().leaderSelfGrant();
        List<Button> b = new ArrayList<>();
        for (UUID u : ctx.directory().all()) {
            if (!self && u.equals(p.getUniqueId())) {
                continue;
            }
            b.add(Button.of(ctx.plain("screen.pick.player", u.toString()), Material.PLAYER_HEAD,
                () -> grantInput(ctx, p, u)));
        }
        String body = b.isEmpty() ? ctx.plain("screen.pick.nobody") : ctx.plain("screen.pick.body");
        return new ListScreen(ctx.plain("screen.treasury.grant"), body, b,
            () -> ctx.open(p, GovernmentScreens.screen(ctx, p)));
    }

    /** Amount (at most the treasury) and the written reason. */
    public static void grantInput(Ctx ctx, Player p, UUID target) {
        grantInput(ctx, p, target, 1);
    }

    /** As {@link #grantInput(Ctx, Player, UUID)} with the amount field starting at {@code amount} (a command's). */
    public static void grantInput(Ctx ctx, Player p, UUID target, int amount) {
        if (!ctx.economy()) {
            MainMenu.open(ctx, p);
            return;
        }
        long treasury = treasury(ctx);
        if (treasury < 1) {
            ctx.tell(p, "grant.treasury-short");
            ctx.open(p, GovernmentScreens.screen(ctx, p));
            return;
        }
        List<Field> fields = List.of(
            new Field.NumberField(ctx.plain("screen.bank.amount"), 1, BankScreens.cap(treasury), 1,
                Math.max(1, Math.min(amount, BankScreens.cap(treasury)))),
            new Field.TextField(ctx.plain("screen.treasury.grant-reason"),
                ctx.plain("screen.treasury.grant-reason-hint"), GRANT_REASON_MAX, false));
        ctx.open(p, new InputScreen(ctx.plain("screen.treasury.grant-title", target.toString()), fields,
            v -> ctx.open(p, grantConfirm(ctx, p, target, (Integer) v.get(0), (String) v.get(1))),
            () -> ctx.open(p, grantPicker(ctx, p))));
    }

    public static ConfirmScreen grantConfirm(Ctx ctx, Player p, UUID target, int amount, String reason) {
        return ctx.confirm(ctx.plain("screen.treasury.grant"),
            ctx.plain("screen.treasury.grant-confirm", ctx.amount(amount), target.toString(), reason),
            () -> govAction(ctx, p, () -> ctx.money().grants().grant(p.getUniqueId(), target, amount, reason)),
            () -> ctx.open(p, grantPicker(ctx, p)));
    }

    // ---------------------------------------------------------------- debtors

    /** Who owes what, by name. Police and the Leader only (E§2.5). */
    public static TextScreen debtors(Ctx ctx, Player p) {
        Runnable back = () -> ctx.open(p, GovernmentScreens.screen(ctx, p));
        if (!ctx.economy() || !maySeeDebts(ctx, p)) {
            return new TextScreen(ctx.plain("screen.treasury.debtors"),
                List.of(ctx.plain("screen.reason.police-or-leader", ctx.settings().get().leaderTitle())), back);
        }
        List<String> entries = new ArrayList<>();
        for (Map.Entry<UUID, Long> e : ctx.money().debts().debtors().entrySet()) {
            entries.add(ctx.plain("screen.treasury.debtor", e.getKey().toString(), ctx.amount(e.getValue())));
        }
        return new TextScreen(ctx.plain("screen.treasury.debtors"),
            ctx.pages(entries, ctx.plain("screen.treasury.no-debtors")), back);
    }

    // ---------------------------------------------------------------- public pages

    /** Treasury balance, the exchange rate, the rates in force and any pending change. Public. */
    public static TextScreen treasury(Ctx ctx, Player p) {
        Runnable back = () -> ctx.open(p, RecordScreens.screen(ctx, p));
        if (!ctx.economy()) {
            return new TextScreen(ctx.plain("screen.treasury.title"), List.of(ctx.plain("screen.record.empty")), back);
        }
        Money m = ctx.money();
        TaxService tax = m.tax();
        List<String> entries = new ArrayList<>();
        entries.add(ctx.plain("screen.treasury.balance", ctx.amount(m.publicLedger().treasuryBalance())));
        entries.add(ctx.plain("screen.treasury.rate", ctx.amount(m.bank().rate())));
        entries.add(ctx.plain("screen.treasury.rates-now", rates(ctx, tax.ratesFor(tax.currentPeriod()))));
        tax.pending().ifPresent(pending -> entries.add(ctx.plain("screen.treasury.rates-pending",
            ctx.when(pending.effectiveAt()), rates(ctx, pending.rates()))));
        return new TextScreen(ctx.plain("screen.treasury.title"), ctx.pages(entries, ""), back);
    }

    private static String rates(Ctx ctx, TaxRates r) {
        return ctx.plain("screen.treasury.rates", ctx.amount(r.flat()), Ctx.percent(r.wealthBp()),
            Ctx.percent(r.feeBp()), ctx.officeName(Office.LEADER), ctx.amount(r.salaryLeader()),
            ctx.amount(r.salaryJudge()), ctx.amount(r.salaryPolice()));
    }

    /** The public ledger, newest first: per person for government money, aggregates for the private kinds. */
    public static TextScreen ledger(Ctx ctx, Player p) {
        Runnable back = () -> ctx.open(p, RecordScreens.screen(ctx, p));
        if (!ctx.economy()) {
            return new TextScreen(ctx.plain("screen.treasury.ledger"), List.of(ctx.plain("screen.record.empty")),
                back);
        }
        List<String> entries = new ArrayList<>();
        for (Line l : ctx.money().publicLedger().lines(LEDGER_SHOWN, 0)) {
            String type = ctx.plain("screen.ledger." + l.type().toLowerCase(Locale.ROOT).replace('_', '-'));
            String reason = Objects.toString(l.reason(), "");
            entries.add(ctx.plain(l.adminOverride() ? "screen.treasury.line-admin" : "screen.treasury.line",
                ctx.when(l.at()), type, l.who(), ctx.amount(l.amount()), reason));
        }
        return new TextScreen(ctx.plain("screen.treasury.ledger"),
            ctx.pages(entries, ctx.plain("screen.record.empty")), back);
    }
}
