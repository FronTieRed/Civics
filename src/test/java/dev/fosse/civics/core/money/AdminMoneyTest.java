package dev.fosse.civics.core.money;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.storage.TestDb.count;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AdminMoneyTest {
    private static final UUID ADMIN = new UUID(0, 9), A = new UUID(0, 1);
    private Database db;
    private Ledger ledger;
    private DebtService debts;
    private RecordingNotifier notifier;
    private AdminMoney admin;

    @BeforeEach
    void setUp() {
        db = TestDb.fresh();
        FakeClock clock = new FakeClock();
        notifier = new RecordingNotifier();
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        admin = new AdminMoney(ledger, debts, notifier);
    }

    private int rows(String where) {
        return db.tx(c -> count(c, "SELECT COUNT(*) FROM ledger WHERE " + where));
    }

    @Test void mintAndBurnAreMarkedAndRecorded() {
        assertTrue(admin.adjust(ADMIN, A.toString(), 50, "event prize").ok());
        assertEquals(50, ledger.balance(A.toString()));
        assertEquals(1, rows("type = 'ADMIN_MINT' AND to_id = '" + A + "' AND reason = 'event prize'"));
        assertTrue(admin.adjust(ADMIN, A.toString(), -20, "correction").ok());
        assertEquals(30, ledger.balance(A.toString()));
        assertEquals(1, rows("type = 'ADMIN_BURN' AND from_id = '" + A + "' AND amount = 20"));
        assertEquals(2, notifier.records.size());
        assertTrue(notifier.records.stream().allMatch(r -> r.type() == RecordType.ADMIN && r.actor().equals(ADMIN)));
        assertTrue(ledger.audit().ok());
    }

    @Test void mintIsNeverTakenByDebt() {
        debts.add(A, "TAX_FLAT", "p1", 15);
        assertTrue(admin.adjust(ADMIN, A.toString(), 40, "grant").ok());
        assertEquals(40, ledger.balance(A.toString()));
        assertEquals(15, debts.owed(A));
    }

    @Test void burnAboveBalanceRefused() {
        admin.adjust(ADMIN, A.toString(), 10, "x");
        int before = rows("1=1");
        Outcome o = admin.adjust(ADMIN, A.toString(), -11, "too much");
        assertFalse(o.ok());
        assertEquals("admin.burn-too-large", o.key());
        assertEquals(10, ledger.balance(A.toString()));
        assertEquals(before, rows("1=1"));
    }

    @Test void reasonRequired() {
        assertEquals("admin.reason-required", admin.adjust(ADMIN, A.toString(), 10, "").key());
        assertEquals("admin.reason-required", admin.adjust(ADMIN, A.toString(), 10, "  ").key());
        assertEquals("admin.reason-required", admin.adjust(ADMIN, A.toString(), 10, null).key());
        assertEquals(0, rows("1=1"));
        assertTrue(notifier.records.isEmpty());
    }

    @Test void treasuryCanBeAdjusted() {
        assertTrue(admin.adjust(ADMIN, TREASURY, 100, "seed").ok());
        assertEquals(100, ledger.balance(TREASURY));
        assertTrue(admin.adjust(ADMIN, TREASURY, -40, "trim").ok());
        assertEquals(60, ledger.balance(TREASURY));
    }

    @Test void amountsPastTheBalanceLimitAreRefused() {
        long max = Ledger.MAX_BALANCE;
        for (long delta : new long[] {max + 1, Long.MAX_VALUE, -(max + 1), Long.MIN_VALUE}) {
            Outcome o = admin.adjust(ADMIN, A.toString(), delta, "huge");
            assertEquals("admin.amount-too-large", o.key(), "delta " + delta);
        }
        assertTrue(admin.adjust(ADMIN, A.toString(), max - 5, "big").ok());
        assertEquals("admin.amount-too-large", admin.adjust(ADMIN, A.toString(), 6, "one more").key());
        assertTrue(admin.adjust(ADMIN, A.toString(), 5, "exactly the limit").ok());
        assertEquals(max, ledger.balance(A.toString()));
        assertEquals(2, rows("1=1"));
        assertTrue(ledger.audit().ok(), "the audit still sums without overflow");
    }

    @Test void escrowWorldAndGarbageRefused() {
        assertEquals("admin.account-refused", admin.adjust(ADMIN, Ledger.ESCROW, 5, "x").key());
        assertEquals("admin.account-refused", admin.adjust(ADMIN, Ledger.WORLD, 5, "x").key());
        assertEquals("admin.bad-account", admin.adjust(ADMIN, "nobody", 5, "x").key());
        assertEquals("admin.bad-amount", admin.adjust(ADMIN, A.toString(), 0, "x").key());
        assertEquals(0, rows("1=1"));
    }

    @Test void rateChangeOnlyWhenAllBalancesZero() {
        assertEquals(0, ledger.rate());
        assertTrue(admin.changeRate(ADMIN, 100).ok());
        assertEquals(100, ledger.rate());
        assertEquals("admin.rate-bad", admin.changeRate(ADMIN, 0).key());
        assertEquals("admin.rate-bad", admin.changeRate(ADMIN, -5).key());
        admin.adjust(ADMIN, A.toString(), 10, "x");
        Outcome o = admin.changeRate(ADMIN, 200);
        assertFalse(o.ok());
        assertEquals("admin.rate-locked", o.key());
        assertEquals(100, ledger.rate());
        admin.adjust(ADMIN, A.toString(), -10, "x");
        assertTrue(admin.changeRate(ADMIN, 200).ok());
        assertEquals(200, ledger.rate());
    }
}
