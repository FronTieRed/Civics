package dev.fosse.civics.hook.vault;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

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
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import net.milkbowl.vault.economy.Economy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@SuppressWarnings("deprecation") // exercises the legacy Vault interface on purpose
class VaultEconomyTest {
    static final UUID L = new UUID(0, 1), A = new UUID(0, 2), B = new UUID(0, 3), ADMIN = new UUID(0, 99);

    /** A clock safe to read from worker threads while the test thread advances it. */
    static final class SharedClock extends Clock {
        private final AtomicLong millis = new AtomicLong(Instant.parse("2026-01-05T00:00:00Z").toEpochMilli());
        void advance(Duration d) { millis.addAndGet(d.toMillis()); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
    }

    Database db;
    SharedClock clock;
    AtomicReference<Settings> settings;
    CitizenshipService citizenship;
    OfficeService offices;
    TaxService tax;
    Ledger ledger;
    DebtService debts;
    PlayerDirectory directory;
    PeriodCloser closer;
    VaultEconomy vault;
    Economy legacy;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new SharedClock();
        RecordingNotifier notifier = new RecordingNotifier();
        settings = new AtomicReference<>(Settings.defaults());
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
        ActivityTracker activity = new ActivityTracker(db, clock, () -> never, () -> false, tax::currentPeriod);
        PauseService pause = new PauseService(db, clock, notifier);
        assertTrue(citizenship.join(L).ok());
        assertTrue(citizenship.join(A).ok());
        offices.installLeader(L, clock.instant().plus(ofDays(60)));
        closer = new PeriodCloser(db, settings::get, tax, ledger, debts, activity, citizenship, offices, pause,
            notifier);
        closer.processDue();
        directory = new PlayerDirectory(db, clock);
        directory.seen(A, "Alice");
        directory.seen(B, "Bob");
        vault = new VaultEconomy(ledger, debts, directory, settings::get);
        legacy = new LegacyVaultEconomy(vault);
    }

    static BigDecimal bd(long n) { return BigDecimal.valueOf(n); }

    long bal(UUID who) { return ledger.balance(Ledger.account(who)); }

    long bal(String account) { return ledger.balance(account); }

    int cnt(String sql) { return db.tx(c -> TestDb.count(c, sql)); }

    void adminFundTreasury(long n) { ledger.mint(TREASURY, n, MoneyType.ADMIN_MINT, ADMIN, "test"); }

    void fund(UUID who, long n) { ledger.mint(Ledger.account(who), n, MoneyType.ADMIN_MINT, ADMIN, "test"); }

    @Test void depositComesFromTreasuryAndFailsWhenEmpty() {
        assertFalse(vault.deposit("Shop", A, bd(5)).transactionSuccess());
        assertEquals(0, bal(A));
        adminFundTreasury(20);
        assertTrue(vault.deposit("Shop", A, bd(5)).transactionSuccess());
        assertEquals(15, bal(TREASURY));
        assertEquals(5, bal(A));
        assertTrue(ledger.audit().ok());
    }

    @Test void depositRepaysDebtFirst() {
        adminFundTreasury(20);
        debts.add(A, "FINE", "x", 3);
        assertTrue(vault.deposit("Shop", A, bd(5)).transactionSuccess());
        assertEquals(2, bal(A));
        assertEquals(0, debts.owed(A));
        assertEquals(18, bal(TREASURY));
        assertTrue(ledger.audit().ok());
    }

    @Test void withdrawGoesToTreasury() {
        fund(A, 10);
        assertTrue(vault.withdraw("Shop", A, bd(4)).transactionSuccess());
        assertEquals(6, bal(A));
        assertEquals(4, bal(TREASURY));
        assertFalse(vault.withdraw("Shop", A, bd(7)).transactionSuccess());
        assertEquals(6, bal(A));
        assertTrue(vault.has("Shop", A, bd(6)));
        assertFalse(vault.has("Shop", A, bd(7)));
        assertEquals(1, cnt(
            "SELECT COUNT(*) FROM ledger WHERE type = 'VAULT_OUT' AND reason = 'Shop' AND actor IS NULL"));
        assertTrue(ledger.audit().ok());
    }

