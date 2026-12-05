package dev.fosse.civics.core.bank;

import static dev.fosse.civics.core.bank.BankFixture.A;
import static dev.fosse.civics.core.bank.BankFixture.ADMIN;
import static dev.fosse.civics.core.bank.BankFixture.L;
import static dev.fosse.civics.core.money.Ledger.ESCROW;
import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.activity.AfkSource;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.bank.FakeInventory.SimulatedCrash;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.storage.TestDb;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class BankCrashTest {
    /** Port calls in one full run: count, save, remove, save. */
    static final int DEPOSIT_CALLS = 4;
    /** Port calls in one full run: room, count, save, add, save. */
    static final int WITHDRAW_CALLS = 5;
    static final int START_DIAMONDS = 10, N = 5;
    static final long START_BALANCE = 100, UNITS = 50, FEE = 5;

    BankFixture f;
    BankService bank;
    FakeInventory inv;

    @BeforeEach void setUp() {
        f = new BankFixture();
        bank = f.bank;
        inv = new FakeInventory();
        inv.set(START_DIAMONDS);
        f.fund(A, START_BALANCE);
        f.setFeeBp(1000);
    }

    record State(int diamonds, long balance, long treasury) {}

    State state() {
        return new State(inv.plainDiamonds(), f.bal(A), f.bal(TREASURY));
    }

    Outcome run(String kind) {
        return kind.equals("deposit") ? bank.deposit(A, inv, N) : bank.withdraw(A, inv, N);
    }

    static State after(String kind) {
        return kind.equals("deposit")
            ? new State(START_DIAMONDS - N, START_BALANCE + UNITS, 0)
            : new State(START_DIAMONDS + N, START_BALANCE - UNITS - FEE, FEE);
    }

    /** Diamond backing: minted by deposits minus burned by withdrawals == rate x net diamonds taken in. */
    void assertBacking() {
        assertEquals(10L * (START_DIAMONDS - inv.plainDiamonds()),
            f.worldSum(MoneyType.DEPOSIT) - f.worldSum(MoneyType.WITHDRAW));
    }

    static Stream<Arguments> crashPoints() {
        List<Arguments> out = new ArrayList<>();
        for (String kind : List.of("deposit", "withdraw")) {
            int calls = kind.equals("deposit") ? DEPOSIT_CALLS : WITHDRAW_CALLS;
            for (int n = 1; n <= calls; n++) {
                out.add(Arguments.of(kind, n, false));
                out.add(Arguments.of(kind, n, true));
            }
        }
        return out.stream();
    }

    @ParameterizedTest(name = "{0} crash at port call {1}, after its effect: {2}")
    @MethodSource("crashPoints")
    void crashAtEveryPortCallThenRecoverIsAllOrNothing(String kind, int n, boolean afterEffect) {
        State before = state();
        inv.failAfter(n, afterEffect);
        assertThrows(SimulatedCrash.class, () -> run(kind));
        inv.crash();

        bank.recover(A, inv);

        assertTrue(f.ledger.audit().ok());
        assertEquals(0, f.bal(ESCROW));
        assertFalse(bank.hasPending(A));
        assertEquals(0, f.journalRows("PENDING"));
        assertEquals(0, f.journalRows("DISPUTED"));
        State now = state();
        assertTrue(now.equals(before) || now.equals(after(kind)), "half-done state " + now);
        // only a crash after the last save reached disk leaves the inventory in the after state
        boolean lastSaveDone = afterEffect && n == (kind.equals("deposit") ? DEPOSIT_CALLS : WITHDRAW_CALLS);
        assertEquals(lastSaveDone ? after(kind) : before, now);
        assertBacking();
        if (now.equals(after(kind))) {
            assertTrue(f.notifier.toldKeys().contains("bank.recovered-completed"));
        } else if (f.journalRows() > 0) {
            assertTrue(f.notifier.toldKeys().contains("bank.recovered-voided"));
        }

        bank.recover(A, inv); // a second login changes nothing
        assertEquals(now, state());
        assertTrue(bank.deposit(A, inv, 1).ok(), "banking works again after recovery");
        assertTrue(bank.withdraw(A, inv, 1).ok(), "banking works again after recovery");
    }

    @Test void fullRunsUseTheCountedPortCalls() {
        assertTrue(bank.deposit(A, inv, N).ok());
        assertEquals(DEPOSIT_CALLS, inv.calls());
        inv.crash(); // resets the call counter; live == saved after a full run
        assertTrue(bank.withdraw(A, inv, N).ok());
        assertEquals(WITHDRAW_CALLS, inv.calls());
    }

    @Test void taxCloseBetweenCrashAndRecoveryCannotBreakAWithdrawal() {
        f.citizens();
        AfkSource never = new AfkSource() {
            @Override public boolean isAfk(UUID player) { return false; }
            @Override public String describe() { return "never"; }
        };
        ActivityTracker activity = new ActivityTracker(f.db, f.clock, () -> never, () -> false,
            f.tax::currentPeriod);
        PauseService pause = new PauseService(f.db, f.clock, f.notifier);
        PeriodCloser closer = new PeriodCloser(f.db, f.settings::get, f.tax, f.ledger, f.debts, activity,
            f.citizenship, f.offices, pause, f.notifier);
        closer.processDue(); // first run initialises the closed period (R5)

        inv.failAfter(WITHDRAW_CALLS, true); // diamonds added and saved, step 4 never ran
        assertThrows(SimulatedCrash.class, () -> bank.withdraw(A, inv, N));
        inv.crash();
        assertEquals(START_BALANCE - UNITS - FEE, f.bal(A));
        assertEquals(UNITS + FEE, f.bal(ESCROW));

        f.setWealthBp(10000); // 100% wealth tax (R6: raised Charter cap)
        f.db.run(c -> {
            try (var ps = c.prepareStatement("INSERT INTO activity(uuid, period, seconds) VALUES(?,?,?)")) {
                ps.setString(1, A.toString());
                ps.setLong(2, f.tax.currentPeriod());
                ps.setLong(3, 3600 * 10);
                ps.executeUpdate();
            }
        });
        f.clock.advance(ofDays(7));
        closer.processDue();
        assertEquals(0, f.bal(A), "the whole non-escrowed balance was taxed");
        assertEquals(START_BALANCE - UNITS - FEE, f.bal(TREASURY));
        assertEquals(UNITS + FEE, f.bal(ESCROW), "escrow is untouched by the close");

        bank.recover(A, inv);

        assertEquals(START_DIAMONDS + N, inv.plainDiamonds());
        assertEquals(0, f.bal(A));
        assertEquals(0, f.bal(ESCROW));
        assertEquals(START_BALANCE - UNITS, f.bal(TREASURY), "tax plus the fee");
        assertEquals(1, f.journalRows("DONE"));
        assertTrue(f.ledger.audit().ok());
        assertBacking();
        assertTrue(f.notifier.toldKeys().contains("bank.recovered-completed"));
    }

    // --- in-process failures: the server keeps running, the live inventory is the truth ---

    @ParameterizedTest(name = "{0}: port fails once at the save after the item change")
    @ValueSource(strings = {"deposit", "withdraw"})
    void inProcessFailureAfterTheItemChangeCompletesAgainstTheLiveInventory(String kind) {
        inv.failOnce(kind.equals("deposit") ? DEPOSIT_CALLS : WITHDRAW_CALLS);
        assertThrows(IllegalStateException.class, () -> run(kind));

        assertEquals(after(kind), state());
        assertEquals(inv.plainDiamonds(), inv.saved(), "the file agrees with the live inventory");
        assertEquals(1, f.journalRows("DONE"));
        assertFalse(bank.hasPending(A));
        assertEquals(0, f.bal(ESCROW));
        assertTrue(f.ledger.audit().ok());
        assertBacking();
    }

    @ParameterizedTest(name = "{0}: port fails once at the item change")
    @ValueSource(strings = {"deposit", "withdraw"})
    void inProcessFailureAtTheItemChangeVoids(String kind) {
        inv.failOnce(kind.equals("deposit") ? DEPOSIT_CALLS - 1 : WITHDRAW_CALLS - 1);
        assertThrows(IllegalStateException.class, () -> run(kind));

        assertEquals(new State(START_DIAMONDS, START_BALANCE, 0), state());
        assertEquals(1, f.journalRows("VOID"));
        assertEquals(0, f.bal(ESCROW));
        assertTrue(f.ledger.audit().ok());
        assertBacking();
    }

    @ParameterizedTest(name = "{0}: step 4 and its in-process recovery both fail in the database")
    @ValueSource(strings = {"deposit", "withdraw"})
    void failedStepFourAndFailedRecoveryUndoTheItemChange(String kind) {
        f.db.run(c -> TestDb.exec(c, "CREATE TRIGGER no_done BEFORE UPDATE ON journal WHEN NEW.state = 'DONE'"
            + " BEGIN SELECT RAISE(ABORT, 'disk full'); END"));

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> run(kind));
        assertTrue(e.getSuppressed().length > 0, "the recovery failure is kept with the original");

        State before = new State(START_DIAMONDS, START_BALANCE, 0);
        assertEquals(START_DIAMONDS, inv.plainDiamonds(), "item change undone on the live inventory");
        assertEquals(START_DIAMONDS, inv.saved(), "and saved");
        assertTrue(bank.hasPending(A), "the row waits for the next login");
        assertTrue(f.ledger.audit().ok());

        f.db.run(c -> TestDb.exec(c, "DROP TRIGGER no_done"));
        inv.crash(); // the player logs in again later
        bank.recover(A, inv);

        assertEquals(before, state());
        assertEquals(1, f.journalRows("VOID"));
        assertEquals(0, f.bal(ESCROW));
        assertTrue(f.ledger.audit().ok());
        assertBacking();
    }

    @Test void recoveryAfterAConfigRateChangeUsesTheRowsUnits() {
        inv.failAfter(DEPOSIT_CALLS, true); // removal saved, step 4 never ran
        assertThrows(SimulatedCrash.class, () -> bank.deposit(A, inv, N));
        assertEquals(10, f.ledger.rate(), "step 2 locked the rate");
        f.setSettingsRate(5);
        inv.crash();

        bank.recover(A, inv);

        assertEquals(after("deposit"), state());
        assertBacking();
        assertEquals(new BankService.Quote(1, 10, 1, 11), bank.quoteWithdraw(1));
    }

    @Test void unexpectedCountBecomesDisputedAndMovesNothing() {
        inv.failAfter(WITHDRAW_CALLS - 1); // crash before the diamonds were added: escrow taken, inventory as before
        assertThrows(SimulatedCrash.class, () -> bank.withdraw(A, inv, N));
        inv.setSaved(START_DIAMONDS + 2); // neither before (10) nor after (15)
        inv.crash();

        bank.recover(A, inv);

        assertEquals(1, f.journalRows("DISPUTED"));
        assertEquals(START_BALANCE - UNITS - FEE, f.bal(A));
        assertEquals(UNITS + FEE, f.bal(ESCROW), "nothing moves while disputed");
        assertEquals(START_DIAMONDS + 2, inv.plainDiamonds());
        assertTrue(f.ledger.audit().ok());
        assertEquals(1, f.disputes.size(), "admins told");
        JournalEntry e = f.disputes.get(0);
        assertEquals(List.of(e), bank.disputed());
        assertEquals("withdraw", e.kind());
        assertEquals(START_DIAMONDS, e.beforeCount());
        assertEquals("DISPUTED", e.state());
        assertTrue(f.notifier.records.stream().anyMatch(r -> r.type() == RecordType.ADMIN
            && r.key().equals("bank.disputed-record")), "public record written");
        assertTrue(f.notifier.toldKeys().contains("bank.disputed"));
        assertFalse(bank.hasPending(A), "a disputed row no longer blocks the player");

        Outcome o = bank.resolve(ADMIN, e.id(), false);
        assertTrue(o.ok(), o.key());
        assertEquals(START_BALANCE, f.bal(A), "void returns the escrow");
        assertEquals(0, f.bal(ESCROW));
        assertEquals(0, f.bal(TREASURY));
        assertEquals(1, f.journalRows("VOID"));
        assertTrue(f.ledger.audit().ok());
        assertTrue(f.notifier.records.stream().anyMatch(r -> r.type() == RecordType.ADMIN
            && r.actor().equals(ADMIN) && r.key().equals("bank.resolved-voided-record")));
        assertEquals("bank.resolved-voided", o.key());
        assertEquals(List.of(), bank.disputed());
        assertEquals("bank.not-disputed", bank.resolve(ADMIN, e.id(), true).key());
    }

    @Test void disputedWithdrawalCanBeCompletedByAnAdmin() {
        inv.failAfter(WITHDRAW_CALLS - 1);
        assertThrows(SimulatedCrash.class, () -> bank.withdraw(A, inv, N));
        inv.setSaved(0);
        inv.crash();
        bank.recover(A, inv);
        long id = bank.disputed().get(0).id();

        assertTrue(bank.resolve(ADMIN, id, true).ok());
        assertEquals(START_BALANCE - UNITS - FEE, f.bal(A));
        assertEquals(FEE, f.bal(TREASURY));
        assertEquals(0, f.bal(ESCROW));
        assertEquals(1, f.journalRows("DONE"));
        assertTrue(f.ledger.audit().ok());
    }

    @Test void disputedDepositCanBeCompletedOrVoided() {
        inv.failAfter(DEPOSIT_CALLS - 1);
        assertThrows(SimulatedCrash.class, () -> bank.deposit(A, inv, N));
        inv.setSaved(1);
        inv.crash();
        bank.recover(A, inv);
        assertEquals(START_BALANCE, f.bal(A));
        long id = bank.disputed().get(0).id();
        assertTrue(bank.resolve(ADMIN, id, true).ok());
        assertEquals(START_BALANCE + UNITS, f.bal(A));
        assertTrue(f.ledger.audit().ok());

        inv.failAfter(DEPOSIT_CALLS - 1);
        assertThrows(SimulatedCrash.class, () -> bank.deposit(A, inv, 1));
        inv.setSaved(7); // before 1, after 0
        inv.crash();
        bank.recover(A, inv);
        long second = bank.disputed().get(0).id();
        assertTrue(bank.resolve(ADMIN, second, false).ok());
        assertEquals(START_BALANCE + UNITS, f.bal(A), "a voided deposit mints nothing");
        assertEquals("bank.not-disputed", bank.resolve(ADMIN, 9999, false).key());
    }

    @Test void pendingRowBlocksNewBankActions() {
        inv.failAfter(2); // step 1 save of the deposit never happened, journal not yet written
        assertThrows(SimulatedCrash.class, () -> bank.deposit(A, inv, N));
        assertFalse(bank.hasPending(A));
        inv.crash();

        inv.failAfter(3); // the journal row is committed, the removal never ran
        assertThrows(SimulatedCrash.class, () -> bank.deposit(A, inv, N));
        inv.crash();
        assertTrue(bank.hasPending(A));
        assertEquals("bank.recovery-pending", bank.deposit(A, inv, 1).key());
        assertEquals("bank.recovery-pending", bank.withdraw(A, inv, 1).key());
        assertEquals(1, f.journalRows());

        bank.recover(A, inv);
        assertFalse(bank.hasPending(A));
        assertEquals(new State(START_DIAMONDS, START_BALANCE, 0), state());
        assertEquals(1, f.journalRows("VOID"));
        assertTrue(bank.deposit(A, inv, 1).ok());
    }

    @Test void recoverWithNothingPendingTouchesNothing() {
        bank.recover(A, inv);
        assertEquals(0, inv.calls());
        assertEquals(List.of(), f.notifier.toldKeys());
    }

    @Test void pendingRowsOfOtherPlayersAreLeftAlone() {
        UUID b = L;
        FakeInventory other = new FakeInventory();
        other.set(3);
        other.failAfter(3);
        assertThrows(SimulatedCrash.class, () -> bank.deposit(b, other, 2));
        other.crash();
        bank.recover(A, inv);
        assertTrue(bank.hasPending(b));
        bank.recover(b, other);
        assertFalse(bank.hasPending(b));
    }
}
