package dev.fosse.civics.core.money;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static dev.fosse.civics.core.money.MoneyType.*;
import static dev.fosse.civics.storage.TestDb.exec;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PublicLedgerTest {
    private static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), L = new UUID(0, 4);
    private Database db;
    private FakeClock clock;
    private Ledger ledger;
    private PublicLedger pub;

    @BeforeEach
    void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        ledger = new Ledger(db, clock);
        PlayerDirectory dir = new PlayerDirectory(db, clock);
        dir.seen(A, "Alice");
        dir.seen(B, "Bob");
        dir.seen(C, "Carol");
        dir.seen(L, "Lena");
        pub = new PublicLedger(db, dir);
    }

    private static String acct(UUID u) {
        return Ledger.account(u);
    }

    private void tick() {
        clock.advance(Duration.ofSeconds(1));
    }

    @Test void privateMovementsNeverAppear() {
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        ledger.transfer(acct(A), acct(B), 10, PAYMENT, A, "pay");
        ledger.burn(acct(A), 20, WITHDRAW, A, "w");
        assertTrue(pub.lines(50, 0).isEmpty());
    }

    @Test void wealthTaxFeesAndDebtRepaymentsAreAggregatedPerPeriod() {
        ledger.setPeriod(4);
        for (UUID u : List.of(A, B, C)) {
            ledger.mint(acct(u), 100, DEPOSIT, u, "d");
            tick();
        }
        ledger.transfer(acct(A), TREASURY, 5, TAX_WEALTH, null, "wealth");
        ledger.transfer(acct(B), TREASURY, 7, TAX_WEALTH, null, "wealth");
        ledger.transfer(acct(C), TREASURY, 9, TAX_WEALTH, null, "wealth");
        ledger.transfer(acct(A), TREASURY, 2, DEBT_REPAY, null, "repay");
        ledger.transfer(acct(A), TREASURY, 3, DEBT_REPAY, null, "repay");
        ledger.setPeriod(5);
        ledger.transfer(acct(A), TREASURY, 4, TAX_WEALTH, null, "wealth");

        List<PublicLedger.Line> lines = pub.lines(50, 0);
        assertEquals(3, lines.size());
        PublicLedger.Line w4 = lines.stream().filter(l -> l.type().equals("TAX_WEALTH") && l.amount() == 21)
            .findFirst().orElseThrow();
        assertEquals("3 payers", w4.who());
        PublicLedger.Line w5 = lines.stream().filter(l -> l.amount() == 4).findFirst().orElseThrow();
        assertEquals("1 payer", w5.who());
        PublicLedger.Line dr = lines.stream().filter(l -> l.type().equals("DEBT_REPAY")).findFirst().orElseThrow();
        assertEquals(5, dr.amount());
        assertEquals("1 payer", dr.who());
        assertFalse(w4.adminOverride());
        for (PublicLedger.Line l : lines) {
            for (String n : List.of("Alice", "Bob", "Carol", A.toString(), B.toString(), C.toString())) {
                assertFalse((l.who() + l.reason()).contains(n));
            }
        }
    }

    @Test void bankFeesCountOnlyWhatReachedTheTreasury() {
        ledger.setPeriod(2);
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        ledger.mint(acct(B), 100, DEPOSIT, B, "d");
        // Completed withdrawal by A: fee player -> ESCROW (step 2), ESCROW -> TREASURY (step 4).
        ledger.transfer(acct(A), Ledger.ESCROW, 3, BANK_FEE, A, "fee");
        ledger.transfer(Ledger.ESCROW, TREASURY, 3, BANK_FEE, A, "fee");
        // Voided withdrawal by B: the fee is refunded ESCROW -> player and never reaches the Treasury.
        ledger.transfer(acct(B), Ledger.ESCROW, 4, BANK_FEE, B, "fee");
        ledger.transfer(Ledger.ESCROW, acct(B), 4, BANK_FEE, B, "refund");
        // A second completed withdrawal by A.
        ledger.transfer(acct(A), Ledger.ESCROW, 2, BANK_FEE, A, "fee");
        ledger.transfer(Ledger.ESCROW, TREASURY, 2, BANK_FEE, A, "fee");

        // A completed withdrawal by a third player.
        ledger.mint(acct(C), 100, DEPOSIT, C, "d");
        ledger.transfer(acct(C), Ledger.ESCROW, 6, BANK_FEE, C, "fee");
        ledger.transfer(Ledger.ESCROW, TREASURY, 6, BANK_FEE, C, "fee");

        List<PublicLedger.Line> lines = pub.lines(50, 0);
        assertEquals(1, lines.size());
        assertEquals("BANK_FEE", lines.get(0).type());
        assertEquals(11, lines.get(0).amount());
        assertEquals("2 payers", lines.get(0).who());
        assertEquals(11, pub.treasuryBalance());
    }

    @Test void flatTaxSalaryGrantArePerPerson() {
        ledger.setPeriod(1);
        ledger.mint(acct(A), 100, DEPOSIT, A, "d");
        ledger.mint(TREASURY, 100, ADMIN_MINT, L, "seed");
        tick();
        ledger.transfer(acct(A), TREASURY, 10, TAX_FLAT, null, "flat");
        tick();
        ledger.transfer(TREASURY, acct(L), 6, SALARY, null, "salary");
        tick();
        ledger.transfer(TREASURY, acct(B), 8, GRANT, L, "grant");
        tick();
        long skippedAt = clock.millis();
        db.run(c -> exec(c, "INSERT INTO skipped_salaries(period, uuid, office, amount, at) VALUES(1, '" + C
            + "', 'JUDGE', 6, " + skippedAt + ")"));

        List<PublicLedger.Line> lines = pub.lines(50, 0);
        assertEquals(5, lines.size());
        assertTrue(lines.stream().anyMatch(l -> l.type().equals("TAX_FLAT") && l.who().equals("Alice")
            && l.amount() == 10));
        assertTrue(lines.stream().anyMatch(l -> l.type().equals("SALARY") && l.who().equals("Lena")
            && l.amount() == 6));
        assertTrue(lines.stream().anyMatch(l -> l.type().equals("GRANT") && l.who().equals("Bob")
            && l.amount() == 8));
        PublicLedger.Line seed = lines.stream().filter(l -> l.type().equals("ADMIN_MINT")).findFirst().orElseThrow();
        assertEquals("Treasury", seed.who());
        assertTrue(seed.adminOverride());
        PublicLedger.Line skipped = lines.stream().filter(l -> l.reason().equals("skipped")).findFirst().orElseThrow();
        assertEquals("Carol", skipped.who());
        assertEquals(0, skipped.amount());
        assertEquals(skippedAt, skipped.at().toEpochMilli());
        for (int i = 1; i < lines.size(); i++) {
            assertFalse(lines.get(i).at().isAfter(lines.get(i - 1).at()));
        }
    }

    @Test void vaultMovementsNameThePlayer() {
        ledger.mint(TREASURY, 100, ADMIN_MINT, L, "seed");
        ledger.mint(acct(B), 50, DEPOSIT, B, "d");
        tick();
        ledger.transfer(TREASURY, acct(A), 9, VAULT_IN, A, "in");
        tick();
        ledger.transfer(acct(B), TREASURY, 7, VAULT_OUT, B, "out");
        List<PublicLedger.Line> lines = pub.lines(50, 0);
        assertTrue(lines.stream().anyMatch(l -> l.type().equals("VAULT_IN") && l.who().equals("Alice")));
        assertTrue(lines.stream().anyMatch(l -> l.type().equals("VAULT_OUT") && l.who().equals("Bob")));
    }

    @Test void limitAndOffsetPage() {
        for (int i = 0; i < 4; i++) {
            ledger.mint(TREASURY, 1 + i, ADMIN_MINT, L, "m" + i);
            tick();
        }
        assertEquals(List.of("m3", "m2"), pub.lines(2, 0).stream().map(PublicLedger.Line::reason).toList());
        assertEquals(List.of("m1", "m0"), pub.lines(2, 2).stream().map(PublicLedger.Line::reason).toList());
        assertTrue(pub.lines(2, 9).isEmpty());
    }

    private void skipSalary(UUID who, String office) {
        long at = clock.millis();
        db.run(c -> exec(c, "INSERT INTO skipped_salaries(period, uuid, office, amount, at) VALUES(0, '" + who
            + "', '" + office + "', 5, " + at + ")"));
    }

    @Test void pagesAcrossPerPersonAggregateAndSkippedLines() {
        ledger.mint(acct(A), 1000, DEPOSIT, A, "d");
        ledger.mint(TREASURY, 1000, ADMIN_MINT, L, "seed");          // 1: per person
        tick();
        ledger.setPeriod(1);
        ledger.transfer(acct(A), TREASURY, 3, TAX_WEALTH, null, "w");  // 2: aggregate, period 1
        tick();
        skipSalary(B, "JUDGE");                                         // 3: skipped
        tick();
        ledger.transfer(TREASURY, acct(C), 8, GRANT, L, "grant");      // 4: per person
        tick();
        ledger.setPeriod(2);
        ledger.transfer(acct(A), TREASURY, 2, DEBT_REPAY, null, "r");  // 5: aggregate, period 2
        tick();
        skipSalary(L, "LEADER");                                        // 6: skipped
        tick();
        ledger.transfer(acct(A), TREASURY, 10, TAX_FLAT, null, "flat"); // 7: per person

        List<String> expected = List.of("TAX_FLAT Alice", "SALARY Lena", "DEBT_REPAY 1 payer", "GRANT Carol",
            "SALARY Bob", "TAX_WEALTH 1 payer", "ADMIN_MINT Treasury");
        java.util.function.Function<List<PublicLedger.Line>, List<String>> show =
            ls -> ls.stream().map(l -> l.type() + " " + l.who()).toList();
        assertEquals(expected, show.apply(pub.lines(50, 0)));
        for (int size = 1; size <= 3; size++) {
            List<String> paged = new java.util.ArrayList<>();
            for (int off = 0; off < expected.size(); off += size) {
                paged.addAll(show.apply(pub.lines(size, off)));
            }
            assertEquals(expected, paged, "page size " + size);
        }
        assertEquals(List.of("GRANT Carol", "SALARY Bob"), show.apply(pub.lines(2, 3)));
        assertTrue(pub.lines(0, 0).isEmpty());
        assertTrue(pub.lines(5, expected.size()).isEmpty());
        assertEquals(expected.size(), pub.lines(Integer.MAX_VALUE, 0).size());
        assertEquals(1, pub.lines(Integer.MAX_VALUE, expected.size() - 1).size());
    }
}
