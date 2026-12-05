package dev.fosse.civics.core.money;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.core.money.MoneyType.*;
import static dev.fosse.civics.storage.TestDb.count;
import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DebtServiceTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2);
    private Database db;
    private FakeClock clock;
    private Ledger ledger;
    private DebtService debts;
    private CitizenshipService citizenship;

    @BeforeEach
    void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        RecordingNotifier notifier = new RecordingNotifier();
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        citizenship = new CitizenshipService(db, clock, Settings.defaults(), notifier);
        citizenship.addBlocker(debts.blocker());
    }

    private int cnt(String sql) {
        return db.tx(c -> count(c, sql));
    }

    private static String acct(UUID u) {
        return Ledger.account(u);
    }

    private long remaining(String ref) {
        return db.tx(c -> {
            try (var ps = c.prepareStatement("SELECT remaining FROM debts WHERE origin_ref = ?")) {
                ps.setString(1, ref);
                try (var rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : -1;
                }
            }
        });
    }

    @Test void creditRepaysOldestDebtFirst() {
        debts.add(A, "TAX_FLAT", "p1", 30);
        clock.advance(ofDays(7));
        debts.add(A, "TAX_FLAT", "p2", 30);
        debts.creditMint(A, 40, DEPOSIT, A, "d");
        assertEquals(0, ledger.balance(acct(A)));
        assertEquals(40, ledger.balance(TREASURY));
        assertEquals(20, debts.owed(A));
        assertEquals(0, remaining("p1"));
        assertEquals(20, remaining("p2"));
        assertTrue(ledger.audit().ok());
    }

    @Test void creditBeyondDebtLeavesTheRest() {
        debts.add(A, "TAX_WEALTH", "p1", 30);
        debts.creditMint(A, 100, DEPOSIT, A, "d");
        assertEquals(70, ledger.balance(acct(A)));
        assertEquals(30, ledger.balance(TREASURY));
        assertEquals(0, debts.owed(A));
        assertEquals(1, cnt("SELECT COUNT(*) FROM ledger WHERE type = 'DEBT_REPAY'"));
    }

    @Test void creditWithoutDebtBooksNoRepayRow() {
        debts.creditMint(A, 100, DEPOSIT, A, "d");
        assertEquals(0, cnt("SELECT COUNT(*) FROM ledger WHERE type = 'DEBT_REPAY'"));
    }

    @Test void creditTransferMovesAndRepays() {
        ledger.mint(acct(B), 50, DEPOSIT, B, "d");
        debts.add(A, "TAX_FLAT", "p1", 10);
        assertTrue(debts.credit(acct(B), A, 25, PAYMENT, B, "p"));
        assertEquals(25, ledger.balance(acct(B)));
        assertEquals(15, ledger.balance(acct(A)));
        assertEquals(10, ledger.balance(TREASURY));
        assertEquals(0, debts.owed(A));
    }

    @Test void failedCreditChangesNothing() {
        debts.add(A, "TAX_FLAT", "p1", 10);
        assertFalse(debts.credit(acct(B), A, 25, PAYMENT, B, "p"));
        assertEquals(10, debts.owed(A));
        assertEquals(0, cnt("SELECT COUNT(*) FROM ledger"));
    }

    @Test void voluntaryRepayIsCapped() {
        debts.add(A, "TAX_FLAT", "p1", 30);
        ledger.mint(acct(A), 10, ADMIN_MINT, B, "x"); // minted directly: no auto repay
        Outcome o = debts.repay(A, 50);
        assertTrue(o.ok());
        assertEquals(0, ledger.balance(acct(A)));
        assertEquals(10, ledger.balance(TREASURY));
        assertEquals(20, debts.owed(A));
        assertEquals("10", o.args().get(0));
    }

    @Test void repayRefusals() {
        assertEquals("money.no-debt", debts.repay(A, 5).key());
        debts.add(A, "TAX_FLAT", "p1", 30);
        assertEquals("money.bad-amount", debts.repay(A, 0).key());
        assertEquals("money.insufficient", debts.repay(A, 5).key());
        assertEquals(30, debts.owed(A));
    }

    @Test void debtorsListsOnlyOwingPlayers() {
        debts.add(A, "TAX_FLAT", "p1", 30);
        debts.add(A, "TAX_FLAT", "p2", 5);
        debts.add(B, "TAX_FLAT", "p3", 7);
        debts.cancel("TAX_FLAT", "p3");
        assertEquals(Map.of(A, 35L), debts.debtors());
    }

    @Test void debtorCannotLeaveCitizenship() {
        citizenship.join(A);
        debts.add(A, "TAX_FLAT", "p1", 30);
        assertEquals("money.debt-blocks-leaving", citizenship.leave(A).key());
        assertTrue(citizenship.isCitizen(A));
        debts.cancel("TAX_FLAT", "p1");
        assertTrue(citizenship.leave(A).ok());
    }

    @Test void addRejectsNonPositive() {
        assertThrows(IllegalArgumentException.class, () -> debts.add(A, "TAX_FLAT", "p", 0));
    }
}
