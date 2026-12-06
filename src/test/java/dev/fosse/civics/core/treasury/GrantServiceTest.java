package dev.fosse.civics.core.treasury;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.storage.TestDb.count;
import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GrantServiceTest {
    static final UUID L = new UUID(0, 1), A = new UUID(0, 2), STRANGER = new UUID(0, 3), ADMIN = new UUID(0, 99);

    Database db;
    FakeClock clock;
    RecordingNotifier notifier;
    AtomicReference<Settings> settings;
    OfficeService offices;
    Ledger ledger;
    DebtService debts;
    GrantService grants;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        settings = new AtomicReference<>(Settings.defaults());
        CitizenshipService citizenship = new CitizenshipService(db, clock, settings::get, notifier);
        GroupSync noSync = new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        };
        offices = new OfficeService(db, clock, settings::get, citizenship, notifier, noSync);
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        PlayerDirectory directory = new PlayerDirectory(db, clock);
        directory.seen(L, "Lea");
        directory.seen(A, "Ann");
        assertTrue(citizenship.join(L).ok());
        offices.installLeader(L, clock.instant().plus(ofDays(30)));
        grants = new GrantService(ledger, debts, offices, directory, settings::get, notifier);
    }

    void fundTreasury(long amount) {
        ledger.mint(TREASURY, amount, MoneyType.ADMIN_MINT, ADMIN, "test");
    }

    long bal(UUID who) {
        return ledger.balance(Ledger.account(who));
    }

    int grantRows() {
        return db.tx(c -> count(c, "SELECT COUNT(*) FROM ledger WHERE type = 'GRANT'"));
    }

    @Test void grantMovesTreasuryToPlayerWithReason() {
        fundTreasury(100);
        Outcome o = grants.grant(L, A, 30, "Built the bridge");
        assertTrue(o.ok());
        assertEquals("grant.done", o.key());
        assertEquals(List.of("30 Credits", A.toString()), o.args());
        assertEquals(30, bal(A));
        assertEquals(70, ledger.balance(TREASURY));
        assertEquals("Built the bridge", db.tx(c -> TestDb.str(c, "SELECT reason FROM ledger WHERE type = 'GRANT'")));
        assertEquals(L.toString(), db.tx(c -> TestDb.str(c, "SELECT actor FROM ledger WHERE type = 'GRANT'")));
        assertEquals(List.of(new RecordingNotifier.Recorded(RecordType.LEDGER, L, "grant.recorded",
            List.of(L.toString(), A.toString(), "30 Credits", "Built the bridge"))), notifier.records);
        assertEquals(List.of("grant.received"), notifier.toldKeys());
        assertEquals(List.of("30 Credits", "Built the bridge"), notifier.tells.get(0).args());
        assertTrue(ledger.audit().ok());
    }

    @Test void leaderCannotGrantSelfByDefaultButCanWhenCharterAllows() {
        fundTreasury(100);
        assertEquals("grant.self-forbidden", grants.grant(L, L, 10, "pay").key());
        assertEquals(0, bal(L));
        Settings d = Settings.defaults();
        Settings.Economy e = d.economy();
        settings.set(withEconomy(d, new Settings.Economy(e.currencySingular(), e.currencyPlural(), e.rate(),
            e.bankReach(), e.taxPeriod(), e.taxAnchor(), e.rateNotice(), e.activityThreshold(), e.afkSource(),
            e.idleAfter(), e.activityFlush(), e.maxFlatTax(), e.maxWealthBp(), e.maxBankFeeBp(), e.maxSalary(),
            true)));
        assertTrue(grants.grant(L, L, 10, "pay").ok());
        assertEquals(10, bal(L));
    }

    @Test void grantFailsWhollyWhenTreasuryShort() {
        fundTreasury(10);
        assertEquals("grant.treasury-short", grants.grant(L, A, 30, "too much").key());
        assertEquals(0, bal(A));
        assertEquals(10, ledger.balance(TREASURY));
        assertEquals(0, grantRows());
        assertTrue(notifier.records.isEmpty());
        assertTrue(notifier.tells.isEmpty());
    }

    @Test void onlyTheLeaderGrantsAndAVacantOfficeGrantsNothing() {
        fundTreasury(100);
        assertEquals("office.not-leader", grants.grant(A, A, 10, "me").key());
        offices.vacateLeader();
        assertEquals("office.not-leader", grants.grant(L, A, 10, "still me").key());
        assertEquals(0, grantRows());
    }

    @Test void reasonIsRequired() {
        fundTreasury(100);
        assertEquals("grant.reason-required", grants.grant(L, A, 10, "  ").key());
        assertEquals("grant.reason-required", grants.grant(L, A, 10, null).key());
        assertEquals(0, grantRows());
    }

    @Test void badAmountAndUnknownPlayerAreRefused() {
        fundTreasury(100);
        assertEquals("money.bad-amount", grants.grant(L, A, 0, "x").key());
        assertEquals("money.pay-unknown", grants.grant(L, STRANGER, 10, "x").key());
        assertEquals(0, grantRows());
    }

    @Test void grantToDebtorRepaysDebtFirst() {
        fundTreasury(100);
        debts.add(A, "TAX_FLAT", "0", 10);
        assertTrue(grants.grant(L, A, 30, "help").ok());
        assertEquals(20, bal(A));
        assertEquals(0, debts.owed(A));
        assertEquals(80, ledger.balance(TREASURY));
    }

    static Settings withEconomy(Settings s, Settings.Economy e) {
        return new Settings(s.leaderTitle(), s.maxPolice(), s.rejoinCooldown(), s.judgeInactive(), s.leaderAbsent(),
            s.term(), s.nominations(), s.voting(), s.runoff(), s.turnoutExtension(), s.minTurnout(),
            s.reopenAfterNoCandidates(), s.recallThreshold(), s.recallCooldown(), s.statementMax(), s.lawNotice(),
            s.lawTitleMax(), s.lawTextMax(), s.inboxRetention(), s.displayZone(), s.cancelWord(), s.doneWord(),
            s.economyEnabled(), e);
    }
}
