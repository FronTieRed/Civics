package dev.fosse.civics.core.tax;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Tax periods and the rates that apply to them (E§6.1, E§6.2).
 *
 * <p>Period n covers {@code [anchor + shift + n*length, anchor + shift + (n+1)*length)}. Before the anchor the
 * period number is negative (floor division); nothing special is done for that case.
 */
public final class TaxService {
    /** Rates the Leader has set that take effect at the start of a future period. */
    public record Pending(TaxRates rates, long effectivePeriod, Instant effectiveAt) {}

    /** As phase 1 shows times in messages (ElectionService): in the display zone, with the zone name. */
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");

    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final OfficeService offices;
    private final Notifier notifier;

    public TaxService(Database db, Clock clock, Supplier<Settings> settings, OfficeService offices,
                      Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.offices = offices;
        this.notifier = notifier;
    }

    public long currentPeriod() {
        return Math.floorDiv(clock.millis() - baseMillis(), lengthMillis());
    }

    /**
     * The period whose rates are in force for fees and display: the current one, except while a period that has
     * ended is still waiting to be closed (paused past a boundary, or a catch-up in progress); then it is the first
     * unclosed period, {@code last_closed_period + 1}, which is held open until it closes.
     */
    public long openPeriod() {
        long current = currentPeriod();
        Long last = db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT last_closed_period FROM economy_meta WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                long v = rs.getLong(1);
                return rs.wasNull() ? null : v;
            }
        });
        return last == null ? current : Math.min(current, last + 1);
    }

    /** The rates in force for fees and display: those of {@link #openPeriod()}. */
    public TaxRates ratesInForce() {
        return ratesFor(openPeriod());
    }

    public Instant periodStart(long period) {
        return Instant.ofEpochMilli(baseMillis() + period * lengthMillis());
    }

    public Instant periodEnd(long period) {
        return periodStart(period + 1);
    }

    /** The rates in force for a period: the row with the greatest effective_period at or below it, capped. */
    public TaxRates ratesFor(long period) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM tax_rates WHERE effective_period <= ? ORDER BY effective_period DESC LIMIT 1")) {
                ps.setLong(1, period);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? clamp(read(rs)) : new TaxRates(0, 0, 0, 0, 0, 0);
                }
            }
        });
    }

    /** The latest change set to start after the {@link #openPeriod() open period}. */
    public Optional<Pending> pending() {
        long current = openPeriod();
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "SELECT * FROM tax_rates WHERE effective_period > ? ORDER BY effective_period DESC LIMIT 1")) {
                ps.setLong(1, current);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.<Pending>empty();
                    }
                    long period = rs.getLong("effective_period");
                    return Optional.of(new Pending(clamp(read(rs)), period, periodStart(period)));
                }
            }
        });
    }

    public Outcome set(UUID leader, TaxRates rates) {
        return db.tx(c -> {
            if (!offices.leader().filter(leader::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            Settings.Economy e = settings.get().economy();
            Outcome bad = check("flat", rates.flat(), e.maxFlatTax());
            bad = bad != null ? bad : check("wealth", rates.wealthBp(), e.maxWealthBp());
            bad = bad != null ? bad : check("fee", rates.feeBp(), e.maxBankFeeBp());
            bad = bad != null ? bad : check("salary-leader", rates.salaryLeader(), e.maxSalary());
            bad = bad != null ? bad : check("salary-judge", rates.salaryJudge(), e.maxSalary());
            bad = bad != null ? bad : check("salary-police", rates.salaryPolice(), e.maxSalary());
            if (bad != null) {
                return bad;
            }
            long effective = Math.max(firstPeriodStartingAtOrAfter(clock.instant().plus(e.rateNotice())),
                currentPeriod() + 1);
            // replaces the pending change, including one whose period has begun but is still held open
            try (PreparedStatement del = c.prepareStatement("DELETE FROM tax_rates WHERE effective_period > ?")) {
                del.setLong(1, openPeriod());
                del.executeUpdate();
            }
            try (PreparedStatement ins = c.prepareStatement(
                "INSERT INTO tax_rates(effective_period, flat, wealth_bp, fee_bp, salary_leader, salary_judge,"
                    + " salary_police, set_by, set_at) VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                ins.setLong(1, effective);
                ins.setLong(2, rates.flat());
                ins.setInt(3, rates.wealthBp());
                ins.setInt(4, rates.feeBp());
                ins.setLong(5, rates.salaryLeader());
                ins.setLong(6, rates.salaryJudge());
                ins.setLong(7, rates.salaryPolice());
                ins.setString(8, leader.toString());
                ins.setLong(9, clock.millis());
                ins.executeUpdate();
            }
            String at = WHEN.withZone(settings.get().displayZone()).format(periodStart(effective));
            notifier.announce("tax.change-announced", at);
            return Outcome.ok("tax.change-announced", at);
        });
    }

    /**
     * Announces, once per field, every stored in-force or pending rate that exceeds the current Charter caps
     * (those rates are clamped when read). Called when the economy is enabled and after a configuration reload.
     */
    public void announceClamps() {
        Settings.Economy e = settings.get().economy();
        long current = currentPeriod();
        TaxRates inForce = db.tx(c -> storedRates(c, "effective_period <= ? ORDER BY effective_period DESC", current));
        TaxRates ahead = db.tx(c -> storedRates(c, "effective_period > ? ORDER BY effective_period DESC", current));
        List<String> clamps = new ArrayList<>();
        addIfOver(clamps, "flat", Math.max(inForce.flat(), ahead.flat()), e.maxFlatTax());
        addIfOver(clamps, "wealth", Math.max(inForce.wealthBp(), ahead.wealthBp()), e.maxWealthBp());
        addIfOver(clamps, "fee", Math.max(inForce.feeBp(), ahead.feeBp()), e.maxBankFeeBp());
        addIfOver(clamps, "salary-leader", Math.max(inForce.salaryLeader(), ahead.salaryLeader()), e.maxSalary());
        addIfOver(clamps, "salary-judge", Math.max(inForce.salaryJudge(), ahead.salaryJudge()), e.maxSalary());
        addIfOver(clamps, "salary-police", Math.max(inForce.salaryPolice(), ahead.salaryPolice()), e.maxSalary());
        // Only a clamp not in the set announced last time is announced, so a restart or reload does not repeat it.
        db.run(c -> {
            String last;
            try (PreparedStatement ps = c.prepareStatement("SELECT announced_clamps FROM economy_meta WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                last = rs.next() ? rs.getString(1) : null;
            }
            List<String> announced = last == null || last.isEmpty() ? List.of() : List.of(last.split(","));
            for (String clamp : clamps) {
                if (!announced.contains(clamp)) {
                    int colon = clamp.indexOf(':');
                    notifier.announce("tax.clamped", clamp.substring(0, colon), clamp.substring(colon + 1));
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                "UPDATE economy_meta SET announced_clamps = ? WHERE id = 1")) {
                ps.setString(1, String.join(",", clamps));
                ps.executeUpdate();
            }
        });
    }

    private static void addIfOver(List<String> clamps, String field, long stored, long cap) {
        if (stored > cap) {
            clamps.add(field + ":" + cap);
        }
    }

    private static TaxRates storedRates(java.sql.Connection c, String clause, long current) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM tax_rates WHERE " + clause + " LIMIT 1")) {
            ps.setLong(1, current);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : new TaxRates(0, 0, 0, 0, 0, 0);
            }
        }
    }

    /** Moves every period boundary later by the time Civics was paused. Cumulative. */
    public void shiftAnchor(Duration pausedFor) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "UPDATE economy_meta SET anchor_shift_ms = COALESCE(anchor_shift_ms, 0) + ? WHERE id = 1")) {
                ps.setLong(1, pausedFor.toMillis());
                ps.executeUpdate();
            }
        });
    }

    private static Outcome check(String field, long value, long cap) {
        if (value < 0) {
            return Outcome.fail("tax.negative", field);
        }
        return value > cap ? Outcome.fail("tax.over-cap", field, Long.toString(cap)) : null;
    }

    private long firstPeriodStartingAtOrAfter(Instant at) {
        return -Math.floorDiv(-(at.toEpochMilli() - baseMillis()), lengthMillis());
    }

    private long baseMillis() {
        return settings.get().economy().taxAnchor().toEpochMilli() + shiftMillis();
    }

    private long lengthMillis() {
        return settings.get().economy().taxPeriod().toMillis();
    }

    private long shiftMillis() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT anchor_shift_ms FROM economy_meta WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    private static TaxRates read(ResultSet rs) throws SQLException {
        return new TaxRates(rs.getLong("flat"), rs.getInt("wealth_bp"), rs.getInt("fee_bp"),
            rs.getLong("salary_leader"), rs.getLong("salary_judge"), rs.getLong("salary_police"));
    }

    private TaxRates clamp(TaxRates r) {
        Settings.Economy e = settings.get().economy();
        return new TaxRates(Math.min(r.flat(), e.maxFlatTax()), Math.min(r.wealthBp(), e.maxWealthBp()),
            Math.min(r.feeBp(), e.maxBankFeeBp()), Math.min(r.salaryLeader(), e.maxSalary()),
            Math.min(r.salaryJudge(), e.maxSalary()), Math.min(r.salaryPolice(), e.maxSalary()));
    }
}