    @Test void unknownPlayerHasNoAccountToDepositToOrWithdrawFrom() {
        UUID stranger = new UUID(0, 77);
        adminFundTreasury(20);
        var in = vault.deposit("Shop", stranger, bd(5));
        assertFalse(in.transactionSuccess());
        assertEquals(VaultEconomy.UNKNOWN_PLAYER, in.errorMessage);
        assertEquals(0, bal(stranger));
        assertEquals(0, cnt("SELECT COUNT(*) FROM accounts WHERE id = '" + Ledger.account(stranger) + "'"),
            "no orphan account");
        var out = vault.withdraw("Shop", stranger, bd(1));
        assertFalse(out.transactionSuccess());
        assertEquals(VaultEconomy.UNKNOWN_PLAYER, out.errorMessage);
        assertFalse(vault.hasAccount(stranger));
        assertEquals(20, bal(TREASURY));
        assertTrue(ledger.audit().ok());
    }

    @Test void fractionalZeroAndNegativeRefused() {
        adminFundTreasury(20);
        for (String s : List.of("1.5", "0", "-1")) {
            var r = vault.deposit("X", A, new BigDecimal(s));
            assertFalse(r.transactionSuccess(), s);
            assertFalse(r.errorMessage.isEmpty(), s);
            assertFalse(vault.withdraw("X", A, new BigDecimal(s)).transactionSuccess(), s);
        }
        assertEquals(0, bal(A));
        assertTrue(vault.deposit("X", A, new BigDecimal("2.00")).transactionSuccess());
        assertEquals(2, bal(A));
    }

    @Test void legacyAndCurrentShareBalances() {
        adminFundTreasury(20);
        assertTrue(legacy.depositPlayer("alice", 5).transactionSuccess());
        assertEquals(5, bal(A));
        assertEquals(5.0, legacy.getBalance("Alice"));
        assertEquals(bd(5), vault.getBalance("X", A));
        assertTrue(vault.withdraw("X", A, bd(2)).transactionSuccess());
        assertEquals(3.0, legacy.getBalance("Alice"));
        assertTrue(legacy.has("Alice", 3));
        assertFalse(legacy.has("Alice", 4));
        assertTrue(legacy.withdrawPlayer("Alice", 3).transactionSuccess());
        assertFalse(legacy.withdrawPlayer("Alice", 1).transactionSuccess());
        assertFalse(legacy.depositPlayer("Alice", 1.5).transactionSuccess());
        assertTrue(legacy.hasAccount("Alice"));
        assertFalse(legacy.hasAccount("Nobody"));
        assertFalse(legacy.depositPlayer("Nobody", 1).transactionSuccess());
        assertFalse(legacy.hasBankSupport());
        assertTrue(ledger.audit().ok());
    }

    @Test void legacyAmbiguousNameFails() {
        directory.seen(new UUID(0, 4), "ALICE");
        adminFundTreasury(20);
        assertFalse(legacy.hasAccount("alice"));
        assertFalse(legacy.depositPlayer("alice", 5).transactionSuccess());
        assertFalse(legacy.withdrawPlayer("alice", 5).transactionSuccess());
        assertEquals(0, legacy.getBalance("alice"));
        assertEquals(20, bal(TREASURY));
    }

    @Test void formatUsesSingularAndPlural() {
        assertEquals("1 Credit", vault.format("X", bd(1)));
        assertEquals("12 Credits", vault.format("X", bd(12)));
        assertEquals("0 Credits", vault.format(bd(0)));
        assertEquals("2 Credits", vault.format("X", new BigDecimal("2.00")));
        assertEquals("100 Credits", vault.format(new BigDecimal("1E+2")));
        assertEquals("1 Credit", vault.format(new BigDecimal("1.0")));
        assertEquals("1.5 Credits", vault.format(new BigDecimal("1.5")));
        assertEquals("1 Credit", legacy.format(1.0));
        assertEquals("12 Credits", legacy.format(12.0));
        assertEquals("5 Credits", legacy.format(5.0));
        assertEquals("Credit", vault.defaultCurrencyNameSingular("X"));
        assertEquals("Credits", legacy.currencyNamePlural());
    }

