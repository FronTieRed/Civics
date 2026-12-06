package dev.fosse.civics.core.tax;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.storage.TestDb.count;
import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.activity.AfkSource;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PeriodCloserTest {
    static final UUID L = new UUID(0, 1), A = new UUID(0, 2), J = new UUID(0, 3), P = new UUID(0, 4),
        B = new UUID(0, 5), ADMIN = new UUID(0, 99);

    Database db;
    FakeClock clock;
    RecordingNotifier notifier;
    AtomicReference<Settings> settings;
    CitizenshipService citizenship;
    OfficeService offices;
    TaxService tax;
    Ledger ledger;
    DebtService debts;
    ActivityTracker activity;
    PauseService pause;
    PeriodCloser closer;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        Settings d = Settings.defaults();
        settings = new AtomicReference<>(withEconomy(d, raisedCaps(d.economy(), false)));
        citizenship = new CitizenshipService(db, clock, settings::get, notifier);
        GroupSync noSync = new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        };
        offices = new OfficeService(db, clock, settings::get, citizenship, notifier, noSync);
        tax = new TaxService(db, clock, settings::get, offices, notifier);
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        citizenship.addBlocker(debts.blocker());
        AfkSource never = new AfkSource() {
            @Override public boolean isAfk(UUID player) { return false; }
            @Override public String describe() { return "never"; }
        };
        activity = new ActivityTracker(db, clock, () -> never, () -> false, tax::currentPeriod);
        pause = new PauseService(db, clock, notifier);
        assertTrue(citizenship.join(L).ok());
        assertTrue(citizenship.join(A).ok());
        offices.installLeader(L, clock.instant().plus(ofDays(60)));
        closer = new PeriodCloser(db, settings::get, tax, ledger, debts, activity, citizenship, offices, pause,
            notifier);
        closer.processDue(); // first run: period 0 is current, nothing closes (R5)
        assertEquals(-1, lastClosed());
    }

    // --- helpers ---

    void setRates(long flat, int wealthBp, long leader, long judge, long police) {
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE tax_rates SET flat=?, wealth_bp=?, salary_leader=?,"
                + " salary_judge=?, salary_police=? WHERE effective_period = 0")) {
                ps.setLong(1, flat);
                ps.setInt(2, wealthBp);
                ps.setLong(3, leader);
                ps.setLong(4, judge);
                ps.setLong(5, police);
                ps.executeUpdate();
            }
        });
    }

    void fund(UUID who, long amount) {
        if (amount > 0) {
            ledger.mint(Ledger.account(who), amount, MoneyType.ADMIN_MINT, ADMIN, "test");
        }
    }

    void fundTreasury(long amount) {
        ledger.mint(TREASURY, amount, MoneyType.ADMIN_MINT, ADMIN, "test");
    }

    /** Writes active minutes for the current period. */
    void active(UUID who, int minutes) {
        db.run(c -> {
            try (var ps = c.prepareStatement("INSERT INTO activity(uuid, period, seconds) VALUES(?,?,?)")) {
                ps.setString(1, who.toString());
                ps.setLong(2, tax.currentPeriod());
                ps.setLong(3, minutes * 60L);
                ps.executeUpdate();
            }
        });
    }

    void closeNext() {
        clock.advance(ofDays(7));
        closer.processDue();
    }

    long bal(UUID who) {
        return ledger.balance(Ledger.account(who));
    }

    long bal(String account) {
        return ledger.balance(account);
    }

    long lastClosed() {
        return db.tx(c -> {
            try (var ps = c.prepareStatement("SELECT last_closed_period FROM economy_meta WHERE id = 1");
                 var rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        });
    }

    int cnt(String sql) {
        return db.tx(c -> count(c, sql));
    }

    List<RecordingNotifier.Tell> tellsTo(UUID who, String key) {
        return notifier.tells.stream().filter(t -> t.to().equals(who) && t.key().equals(key)).toList();
    }

    void appoint(UUID who, Office office) {
        assertTrue(citizenship.join(who).ok());
        assertTrue(offices.appoint(L, who, office).ok());
    }

    // --- tests ---

    @Test void flatThenWealthThenSalaryInOrder() {
        setRates(10, 1000, 15, 0, 0);
        fund(A, 110);
        active(A, 60);
        active(L, 60);
        closeNext();
        assertEquals(90, bal(A)); // 110 - 10 = 100; 10% of 100 = 10
        // R4: L is a taxed citizen with 0: flat 10 becomes debt, the salary of 15 repays it first.
        assertEquals(5, bal(L));
        assertEquals(0, debts.owed(L));
        assertEquals(15, bal(TREASURY));
        assertTrue(ledger.audit().ok());
        assertEquals(0, lastClosed());
        assertTrue(cnt("SELECT MAX(id) FROM ledger WHERE type IN ('TAX_FLAT', 'TAX_WEALTH')")
            < cnt("SELECT MIN(id) FROM ledger WHERE type = 'SALARY'"));
        assertTrue(cnt("SELECT MAX(id) FROM ledger WHERE type = 'TAX_FLAT'")
            < cnt("SELECT MIN(id) FROM ledger WHERE type = 'TAX_WEALTH'"));
        assertEquals(0, cnt("SELECT COUNT(*) FROM ledger WHERE type <> 'ADMIN_MINT' AND period <> 0"));
        fund(B, 1); // rows written after the close carry the new current period
        assertEquals(1, cnt("SELECT period FROM ledger ORDER BY id DESC LIMIT 1"));
    }

    @Test void inactiveCitizenIsNotTaxed() {
        setRates(10, 1000, 0, 0, 0);
        fund(A, 110);
        active(A, 59);
        closeNext();
        assertEquals(110, bal(A));
        assertEquals(0, debts.owed(A));
        assertTrue(tellsTo(A, "tax.collected").isEmpty());
    }

    @Test void altAndNonCitizenAreNotTaxed() {
        UUID alt = new UUID(0, 6);
        assertTrue(citizenship.join(alt).ok());
        assertTrue(citizenship.setAlt(ADMIN, alt, true).ok());
        setRates(10, 1000, 0, 0, 0);
        fund(alt, 100);
        fund(B, 100);
        active(alt, 120);
        active(B, 120);
        closeNext();
        assertEquals(100, bal(alt));
        assertEquals(100, bal(B));
        assertEquals(0, debts.owed(alt));
        assertEquals(0, debts.owed(B));
        assertEquals(0, bal(TREASURY));
    }

    @Test void flatShortfallBecomesDebtWealthNever() {
        setRates(10, 1000, 0, 0, 0);
        fund(A, 4);
        active(A, 60);
        closeNext();
        assertEquals(0, bal(A));
        assertEquals(6, debts.owed(A));
        assertEquals(4, bal(TREASURY));
        assertEquals(0, cnt("SELECT COUNT(*) FROM ledger WHERE type = 'TAX_WEALTH'"));
        assertEquals("TAX_FLAT", db.tx(c -> TestDb.str(c, "SELECT origin FROM debts")));
        assertEquals("0", db.tx(c -> TestDb.str(c, "SELECT origin_ref FROM debts")));
        assertEquals(List.of("4 Credits", "0 Credits", "6 Credits"), tellsTo(A, "tax.collected").get(0).args());
    }

    @Test void wealthTaxFloors() {
        setRates(10, 1000, 0, 0, 0);
        fund(A, 29);
        active(A, 60);
        closeNext();
        assertEquals(18, bal(A)); // 19 after flat; 10% of 19 = 1.9 -> 1
        assertEquals(11, bal(TREASURY));
    }

    @Test void salarySkippedWhenTreasuryShortAndNeverOwed() {
        setRates(0, 0, 15, 0, 0);
        fundTreasury(10);
        active(L, 60);
        closeNext();
        assertEquals(0, bal(L));
        assertEquals(10, bal(TREASURY));
        assertEquals(1, cnt("SELECT COUNT(*) FROM skipped_salaries WHERE period = 0 AND uuid = '" + L
            + "' AND office = 'LEADER' AND amount = 15"));
        // dated at the close instant (the period's end), even though the period has no ledger rows
        assertEquals(1, cnt("SELECT COUNT(*) FROM skipped_salaries WHERE at = " + tax.periodEnd(0).toEpochMilli()));
        assertEquals(List.of("15 Credits", "leader"), tellsTo(L, "tax.salary-skipped").get(0).args());
        assertTrue(tellsTo(L, "tax.salary-paid").isEmpty());

        fundTreasury(20);
        active(L, 60);
        closeNext();
        assertEquals(15, bal(L)); // not 30: a skipped salary is never owed
        assertEquals(15, bal(TREASURY));
        assertEquals(1, tellsTo(L, "tax.salary-paid").size());
        assertEquals(1, cnt("SELECT COUNT(*) FROM skipped_salaries"));
        assertTrue(ledger.audit().ok());
    }

    @Test void salaryOrderLeaderJudgePolice() {
        appoint(P, Office.POLICE);
        appoint(J, Office.JUDGE);
        setRates(0, 0, 15, 15, 15);
        fundTreasury(20);
        active(L, 60);
        active(J, 60);
        active(P, 60);
        closeNext();
        assertEquals(15, bal(L));
        assertEquals(0, bal(J));
        assertEquals(0, bal(P));
        assertEquals(5, bal(TREASURY));
        assertEquals(2, cnt("SELECT COUNT(*) FROM skipped_salaries"));
        assertEquals(1, tellsTo(J, "tax.salary-skipped").size());
        assertEquals(1, tellsTo(P, "tax.salary-skipped").size());
    }

    @Test void judgeIsPaidBeforePoliceAppointedEarlier() {
        appoint(P, Office.POLICE);
        appoint(J, Office.JUDGE);
        setRates(0, 0, 15, 15, 10);
        fundTreasury(30);
        active(L, 60);
        active(J, 60);
        active(P, 60);
        closeNext();
        assertEquals(15, bal(L));
        assertEquals(15, bal(J));
        assertEquals(0, bal(P));
        assertEquals(0, bal(TREASURY));
    }

    @Test void policeArePaidInAppointmentOrder() {
        UUID p2 = new UUID(0, 7);
        appoint(P, Office.POLICE);
        appoint(p2, Office.POLICE);
        setRates(0, 0, 0, 0, 10);
        fundTreasury(10);
        active(P, 60);
        active(p2, 60);
        closeNext();
        assertEquals(10, bal(P));
        assertEquals(0, bal(p2));
    }

    @Test void inactiveOfficeHolderGetsNoSalary() {
        setRates(0, 0, 15, 0, 0);
        fundTreasury(100);
        active(L, 59);
        closeNext();
        assertEquals(0, bal(L));
        assertEquals(100, bal(TREASURY));
        assertEquals(0, cnt("SELECT COUNT(*) FROM skipped_salaries"));
        assertTrue(tellsTo(L, "tax.salary-skipped").isEmpty());
        assertTrue(tellsTo(L, "tax.salary-paid").isEmpty());
    }

    @Test void salaryVetoWithholdsSalary() {
        setRates(0, 0, 15, 0, 0);
        fundTreasury(100);
        active(L, 60);
        closer.addSalaryVeto(L::equals);
        closeNext();
        assertEquals(0, bal(L));
        assertEquals(100, bal(TREASURY));
    }

    @Test void salaryToDebtorRepaysDebtFirst() {
        debts.add(L, "TAX_FLAT", "old", 10);
        setRates(0, 0, 15, 0, 0);
        fundTreasury(100);
        active(L, 60);
        closeNext();
        assertEquals(5, bal(L));
        assertEquals(0, debts.owed(L));
        assertEquals(95, bal(TREASURY));
        assertEquals(1, cnt("SELECT COUNT(*) FROM ledger WHERE type = 'DEBT_REPAY'"));
        assertTrue(ledger.audit().ok());
    }

    @Test void severalMissedPeriodsCloseInOrderAndCollectNothing() {
        setRates(10, 1000, 15, 0, 0);
        fund(A, 110);
        fundTreasury(100);
        clock.advance(ofDays(28));
        closer.processDue();
        assertEquals(3, lastClosed());
        assertEquals(110, bal(A));
        assertEquals(100, bal(TREASURY));
        assertEquals(0, bal(L));
        assertEquals(0, debts.owed(A));
        assertEquals(0, cnt("SELECT COUNT(*) FROM skipped_salaries"));
    }

    @Test void aLongCatchUpClosesAtMostOneHundredPeriodsPerCall() {
        clock.advance(ofDays(7 * 300)); // periods 0..299 have ended
        closer.processDue();
        assertEquals(99, lastClosed());
        closer.processDue();
        assertEquals(199, lastClosed());
        closer.processDue();
        assertEquals(299, lastClosed());
        closer.processDue();
        assertEquals(299, lastClosed(), "nothing left to close");
    }

    @Test void numberingThatWentBackwardsClosesNothingAndWarnsOnce() {
        List<String> warnings = new java.util.ArrayList<>();
        closer.onWarning(warnings::add);
        setRates(10, 0, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE economy_meta SET last_closed_period = 50 WHERE id = 1")) {
                ps.executeUpdate(); // as if tax-period had been lengthened after 51 periods had closed
            }
        });
        clock.advance(ofDays(7));
        closer.processDue();
        closer.processDue();
        assertEquals(50, lastClosed(), "nothing changes");
        assertEquals(110, bal(A));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).contains("tax-period or tax-anchor"), warnings.get(0));
    }

    @Test void currentPeriodAlreadyClosedClosesNothingAndWarnsOnce() {
        List<String> warnings = new java.util.ArrayList<>();
        closer.onWarning(warnings::add);
        setRates(10, 0, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        clock.advance(ofDays(7)); // current period is now 1
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE economy_meta SET last_closed_period = 1 WHERE id = 1")) {
                ps.executeUpdate(); // current == last closed: abnormal
            }
        });
        closer.processDue();
        closer.processDue();
        assertEquals(1, lastClosed(), "nothing changes");
        assertEquals(110, bal(A));
        assertEquals(1, warnings.size(), warnings.toString());
        clock.advance(ofDays(7)); // current 2: normal again (last = current - 1), no further warning
        closer.processDue();
        assertEquals(1, lastClosed());
        assertEquals(1, warnings.size());
    }

    @Test void closingIsIdempotent() {
        setRates(10, 0, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        closeNext();
        closer.processDue();
        closer.processDue();
        assertEquals(1, cnt("SELECT COUNT(*) FROM ledger WHERE type = 'TAX_FLAT'"));
        assertEquals(100, bal(A));
        assertEquals(0, lastClosed());
    }

    @Test void pausedMeansNoClosing() {
        setRates(10, 0, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        assertTrue(pause.pause(ADMIN).ok());
        closeNext();
        assertEquals(-1, lastClosed());
        assertEquals(110, bal(A));
        assertTrue(pause.resume(ADMIN).ok());
        closer.processDue();
        assertEquals(0, lastClosed());
        assertEquals(100, bal(A));
    }

    @Test void whilePausedPastABoundaryTheHeldOpenPeriodsRatesStayInForce() {
        setRates(0, 0, 0, 0, 0);
        db.run(c -> TestDb.exec(c, "INSERT INTO tax_rates VALUES(1, 0, 0, 300, 0, 0, 0, NULL, 0)"));
        assertEquals(0, tax.openPeriod());
        assertEquals(1, tax.pending().orElseThrow().effectivePeriod());

        assertTrue(pause.pause(ADMIN).ok());
        closeNext(); // past the boundary, nothing closes
        assertEquals(1, tax.currentPeriod());
        assertEquals(0, tax.openPeriod());
        assertEquals(0, tax.ratesInForce().feeBp(), "the fee of the held-open period, not the pending one");
        assertEquals(1, tax.pending().orElseThrow().effectivePeriod(), "still shown as pending");

        assertTrue(pause.resume(ADMIN).ok());
        closer.processDue();
        assertEquals(1, tax.openPeriod());
        assertEquals(300, tax.ratesInForce().feeBp());
        assertTrue(tax.pending().isEmpty());
    }

    @Test void citizenWhoLeftBeforeCloseIsNotTaxed() {
        setRates(10, 1000, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        assertTrue(citizenship.leave(A).ok());
        closeNext();
        assertEquals(110, bal(A));
        assertEquals(0, debts.owed(A));
    }

    @Test void citizenWhoLeftAfterPeriodEndButBeforeCloseIsTaxed() {
        setRates(10, 1000, 0, 0, 0);
        fund(A, 110);
        active(A, 60);
        clock.advance(ofDays(7).plusHours(1)); // server down over the boundary
        assertTrue(citizenship.leave(A).ok());
        closer.processDue();
        assertEquals(0, lastClosed());
        assertEquals(90, bal(A));
        assertEquals(20, bal(TREASURY));
    }

    @Test void throwingSalaryVetoRollsBackTheWholeClose() {
        setRates(10, 0, 15, 0, 0);
        fund(A, 110);
        fund(L, 100);
        fundTreasury(100);
        active(A, 60);
        active(L, 60);
        closer.addSalaryVeto(u -> { throw new IllegalStateException("custody lookup failed"); });
        clock.advance(ofDays(7));
        assertThrows(RuntimeException.class, closer::processDue);
        assertEquals(0, cnt("SELECT COUNT(*) FROM ledger WHERE type <> 'ADMIN_MINT'"));
        assertEquals(-1, lastClosed());
        assertEquals(110, bal(A));
        assertEquals(100, bal(TREASURY));
        assertEquals(0, cnt("SELECT COUNT(*) FROM debts") + cnt("SELECT COUNT(*) FROM skipped_salaries"));
        fund(B, 1); // ledger period restored to the current period
        assertEquals(1, cnt("SELECT period FROM ledger ORDER BY id DESC LIMIT 1"));
        assertThrows(RuntimeException.class, closer::processDue); // stays blocked: fail loud
        assertEquals(-1, lastClosed());
    }

    @Test void eachPayerGetsOneInboxEntry() {
        setRates(10, 1000, 15, 0, 0);
        fund(A, 110);
        fund(L, 100);
        fundTreasury(100);
        active(A, 60);
        active(L, 60);
        assertTrue(citizenship.join(B).ok());
        fund(B, 50);
        closeNext();
        assertEquals(List.of(List.of("10 Credits", "10 Credits", "0 Credits")), tellsTo(A, "tax.collected").stream()
            .map(RecordingNotifier.Tell::args).toList());
        assertEquals(1, notifier.tells.stream().filter(t -> t.to().equals(A)).count());
        assertEquals(1, tellsTo(L, "tax.collected").size());
        assertEquals(1, tellsTo(L, "tax.salary-paid").size());
        assertTrue(notifier.tells.stream().noneMatch(t -> t.to().equals(B)));
    }

    @Test void activityHeldInMemoryIsFlushedAndCounted() {
        setRates(10, 0, 0, 0, 0);
        fund(A, 110);
        for (int i = 0; i < 3600; i++) {
            activity.tick(List.of(A));
        }
        closeNext();
        assertEquals(100, bal(A));
        assertEquals(3600, cnt("SELECT seconds FROM activity WHERE period = 0"));
    }

    @Test void firstRunOnALiveServerClosesNoHistoricalPeriods() {
        db.run(c -> TestDb.exec(c, "UPDATE economy_meta SET last_closed_period = NULL"));
        clock.advance(ofDays(70));
        closer.processDue();
        assertEquals(9, lastClosed());
    }

    // --- settings ---

    static Settings.Economy raisedCaps(Settings.Economy e, boolean selfGrant) {
        return new Settings.Economy(e.currencySingular(), e.currencyPlural(), e.rate(), e.bankReach(),
            e.taxPeriod(), e.taxAnchor(), e.rateNotice(), e.activityThreshold(), e.afkSource(), e.idleAfter(),
            e.activityFlush(), e.maxFlatTax(), 10000, e.maxBankFeeBp(), e.maxSalary(), selfGrant);
    }

    static Settings withEconomy(Settings s, Settings.Economy e) {
        return new Settings(s.leaderTitle(), s.maxPolice(), s.rejoinCooldown(), s.judgeInactive(), s.leaderAbsent(),
            s.term(), s.nominations(), s.voting(), s.runoff(), s.turnoutExtension(), s.minTurnout(),
            s.reopenAfterNoCandidates(), s.recallThreshold(), s.recallCooldown(), s.statementMax(), s.lawNotice(),
            s.lawTitleMax(), s.lawTextMax(), s.inboxRetention(), s.displayZone(), s.cancelWord(), s.doneWord(),
            s.economyEnabled(), e);
    }
}
