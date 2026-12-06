package dev.fosse.civics.core.tax;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.money.Amounts;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Closes tax periods (E§6.3): flat tax, wealth tax, salaries, one inbox entry per payer and per salaried holder, all
 * in one transaction per period. Ledger rows written while closing carry the closed period's number.
 */
public final class PeriodCloser {
    /**
     * Most periods closed by one {@link #processDue} call. A long catch-up (a server down for months, or a shortened
     * {@code tax-period}) then spreads over several seconds of the once-a-second ticker instead of freezing one tick.
     */
    public static final int MAX_PER_CALL = 100;

    private final Database db;
    private final Supplier<Settings> settings;
    private final TaxService tax;
    private final Ledger ledger;
    private final DebtService debts;
    private final ActivityTracker activity;
    private final CitizenshipService citizenship;
    private final OfficeService offices;
    private final PauseService pause;
    private final Notifier notifier;
    private final List<Predicate<UUID>> salaryVetoes = new CopyOnWriteArrayList<>();
    private volatile Consumer<String> warn = message -> {};
    private volatile boolean warnedBehind;

    public PeriodCloser(Database db, Supplier<Settings> settings, TaxService tax, Ledger ledger, DebtService debts,
                        ActivityTracker activity, CitizenshipService citizenship, OfficeService offices,
                        PauseService pause, Notifier notifier) {
        this.db = db;
        this.settings = settings;
        this.tax = tax;
        this.ledger = ledger;
        this.debts = debts;
        this.activity = activity;
        this.citizenship = citizenship;
        this.offices = offices;
        this.pause = pause;
        this.notifier = notifier;
    }

    /**
     * Phase 3: a holder for whom any veto is true (in custody, say) gets no salary for the period. A veto that throws
     * rolls back the whole close of that period (taxes included) and fails loudly: the period stays open, and so do
     * all later ones, until the veto stops throwing.
     */
    public void addSalaryVeto(Predicate<UUID> veto) {
        salaryVetoes.add(veto);
    }

    /** Where a warning for the server log goes (the plugin wires its logger). */
    public void onWarning(Consumer<String> warn) {
        this.warn = warn;
    }

    /**
     * Closes the periods that have ended and are not closed yet, oldest first, at most {@link #MAX_PER_CALL} per call,
     * unless paused. On the very first run nothing is closed: the period before the current one counts as closed
     * (R5). If the current period is not after the last closed one (tax-period or tax-anchor was changed so that the
     * numbering went backwards), nothing is closed or changed and a warning is logged once, until the numbering has
     * caught up again.
     */
    public void processDue() {
        long current = tax.currentPeriod();
        try {
            if (pause.paused()) {
                return;
            }
            Long last = db.tx(PeriodCloser::lastClosed);
            if (last == null) {
                db.run(c -> setLastClosed(c, current - 1));
                return;
            }
            if (current <= last) {
                if (!warnedBehind) {
                    warnedBehind = true;
                    warn.accept("The current tax period (" + current + ") is not after the last closed one (" + last
                        + "): tax-period or tax-anchor was changed after the economy started. No period closes until"
                        + " the period number passes " + last + " again.");
                }
                return;
            }
            warnedBehind = false;
            if (last + 1 >= current) {
                return;
            }
            activity.flush();
            long until = Math.min(current, last + 1 + MAX_PER_CALL);
            for (long period = last + 1; period < until && !pause.paused(); period++) {
                close(period);
            }
        } finally {
            ledger.setPeriod(current);
        }
    }

    /** Rows written between two closes of a catch-up carry the current period again, not the one just closed. */
    private void close(long period) {
        try {
            closeOne(period);
        } finally {
            ledger.setPeriod(tax.currentPeriod());
        }
    }

