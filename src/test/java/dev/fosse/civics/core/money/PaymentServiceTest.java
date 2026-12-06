package dev.fosse.civics.core.money;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.core.money.MoneyType.*;
import static dev.fosse.civics.storage.TestDb.count;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PaymentServiceTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), STRANGER = new UUID(0, 3);
    private Database db;
    private Ledger ledger;
    private DebtService debts;
    private RecordingNotifier notifier;
    private PaymentService pay;

    @BeforeEach
    void setUp() {
        db = TestDb.fresh();
        FakeClock clock = new FakeClock();
        notifier = new RecordingNotifier();
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        PlayerDirectory dir = new PlayerDirectory(db, clock);
        dir.seen(A, "Alice");
        dir.seen(B, "Bob");
        pay = new PaymentService(ledger, debts, dir, notifier, Settings::defaults);
        ledger.mint(Ledger.account(A), 100, DEPOSIT, A, "d");
    }

    private int rows() {
        return db.tx(c -> count(c, "SELECT COUNT(*) FROM ledger"));
    }

    @Test void payMovesMoneyAndTellsRecipient() {
        Outcome o = pay.pay(A, B, 40);
        assertTrue(o.ok());
        assertEquals("money.paid", o.key());
        assertEquals(60, ledger.balance(Ledger.account(A)));
        assertEquals(40, ledger.balance(Ledger.account(B)));
        assertEquals(List.of("money.received"), notifier.toldKeys());
        assertEquals(B, notifier.tells.get(0).to());
        assertEquals(List.of("40 Credits", A.toString()), notifier.tells.get(0).args());
        assertEquals(List.of("1 Credit", B.toString()), pay.pay(A, B, 1).args());
    }

    @Test void payOfflineRecipientStoresInboxAndRepaysTheirDebt() {
        debts.add(B, "TAX_FLAT", "p1", 15);
        assertTrue(pay.pay(A, B, 40).ok());
        assertEquals(25, ledger.balance(Ledger.account(B)));
        assertEquals(15, ledger.balance(TREASURY));
        assertEquals(0, debts.owed(B));
        // The Notifier stores the message for an offline recipient.
        assertTrue(notifier.tells.stream().anyMatch(t -> t.to().equals(B) && t.key().equals("money.received")));
        assertTrue(ledger.audit().ok());
    }

    @Test void payRefusals() {
        int before = rows();
        assertEquals("money.pay-self", pay.pay(A, A, 5).key());
        assertEquals("money.pay-unknown", pay.pay(A, STRANGER, 5).key());
        assertEquals("money.bad-amount", pay.pay(A, B, 0).key());
        assertEquals("money.bad-amount", pay.pay(A, B, -3).key());
        assertEquals("money.insufficient", pay.pay(A, B, 101).key());
        assertEquals(before, rows());
        assertTrue(notifier.tells.isEmpty());
    }

    @Test void payerNeverLearnsRecipientBalanceOrDebt() {
        debts.add(B, "TAX_FLAT", "p1", 15);
        ledger.mint(Ledger.account(B), 777, ADMIN_MINT, B, "x");
        Outcome o = pay.pay(A, B, 40);
        assertEquals(List.of("40 Credits", B.toString()), o.args());
        assertTrue(notifier.tells.stream().noneMatch(t -> t.to().equals(A)));
    }
}
