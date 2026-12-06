package dev.fosse.civics.core;

import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.activity.AfkSource;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.bank.FakeInventory;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.core.tax.TaxRates;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
import dev.fosse.civics.hook.vault.VaultEconomy;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.LongStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * E§2.3 / E§12: random operations across every money service, with the conservation invariants checked after each.
 */
class ConservationPropertyTest {
    static final int OPS = 2_000;
    static final int PLAYERS = 6;
    /** Diamonds each player starts with; the last two have none, so they are often broke at a close. */
    static final int[] START_DIAMONDS = {300, 300, 300, 300, 0, 0};
    static final UUID ADMIN = new UUID(0, 99);
    static final AtomicInteger SEEDS_RUN = new AtomicInteger();
    static final AtomicInteger SEEDS_WITH_DEBT = new AtomicInteger();
    static final AtomicInteger REPAYS = new AtomicInteger();

    enum Op {
        DEPOSIT, WITHDRAW, PAY, REPAY, SET_RATES, ADVANCE_AND_CLOSE, GRANT, VAULT_DEPOSIT, VAULT_WITHDRAW,
        ADMIN_ADJUST, JOIN_OR_LEAVE, MARK_ACTIVE, APPOINT_OR_DISMISS
    }

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 50);
    }

    @ParameterizedTest(name = "seed {0}")
    @MethodSource("seeds")
    void invariantsHoldAfterEveryOperation(long seed) {
        World w = new World(seed);
        EnumMap<Op, Integer> tookEffect = new EnumMap<>(Op.class);
        for (int i = 0; i < OPS; i++) {
            Op op = Op.values()[w.rnd.nextInt(Op.values().length)];
            try {
                if (w.apply(op)) {
                    tookEffect.merge(op, 1, Integer::sum);
                }
                w.check();
            } catch (Throwable t) {
                throw new AssertionError("seed " + seed + ", operation " + i + " (" + op + "): " + t, t);
            }
        }
        // guard against a run that passes only because everything was refused. Voluntary repay needs a debtor
        // holding money, which only an admin mint between a close and the next income gives: counted over all seeds.
        Set<Op> neverTookEffect = EnumSet.allOf(Op.class);
        neverTookEffect.removeAll(tookEffect.keySet());
        neverTookEffect.remove(Op.REPAY);
        assertEquals(Set.of(), neverTookEffect, "seed " + seed + " took effect: " + tookEffect);
        SEEDS_RUN.incrementAndGet();
        REPAYS.addAndGet(tookEffect.getOrDefault(Op.REPAY, 0));
        if (w.scalar("SELECT COUNT(*) FROM debts") > 0) {
            SEEDS_WITH_DEBT.incrementAndGet();
        }
    }

    @AfterAll static void debtPathsWereExercised() {
        if (SEEDS_RUN.get() == seeds().count()) { // only for the full run, not a single seed rerun
            assertTrue(SEEDS_WITH_DEBT.get() >= 25, "seeds where tax debt arose: " + SEEDS_WITH_DEBT.get());
            assertTrue(REPAYS.get() >= 10, "voluntary repayments that took effect: " + REPAYS.get());
        }
    }

    /** One fully wired economy, driven by one seeded random source. */
    static final class World {
        final Random rnd;
        final Database db = TestDb.fresh();
        final FakeClock clock = new FakeClock();
        final RecordingNotifier notifier = new RecordingNotifier();
        final AtomicReference<Settings> settings = new AtomicReference<>(Settings.defaults());
        final UUID[] players = new UUID[PLAYERS];
        final FakeInventory[] inventories = new FakeInventory[PLAYERS];
        final CitizenshipService citizenship;
        final OfficeService offices;
        final TaxService tax;
        final Ledger ledger;
        final DebtService debts;
        final PaymentService payments;
        final AdminMoney admin;
        final GrantService grants;
        final BankService bank;
        final PeriodCloser closer;
        final VaultEconomy vault;

        World(long seed) {
            rnd = new Random(seed);
            PlayerDirectory directory = new PlayerDirectory(db, clock);
            for (int i = 0; i < PLAYERS; i++) {
                players[i] = new UUID(0, i + 1);
                directory.seen(players[i], "P" + i);
                inventories[i] = new FakeInventory();
                inventories[i].set(START_DIAMONDS[i]);
            }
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
            payments = new PaymentService(ledger, debts, directory, notifier, settings::get);
            admin = new AdminMoney(ledger, debts, notifier);
            grants = new GrantService(ledger, debts, offices, directory, settings::get, notifier);
            bank = new BankService(db, clock, settings::get, ledger, debts, tax, notifier);
            AfkSource never = new AfkSource() {
                @Override public boolean isAfk(UUID player) { return false; }
                @Override public String describe() { return "never"; }
            };
            ActivityTracker activity = new ActivityTracker(db, clock, () -> never, () -> false, tax::currentPeriod);
            PauseService pause = new PauseService(db, clock, notifier);
            closer = new PeriodCloser(db, settings::get, tax, ledger, debts, activity, citizenship, offices, pause,
                notifier);
            vault = new VaultEconomy(ledger, debts, directory, settings::get);
            for (UUID p : players) {
                citizenship.join(p);
            }
            offices.installLeader(players[0], clock.instant().plus(ofDays(3650)));
            closer.processDue(); // first run: nothing closes (R5)
        }

        int who() {
            return rnd.nextInt(PLAYERS);
        }

        long amount(int max) {
            return 1 + rnd.nextInt(max);
        }

        /** Runs one operation; true when it took effect (a refusal is false and must change nothing). */
        boolean apply(Op op) {
            int i = who();
            UUID p = players[i];
            return switch (op) {
                case DEPOSIT -> bank.deposit(p, inventories[i], (int) amount(64)).ok();
                case WITHDRAW -> bank.withdraw(p, inventories[i], (int) amount(64)).ok();
                case PAY -> payments.pay(p, players[who()], spend(p)).ok();
                case REPAY -> {
                    // a debtor when there is one: repaying with no debt is only ever a refusal
                    List<UUID> debtors = List.copyOf(debts.debtors().keySet());
                    UUID payer = debtors.isEmpty() ? p : debtors.get(rnd.nextInt(debtors.size()));
                    yield debts.repay(payer, amount(300)).ok();
                }
                case SET_RATES -> {
                    Settings.Economy e = settings.get().economy();
                    TaxRates rates = new TaxRates(between(0, e.maxFlatTax()), (int) between(0, e.maxWealthBp()),
                        (int) between(0, e.maxBankFeeBp()), between(0, e.maxSalary()), between(0, e.maxSalary()),
                        between(0, e.maxSalary()));
                    // mostly the sitting Leader; sometimes anyone (a refusal, which must change nothing)
                    UUID setter = rnd.nextInt(4) == 0 ? p : offices.leader().orElse(p);
                    yield tax.set(setter, rates).ok();
                }
                case ADVANCE_AND_CLOSE -> {
                    clock.advance(Duration.ofMillis((long) (rnd.nextDouble() * ofDays(3).toMillis())));
                    long before = closedPeriods();
                    closer.processDue();
                    yield closedPeriods() > before;
                }
                case GRANT -> {
                    UUID granter = rnd.nextInt(4) == 0 ? p : offices.leader().orElse(p);
                    yield grants.grant(granter, players[who()], amount(300), "grant").ok();
                }
                case VAULT_DEPOSIT -> vault.deposit("Test", p, BigDecimal.valueOf(amount(300))).transactionSuccess();
                case VAULT_WITHDRAW -> vault.withdraw("Test", p, BigDecimal.valueOf(spend(p))).transactionSuccess();
                case ADMIN_ADJUST -> {
                    // an admin mint is never debt-first (Task 8), so minting to a debtor is how voluntary repay
                    // becomes possible: target one half the time there is one
                    List<UUID> debtors = List.copyOf(debts.debtors().keySet());
                    String account = rnd.nextInt(3) == 0 ? Ledger.TREASURY
                        : !debtors.isEmpty() && rnd.nextBoolean() ? debtors.get(rnd.nextInt(debtors.size())).toString()
                        : p.toString();
                    long delta = rnd.nextBoolean() ? amount(500)
                        : -(Ledger.TREASURY.equals(account) ? amount(500) : spend(UUID.fromString(account)));
                    yield admin.adjust(ADMIN, account, delta, "test").ok();
                }
                case JOIN_OR_LEAVE -> (citizenship.isCitizen(p) ? citizenship.leave(p) : citizenship.join(p)).ok();
                case MARK_ACTIVE -> {
                    markActive(p, (int) amount(120));
                    yield true;
                }
                case APPOINT_OR_DISMISS -> appointOrDismiss(p);
            };
        }

        long closedPeriods() {
            return scalar("SELECT COALESCE(last_closed_period, -1) FROM economy_meta WHERE id = 1");
        }

        /**
         * An amount a player tries to spend: up to 300, up to one more than their balance (an overdraft now and
         * then), or exactly their balance, so balances often hit zero and taxes then fall into debt.
         */
        long spend(UUID p) {
            long balance = ledger.balance(Ledger.account(p));
            return switch (rnd.nextInt(3)) {
                case 0 -> amount(300);
                case 1 -> between(1, balance + 1);
                default -> Math.max(1, balance);
            };
        }

        long between(long min, long max) {
            return min + (long) (rnd.nextDouble() * (max - min + 1));
        }

        void markActive(UUID p, int minutes) {
            db.run(c -> {
                try (var ps = c.prepareStatement("INSERT INTO activity(uuid, period, seconds) VALUES(?,?,?)"
                    + " ON CONFLICT(uuid, period) DO UPDATE SET seconds = seconds + excluded.seconds")) {
                    ps.setString(1, p.toString());
                    ps.setLong(2, tax.currentPeriod());
                    ps.setLong(3, minutes * 60L);
                    ps.executeUpdate();
                }
            });
        }

        boolean appointOrDismiss(UUID target) {
            Optional<UUID> leader = offices.leader();
            if (leader.isEmpty() || rnd.nextInt(20) == 0) {
                // a new Leader takes office (an election, in the real game)
                if (!citizenship.isCitizen(target)) {
                    return false;
                }
                offices.installLeader(target, clock.instant().plus(ofDays(3650)));
                return true;
            }
            Optional<Office> held = offices.officeOf(target);
            if (held.isPresent() && held.get() != Office.LEADER) {
                return offices.dismiss(leader.get(), target).ok();
            }
            return offices.appoint(leader.get(), target, rnd.nextBoolean() ? Office.JUDGE : Office.POLICE).ok();
        }

        void check() {
            Ledger.Audit audit = ledger.audit();
            assertTrue(audit.ok(), "audit " + audit);
            assertTrue(scalar("SELECT COALESCE(MIN(balance), 0) FROM accounts") >= 0, "negative balance");
            assertEquals(0, ledger.balance(Ledger.ESCROW), "escrow");
            assertTrue(scalar("SELECT COALESCE(MIN(remaining), 0) FROM debts") >= 0, "negative debt");
            long backed = scalar("SELECT COALESCE(SUM(amount), 0) FROM ledger WHERE type = '"
                + MoneyType.DEPOSIT.name() + "' AND from_id = 'WORLD'")
                - scalar("SELECT COALESCE(SUM(amount), 0) FROM ledger WHERE type = '"
                + MoneyType.WITHDRAW.name() + "' AND to_id = 'WORLD'");
            long netDiamonds = 0;
            for (int i = 0; i < PLAYERS; i++) {
                netDiamonds += START_DIAMONDS[i] - inventories[i].plainDiamonds();
            }
            assertEquals(ledger.rate() * netDiamonds, backed, "diamond backing (net diamonds " + netDiamonds + ")");
        }

        long scalar(String sql) {
            return db.tx(c -> {
                try (var s = c.createStatement(); var rs = s.executeQuery(sql)) {
                    rs.next();
                    return rs.getLong(1);
                }
            });
        }
    }
}