    private void closeOne(long period) {
        db.run(c -> {
            Long last = lastClosed(c);
            if (last == null || last != period - 1) {
                return; // closed meanwhile
            }
            ledger.setPeriod(period);
            TaxRates rates = tax.ratesFor(period);
            long threshold = settings.get().economy().activityThreshold().toSeconds();
            Instant end = tax.periodEnd(period);
            for (UUID player : activeIn(c, period)) {
                // Citizens at the closing instant (E§6.3 step 1), even if they left between the end and now.
                if (activity.seconds(player, period) >= threshold && citizenship.wasCitizenAt(player, end)
                    && !citizenship.isAlt(player)) {
                    collect(player, period, rates);
                }
            }
            for (Map.Entry<UUID, Office> holder : salaryOrder()) {
                UUID who = holder.getKey();
                if (activity.seconds(who, period) >= threshold && salaryVetoes.stream().noneMatch(v -> v.test(who))) {
                    paySalary(c, who, holder.getValue(), period, end, rates.salary(holder.getValue()));
                }
            }
            setLastClosed(c, period);
        });
    }

    private void collect(UUID citizen, long period, TaxRates rates) {
        String account = Ledger.account(citizen);
        long flatPaid = Math.min(rates.flat(), ledger.balance(account));
        if (flatPaid > 0) {
            move(account, flatPaid, MoneyType.TAX_FLAT, "flat tax");
        }
        long shortfall = rates.flat() - flatPaid;
        if (shortfall > 0) {
            debts.add(citizen, MoneyType.TAX_FLAT.name(), Long.toString(period), shortfall);
        }
        long wealth = basisPoints(ledger.balance(account), rates.wealthBp());
        if (wealth > 0) {
            move(account, wealth, MoneyType.TAX_WEALTH, "wealth tax");
        }
        if (flatPaid + wealth + shortfall > 0) {
            notifier.tell(citizen, "tax.collected", amount(flatPaid), amount(wealth), amount(shortfall));
        }
    }

    /** Amounts here never exceed the balance just read, so a refusal is a bug and rolls the period back. */
    private void move(String account, long amount, MoneyType type, String reason) {
        if (!ledger.transfer(account, Ledger.TREASURY, amount, type, null, reason)) {
            throw new IllegalStateException(type + " exceeds the balance of " + account);
        }
    }

    private void paySalary(Connection c, UUID who, Office office, long period, Instant end, long amount)
        throws SQLException {
        if (amount <= 0) {
            return;
        }
        String name = office.name().toLowerCase(Locale.ROOT);
        if (debts.credit(Ledger.TREASURY, who, amount, MoneyType.SALARY, null, name + " salary")) {
            notifier.tell(who, "tax.salary-paid", amount(amount), name);
            return;
        }
        try (PreparedStatement ps = c.prepareStatement(
            "INSERT INTO skipped_salaries(period, uuid, office, amount, at) VALUES(?, ?, ?, ?, ?)")) {
            ps.setLong(1, period);
            ps.setString(2, who.toString());
            ps.setString(3, office.name());
            ps.setLong(4, amount);
            ps.setLong(5, end.toEpochMilli());
            ps.executeUpdate();
        }
        notifier.tell(who, "tax.salary-skipped", amount(amount), name);
    }

    private String amount(long units) {
        return Amounts.format(units, settings.get().economy());
    }

    /** Leader, then Judge, then Police; within an office by appointment order. */
    private List<Map.Entry<UUID, Office>> salaryOrder() {
        Map<UUID, Office> holders = offices.holders();
        List<Map.Entry<UUID, Office>> out = new ArrayList<>();
        for (Office office : List.of(Office.LEADER, Office.JUDGE, Office.POLICE)) {
            holders.entrySet().stream().filter(e -> e.getValue() == office).forEach(out::add);
        }
        return out;
    }

    /** floor(amount * bp / 10000) without overflow. */
    private static long basisPoints(long amount, int bp) {
        return amount / 10_000 * bp + amount % 10_000 * bp / 10_000;
    }

    /** Every player with any activity recorded for the period (flushed before closing). */
    private static List<UUID> activeIn(Connection c, long period) throws SQLException {
        List<UUID> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT uuid FROM activity WHERE period = ? AND seconds > 0 ORDER BY uuid")) {
            ps.setLong(1, period);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(UUID.fromString(rs.getString(1)));
                }
            }
        }
        return out;
    }

    private static Long lastClosed(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT last_closed_period FROM economy_meta WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return null;
            }
            long v = rs.getLong(1);
            return rs.wasNull() ? null : v;
        }
    }

    private static void setLastClosed(Connection c, long period) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "UPDATE economy_meta SET last_closed_period = ? WHERE id = 1")) {
            ps.setLong(1, period);
            ps.executeUpdate();
        }
    }
}
