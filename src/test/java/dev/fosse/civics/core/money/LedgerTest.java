package dev.fosse.civics.core.money;

import static dev.fosse.civics.core.money.MoneyType.*;
import static dev.fosse.civics.storage.TestDb.count;
import static dev.fosse.civics.storage.TestDb.exec;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LedgerTest {
    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private Database db;
    private Ledger ledger;

    @BeforeEach
    void setUp() {
        db = TestDb.fresh();
        ledger = new Ledger(db, new FakeClock());
    }

    private static String acct(UUID u) {
        return Ledger.account(u);
    }

    private int cnt(String sql) {
        return db.tx(c -> count(c, sql));
    }

    private int rows() {
        return db.tx(c -> count(c, "SELECT COUNT(*) FROM ledger"));
    }

    @Test void transferMovesExactlyAndRecordsOneRow() {
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        assertTrue(ledger.transfer(acct(A), acct(B), 30, PAYMENT, A, "p"));
        assertEquals(70, ledger.balance(acct(A)));
        assertEquals(30, ledger.balance(acct(B)));
        assertEquals(2, rows());
        assertTrue(ledger.audit().ok());
    }

    @Test void shortBalanceFailsWholly() {
        assertFalse(ledger.transfer(acct(A), acct(B), 1, PAYMENT, A, "p"));
        assertEquals(0, rows());
        assertEquals(0, ledger.balance(acct(B)));
    }

    @Test void zeroNegativeAndSelfRefused() {
        ledger.mint(acct(A), 10, DEPOSIT, A, "d");
        assertFalse(ledger.transfer(acct(A), acct(B), 0, PAYMENT, A, "p"));
        assertFalse(ledger.transfer(acct(A), acct(B), -5, PAYMENT, A, "p"));
        assertFalse(ledger.transfer(acct(A), acct(A), 5, PAYMENT, A, "p"));
        assertEquals(10, ledger.balance(acct(A)));
        assertEquals(1, rows());
    }

    @Test void mintRefusesToPushABalanceOverTheLimit() {
        assertThrows(IllegalArgumentException.class,
            () -> ledger.mint(acct(A), Long.MAX_VALUE, ADMIN_MINT, A, "x"));
        ledger.mint(acct(A), Ledger.MAX_BALANCE - 1, ADMIN_MINT, A, "x");
        assertThrows(IllegalArgumentException.class, () -> ledger.mint(acct(A), 2, DEPOSIT, A, "x"));
        assertEquals(Ledger.MAX_BALANCE - 1, ledger.balance(acct(A)));
        assertEquals(1, rows());
        ledger.mint(acct(A), 1, DEPOSIT, A, "x");
        assertTrue(ledger.audit().ok());
    }

    @Test void worldOnlyThroughMintAndBurn() {
        assertFalse(ledger.transfer(Ledger.WORLD, acct(A), 5, PAYMENT, A, "x"));
        ledger.mint(acct(A), 5, DEPOSIT, A, "d");
        assertFalse(ledger.transfer(acct(A), Ledger.WORLD, 5, PAYMENT, A, "x"));
        assertThrows(IllegalArgumentException.class, () -> ledger.mint(acct(A), 5, SALARY, A, "x"));
        assertThrows(IllegalArgumentException.class, () -> ledger.burn(acct(A), 5, TAX_FLAT, A, "x"));
        assertEquals(5, ledger.balance(acct(A)));
    }

    @Test void burnCannotExceedBalance() {
        ledger.mint(acct(A), 10, DEPOSIT, A, "d");
        assertFalse(ledger.burn(acct(A), 11, WITHDRAW, A, "w"));
        assertEquals(10, ledger.balance(acct(A)));
        assertTrue(ledger.burn(acct(A), 10, WITHDRAW, A, "w"));
        assertEquals(0, ledger.balance(acct(A)));
        assertTrue(ledger.audit().ok());
        assertEquals(10, ledger.audit().burned());
    }

    @Test void auditCatchesTampering() {
        ledger.mint(Ledger.TREASURY, 10, ADMIN_MINT, A, "m");
        assertTrue(ledger.audit().ok());
        db.run(c -> exec(c, "UPDATE accounts SET balance = balance + 1 WHERE id='TREASURY'"));
        assertFalse(ledger.audit().ok());
    }

    @Test void failedOuterTransactionUndoesTransfers() {
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        assertThrows(IllegalStateException.class, () -> db.run(c -> {
            assertTrue(ledger.transfer(acct(A), acct(B), 40, PAYMENT, A, "p"));
            throw new IllegalStateException("boom");
        }));
        assertEquals(100, ledger.balance(acct(A)));
        assertEquals(0, ledger.balance(acct(B)));
        assertEquals(1, rows());
    }

    @Test void rowsInOneOuterTxShareTxId() {
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        db.run(c -> {
            ledger.transfer(acct(A), acct(B), 10, PAYMENT, A, "1");
            ledger.transfer(acct(A), acct(B), 10, PAYMENT, A, "2");
        });
        ledger.transfer(acct(A), acct(B), 10, PAYMENT, A, "3");
        assertEquals(1, cnt(
            "SELECT COUNT(DISTINCT tx) FROM ledger WHERE reason IN ('1','2')"));
        assertEquals(3, cnt("SELECT COUNT(DISTINCT tx) FROM ledger"));
    }

    @Test void rateLocksOnFirstUseAndIgnoresLaterConfig() {
        assertEquals(0, ledger.rate());
        ledger.lockRate(10);
        ledger.lockRate(5);
        assertEquals(10, ledger.rate());
    }

    @Test void anyBalanceAndPeriodStamp() {
        assertFalse(ledger.anyBalance());
        ledger.setPeriod(7);
        ledger.mint(acct(A), 1, DEPOSIT, A, "d");
        assertTrue(ledger.anyBalance());
        assertEquals(7, cnt("SELECT period FROM ledger"));
    }
}
