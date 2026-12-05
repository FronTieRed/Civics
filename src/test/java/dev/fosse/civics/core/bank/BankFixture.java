package dev.fosse.civics.core.bank;

import static java.time.Duration.ofDays;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/** Shared wiring for the bank tests: real database, ledger, debts, tax service and a recording notifier. */
final class BankFixture {
    static final UUID A = new UUID(0, 2), L = new UUID(0, 1), ADMIN = new UUID(0, 99);

    final Database db = TestDb.fresh();
    final FakeClock clock = new FakeClock();
    final RecordingNotifier notifier = new RecordingNotifier();
    final AtomicReference<Settings> settings;
    final CitizenshipService citizenship;
    final OfficeService offices;
    final TaxService tax;
    final Ledger ledger;
    final DebtService debts;
    final BankService bank;
    final List<JournalEntry> disputes = new ArrayList<>();

    BankFixture() {
        Settings d = Settings.defaults();
        settings = new AtomicReference<>(withEconomy(d, withWealthCap(d.economy(), 10000, d.economy().rate())));
        citizenship = new CitizenshipService(db, clock, settings::get, notifier);
        GroupSync noSync = new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        };
        offices = new OfficeService(db, clock, settings::get, citizenship, notifier, noSync);
        tax = new TaxService(db, clock, settings::get, offices, notifier);
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        bank = new BankService(db, clock, settings::get, ledger, debts, tax, notifier);
        bank.onDispute(disputes::add);
    }

    /** Makes L the Leader and A a citizen, as the period closer needs. */
    void citizens() {
        citizenship.join(L);
        citizenship.join(A);
        offices.installLeader(L, clock.instant().plus(ofDays(60)));
    }

    void fund(UUID who, long amount) {
        ledger.mint(Ledger.account(who), amount, MoneyType.ADMIN_MINT, ADMIN, "test");
    }

    long bal(UUID who) {
        return ledger.balance(Ledger.account(who));
    }

    long bal(String account) {
        return ledger.balance(account);
    }

    void setFeeBp(int bp) {
        updateRates("fee_bp", bp);
    }

    void setWealthBp(int bp) {
        updateRates("wealth_bp", bp);
    }

    void setSettingsRate(long rate) {
        Settings s = settings.get();
        settings.set(withEconomy(s, withWealthCap(s.economy(), s.economy().maxWealthBp(), rate)));
    }

    private void updateRates(String column, int value) {
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE tax_rates SET " + column + " = ? WHERE effective_period = 0")) {
                ps.setInt(1, value);
                ps.executeUpdate();
            }
        });
    }

    int journalRows() {
        return db.tx(c -> TestDb.count(c, "SELECT COUNT(*) FROM journal"));
    }

    int journalRows(String state) {
        return db.tx(c -> TestDb.count(c, "SELECT COUNT(*) FROM journal WHERE state = '" + state + "'"));
    }

    /** Sum of ledger rows of one type that cross the WORLD boundary (mints for DEPOSIT, burns for WITHDRAW). */
    long worldSum(MoneyType type) {
        String side = type == MoneyType.DEPOSIT ? "from_id" : "to_id";
        return db.tx(c -> {
            try (var ps = c.prepareStatement("SELECT COALESCE(SUM(amount), 0) FROM ledger WHERE type = ? AND "
                + side + " = 'WORLD'")) {
                ps.setString(1, type.name());
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** R6: the Charter cap on wealth tax raised so a test can tax 100%. */
    static Settings.Economy withWealthCap(Settings.Economy e, int maxWealthBp, long rate) {
        return new Settings.Economy(e.currencySingular(), e.currencyPlural(), rate, e.bankReach(),
            e.taxPeriod(), e.taxAnchor(), e.rateNotice(), e.activityThreshold(), e.afkSource(), e.idleAfter(),
            e.activityFlush(), e.maxFlatTax(), maxWealthBp, e.maxBankFeeBp(), e.maxSalary(), e.leaderSelfGrant());
    }

    static Settings withEconomy(Settings s, Settings.Economy e) {
        return new Settings(s.leaderTitle(), s.maxPolice(), s.rejoinCooldown(), s.judgeInactive(), s.leaderAbsent(),
            s.term(), s.nominations(), s.voting(), s.runoff(), s.turnoutExtension(), s.minTurnout(),
            s.reopenAfterNoCandidates(), s.recallThreshold(), s.recallCooldown(), s.statementMax(), s.lawNotice(),
            s.lawTitleMax(), s.lawTextMax(), s.inboxRetention(), s.displayZone(), s.cancelWord(), s.doneWord(),
            s.economyEnabled(), e);
    }
}