    @Test void accountsAndCapabilities() {
        assertTrue(vault.hasAccount(A));
        assertFalse(vault.hasAccount(new UUID(0, 77)));
        assertTrue(vault.createAccount(new UUID(0, 77), "Ghost"));
        assertEquals("Alice", vault.getAccountName(A).orElseThrow());
        assertEquals(2, vault.getUUIDNameMap().size());
        assertEquals("Civics", vault.getName());
        assertEquals(0, vault.fractionalDigits("X"));
        assertFalse(vault.hasSharedAccountSupport());
        assertFalse(vault.hasMultiCurrencySupport());
        assertFalse(vault.createSharedAccount("X", new UUID(0, 5), "Co", A));
        assertEquals(net.milkbowl.vault.economy.EconomyResponse.ResponseType.NOT_IMPLEMENTED,
            legacy.createBank("b", "Alice").type);
    }

    @Timeout(15)
    @Test void concurrentVaultCallsDuringPeriodCloseKeepInvariant() {
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE tax_rates SET flat=1, wealth_bp=100, salary_leader=1"
                + " WHERE effective_period = 0")) {
                ps.executeUpdate();
            }
        });
        adminFundTreasury(1000);
        fund(A, 200);
        fund(L, 50);
        directory.seen(L, "Lena"); // Vault reaches known players only
        List<Thread> threads = new ArrayList<>();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
        UUID[] who = {A, B, L, A};
        java.util.concurrent.atomic.AtomicIntegerArray ok = new java.util.concurrent.atomic.AtomicIntegerArray(4);
        for (int t = 0; t < 4; t++) {
            int slot = t;
            UUID me = who[t];
            Thread th = new Thread(() -> {
                try {
                    for (int i = 0; i < 500; i++) {
                        if (i % 2 == 0) {
                            if (vault.deposit("Stress", me, bd(2)).transactionSuccess()) {
                                ok.incrementAndGet(slot);
                            }
                        } else if (vault.withdraw("Stress", me, bd(1)).transactionSuccess()) {
                            ok.incrementAndGet(slot);
                        }
                    }
                } catch (Throwable e) {
                    errors.add(e);
                }
            });
            th.setDaemon(true);
            threads.add(th);
        }
        long start = System.nanoTime();
        threads.forEach(Thread::start);
        int closes = 0;
        while (threads.stream().anyMatch(Thread::isAlive)) {
            assertTrue(System.nanoTime() - start < Duration.ofSeconds(10).toNanos(), "vault threads did not finish in 10 s");
            long period = tax.currentPeriod();
            db.run(c -> {
                try (var ps = c.prepareStatement("INSERT OR REPLACE INTO activity(uuid, period, seconds)"
                    + " VALUES(?,?,?)")) {
                    for (UUID u : List.of(A, L)) {
                        ps.setString(1, u.toString());
                        ps.setLong(2, period);
                        ps.setLong(3, 7200);
                        ps.executeUpdate();
                    }
                }
            });
            clock.advance(ofDays(7));
            closer.processDue();
            closes++;
        }
        for (Thread th : threads) {
            try {
                th.join(2000);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            assertFalse(th.isAlive(), "vault thread stuck: deadlock?");
        }
        assertTrue(errors.isEmpty(), () -> "worker failures: " + errors);
        assertTrue(closes > 0);
        for (int t = 0; t < 4; t++) {
            assertTrue(ok.get(t) > 0, "thread " + t + " never completed a call");
        }
        assertTrue(ledger.audit().ok());
        assertEquals(0, cnt("SELECT COUNT(*) FROM accounts WHERE balance < 0"));
    }
}
