package dev.fosse.civics.core.bank;

import static dev.fosse.civics.core.bank.BankFixture.A;
import static dev.fosse.civics.core.money.Ledger.ESCROW;
import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.bank.BankService.Quote;
import dev.fosse.civics.core.money.MoneyType;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class BankServiceTest {
    BankFixture f;
    BankService bank;
    FakeInventory inv;

    @BeforeEach void setUp() {
        f = new BankFixture();
        bank = f.bank;
        inv = new FakeInventory();
    }

    long bal(UUID who) {
        return f.bal(who);
    }

    long bal(String account) {
        return f.bal(account);
    }

    @Test void depositTurnsDiamondsIntoUnitsAtRate() {
        inv.set(5);
        Outcome o = bank.deposit(A, inv, 3);
        assertTrue(o.ok(), o.key());
        assertEquals(new Outcome(true, "bank.deposited", List.of("3", "30")), o);
        assertEquals(2, inv.plainDiamonds());
        assertEquals(2, inv.saved());
        assertEquals(30, bal(A));
        assertTrue(f.ledger.audit().ok());
        assertEquals(1, f.journalRows("DONE"));
        assertEquals(10, f.ledger.rate(), "first deposit locks the rate");
    }

    @Test void withdrawChargesFeeOnTop() {
        f.fund(A, 100);
        f.setFeeBp(1000);
        assertEquals(new Quote(5, 50, 5, 55), bank.quoteWithdraw(5));
        Outcome o = bank.withdraw(A, inv, 5);
        assertTrue(o.ok(), o.key());
        assertEquals(new Outcome(true, "bank.withdrawn", List.of("5", "50", "5")), o);
        assertEquals(5, inv.plainDiamonds());
        assertEquals(5, inv.saved());
        assertEquals(45, bal(A));
        assertEquals(5, bal(TREASURY));
        assertEquals(0, bal(ESCROW));
        assertTrue(f.ledger.audit().ok());
        assertEquals(1, f.journalRows("DONE"));
    }

    @Test void feeIsRoundedDown() {
        f.setFeeBp(333);
        assertEquals(new Quote(1, 10, 0, 10), bank.quoteWithdraw(1));
        assertEquals(new Quote(4, 40, 1, 41), bank.quoteWithdraw(4));
    }

    @Test void withdrawRefusedWhenInventoryFullAndNothingChanges() {
        f.fund(A, 100);
        inv.capacity(0);
        assertEquals("bank.inventory-full", bank.withdraw(A, inv, 1).key());
        assertEquals(100, bal(A));
        assertEquals(0, f.journalRows());
        assertEquals(0, inv.plainDiamonds());
    }

    @Test void withdrawRefusedWhenOnlyPartOfTheAmountFits() {
        f.fund(A, 100);
        inv.set(60);
        inv.capacity(64);
        assertEquals("bank.inventory-full", bank.withdraw(A, inv, 5).key());
        assertEquals(100, bal(A));
        assertEquals(60, inv.plainDiamonds());
        assertEquals(0, f.journalRows());
    }

    @Test void withdrawRefusedWhenBalanceCoversAmountButNotFee() {
        f.fund(A, 50);
        f.setFeeBp(1000);
        assertEquals("bank.insufficient", bank.withdraw(A, inv, 5).key());
        assertEquals(50, bal(A));
        assertEquals(0, bal(ESCROW));
        assertEquals(0, inv.plainDiamonds());
        assertEquals(0, f.journalRows());
    }

    @Test void depositMoreThanHeldRefused() {
        inv.set(5);
        // the menu showed 5, then two were moved away before Confirm: the port is read again at call time
        inv.removeDiamonds(2);
        assertEquals("bank.no-diamonds", bank.deposit(A, inv, 4).key());
        assertEquals(3, inv.plainDiamonds());
        assertEquals(0, bal(A));
        assertEquals(0, f.journalRows());
        assertEquals(0, f.ledger.rate(), "a refused deposit does not lock the rate");
    }

    @Test void withdrawReReadsRoomAtCallTime() {
        f.fund(A, 100);
        inv.capacity(64);
        inv.set(60); // inventory filled after the menu opened
        assertEquals("bank.inventory-full", bank.withdraw(A, inv, 5).key());
        assertEquals(100, bal(A));
    }

    @Test void badAmountsRefused() {
        inv.set(5);
        f.fund(A, 100);
        assertEquals("bank.bad-amount", bank.deposit(A, inv, 0).key());
        assertEquals("bank.bad-amount", bank.deposit(A, inv, -1).key());
        assertEquals("bank.bad-amount", bank.withdraw(A, inv, 0).key());
        assertEquals("bank.bad-amount", bank.withdraw(A, inv, -3).key());
        assertEquals(0, f.journalRows());
    }

    @Test void depositByDebtorRepaysDebt() {
        f.debts.add(A, "TAX_FLAT", "0", 20);
        inv.set(3);
        assertTrue(bank.deposit(A, inv, 3).ok());
        assertEquals(10, bal(A));
        assertEquals(20, bal(TREASURY));
        assertEquals(0, f.debts.owed(A));
        assertTrue(f.ledger.audit().ok());
    }

    @Test void lockedRateWinsOverLaterSettings() {
        inv.set(5);
        assertTrue(bank.deposit(A, inv, 1).ok());
        f.setSettingsRate(5);
        assertTrue(bank.deposit(A, inv, 1).ok());
        assertEquals(20, bal(A));
        assertEquals(new Quote(1, 10, 0, 10), bank.quoteWithdraw(1));
    }

    @Test void unlockedRateFollowsSettings() {
        f.setSettingsRate(7);
        assertEquals(new Quote(2, 14, 0, 14), bank.quoteWithdraw(2));
        inv.set(1);
        assertTrue(bank.deposit(A, inv, 1).ok());
        assertEquals(7, f.ledger.rate());
    }

    @Test void withdrawBeforeAnyDepositLocksTheRate() {
        f.fund(A, 100); // admin mint, no deposit yet
        assertTrue(bank.withdraw(A, inv, 1).ok());
        assertEquals(10, f.ledger.rate());
        f.setSettingsRate(5);
        assertEquals(new Quote(1, 10, 0, 10), bank.quoteWithdraw(1));
    }

    @Test void refusedWithdrawDoesNotLockTheRate() {
        f.fund(A, 5);
        assertEquals("bank.insufficient", bank.withdraw(A, inv, 1).key());
        assertEquals(0, f.ledger.rate());
    }

    @Test void diamondBackingHolds() {
        Random r = new Random(42);
        f.setFeeBp(500);
        inv.set(200);
        long in = 0;
        long out = 0;
        for (int i = 0; i < 300; i++) {
            int n = 1 + r.nextInt(20);
            if (r.nextBoolean()) {
                if (bank.deposit(A, inv, n).ok()) {
                    in += n;
                }
            } else if (bank.withdraw(A, inv, n).ok()) {
                out += n;
            }
            assertTrue(f.ledger.audit().ok());
            assertEquals(0, bal(ESCROW));
            assertEquals(f.worldSum(MoneyType.DEPOSIT) - f.worldSum(MoneyType.WITHDRAW), 10 * (in - out));
            assertEquals(200 - in + out, inv.plainDiamonds());
        }
        assertTrue(in > 0 && out > 0, "both directions exercised");
    }
}
