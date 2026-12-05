package dev.fosse.civics.core.bank;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Deposits and withdrawals of plain diamonds, following E§4.3 step by step so that a crash at any point ends in
 * "happened" or "did not happen" once {@link #recover} has run. The inventory side and the database side are two
 * separate stores: each inventory change is saved before the database records it as done, and a journal row
 * committed before the inventory changes tells recovery which two counts are possible.
 *
 * <p>Main thread only. Inventory changes are made directly, never in an after-commit task.
 */
public final class BankService {
    /** What a withdrawal of {@code diamonds} costs: units plus fee. */
    public record Quote(int diamonds, long units, long fee, long total) {}

    static final String DEPOSIT = "deposit";
    static final String WITHDRAW = "withdraw";
    private static final String PENDING = "PENDING", DONE = "DONE", VOID = "VOID", DISPUTED = "DISPUTED";

    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final Ledger ledger;
    private final DebtService debts;
    private final TaxService tax;
    private final Notifier notifier;
    private final List<Consumer<JournalEntry>> disputeListeners = new CopyOnWriteArrayList<>();

    public BankService(Database db, Clock clock, Supplier<Settings> settings, Ledger ledger, DebtService debts,
                       TaxService tax, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.ledger = ledger;
        this.debts = debts;
        this.tax = tax;
        this.notifier = notifier;
    }

    /** Called after commit for every row that becomes DISPUTED; the plugin uses it to tell admins. */
    public void onDispute(Consumer<JournalEntry> listener) {
        disputeListeners.add(listener);
    }

    /** Units per diamond: the locked rate, or the configured one until the first deposit locks it (E§2.4). */
    public long rate() {
        long locked = ledger.rate();
        return locked > 0 ? locked : settings.get().economy().rate();
    }

    /** Fee = floor(units * fee% of the current tax period). Throws ArithmeticException past the long range. */
    public Quote quoteWithdraw(int diamonds) {
        if (diamonds < 0) {
            throw new IllegalArgumentException("diamonds must not be negative");
        }
        long units = Math.multiplyExact(diamonds, rate());
        long fee = Math.multiplyExact(units, (long) tax.ratesFor(tax.currentPeriod()).feeBp()) / 10_000;
        return new Quote(diamonds, units, fee, Math.addExact(units, fee));
    }

    public Outcome deposit(UUID player, InventoryPort inv, int diamonds) {
        if (diamonds <= 0) {
            return Outcome.fail("bank.bad-amount");
        }
        if (hasPending(player)) {
            return Outcome.fail("bank.recovery-pending");
        }
        long rate = rate();
        long units;
        try {
            units = Math.multiplyExact(diamonds, rate);
        } catch (ArithmeticException e) {
            return Outcome.fail("bank.bad-amount");
        }
        int before = inv.plainDiamonds();
        if (before < diamonds) {
            return Outcome.fail("bank.no-diamonds");
        }
        inv.save();                                                                   // step 1
        long id = db.tx(c -> {                                                        // step 2
            ledger.lockRate(rate);
            return insert(c, player, DEPOSIT, diamonds, units, 0, before);
        });
        try {
            inv.removeDiamonds(diamonds);                                             // step 3
            inv.save();
            db.run(c -> complete(c, entry(c, id), PENDING));                          // step 4
        } catch (RuntimeException e) {
            settleInProcess(player, inv, e, before, before - diamonds, diamonds);
            throw e;
        }
        return Outcome.ok("bank.deposited", Integer.toString(diamonds), Long.toString(units));
    }

    public Outcome withdraw(UUID player, InventoryPort inv, int diamonds) {
        if (diamonds <= 0) {
            return Outcome.fail("bank.bad-amount");
        }
        if (hasPending(player)) {
            return Outcome.fail("bank.recovery-pending");
        }
        Quote q;
        try {
            q = quoteWithdraw(diamonds);
        } catch (ArithmeticException e) {
            return Outcome.fail("bank.bad-amount");
        }
        // step 0: refuse before anything changes, on the state as it is now (not as the menu showed it)
        if (inv.roomForDiamonds() < diamonds) {
            return Outcome.fail("bank.inventory-full");
        }
        String account = Ledger.account(player);
        if (ledger.balance(account) < q.total()) {
            return Outcome.fail("bank.insufficient");
        }
        int before = inv.plainDiamonds();
        inv.save();                                                                   // step 1
        Long id = db.tx(c -> {                                                        // step 2
            if (ledger.balance(account) < q.total()) {
                return null;
            }
            ledger.lockRate(q.units() / diamonds);
            long row = insert(c, player, WITHDRAW, diamonds, q.units(), q.fee(), before);
            String why = "bank withdrawal #" + row;
            move(ledger.transfer(account, Ledger.ESCROW, q.units(), MoneyType.WITHDRAW, player, why));
            if (q.fee() > 0) {
                move(ledger.transfer(account, Ledger.ESCROW, q.fee(), MoneyType.BANK_FEE, player, why));
            }
            return row;
        });
        if (id == null) {
            return Outcome.fail("bank.insufficient");
        }
        try {
            inv.addDiamonds(diamonds);                                                // step 3
            inv.save();
            db.run(c -> complete(c, entry(c, id), PENDING));                          // step 4
        } catch (RuntimeException e) {
            settleInProcess(player, inv, e, before, before + diamonds, diamonds);
            throw e;
        }
        return Outcome.ok("bank.withdrawn", Integer.toString(diamonds), Long.toString(q.units()),
            Long.toString(q.fee()));
    }

    /**
     * E§4.3 recovery for one player, at login before they can act: each PENDING row, oldest first, is voided when
     * the loaded inventory shows the count before, completed when it shows the count after, and otherwise marked
     * DISPUTED with nothing moved. Makes no port call when nothing is pending.
     */
    public void recover(UUID player, InventoryPort inv) {
        for (JournalEntry e : rows("SELECT * FROM journal WHERE uuid = ? AND state = 'PENDING' ORDER BY id",
                player.toString())) {
            int count = inv.plainDiamonds();
            int after = DEPOSIT.equals(e.kind()) ? e.beforeCount() - e.diamonds() : e.beforeCount() + e.diamonds();
            String id = Long.toString(e.id());
            String n = Integer.toString(e.diamonds());
            if (count == e.beforeCount()) {
                db.run(c -> {
                    voidEntry(c, e, PENDING);
                    notifier.tell(player, "bank.recovered-voided", id, n);
                });
            } else if (count == after) {
                db.run(c -> {
                    complete(c, e, PENDING);
                    notifier.tell(player, "bank.recovered-completed", id, n);
                });
            } else {
                dispute(e, count, after);
            }
        }
    }

    /** True while the player has an unfinished bank action; deposit and withdraw are refused meanwhile. */
    public boolean hasPending(UUID player) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM journal WHERE uuid = ? AND state = 'PENDING' LIMIT 1")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    /** Every DISPUTED row, oldest first. */
    public List<JournalEntry> disputed() {
        return rows("SELECT * FROM journal WHERE state = 'DISPUTED' ORDER BY id");
    }

    /** {@code /civics admin journal <id> complete|void}: settles a DISPUTED row and records it publicly. */
    public Outcome resolve(UUID admin, long journalId, boolean complete) {
        return db.tx(c -> {
            JournalEntry e = entry(c, journalId);
            String id = Long.toString(journalId);
            if (e == null || !DISPUTED.equals(e.state())) {
                return Outcome.fail("bank.not-disputed", id);
            }
            String n = Integer.toString(e.diamonds());
            if (complete) {
                complete(c, e, DISPUTED);
                notifier.tell(e.player(), "bank.recovered-completed", id, n);
                notifier.record(RecordType.ADMIN, admin, "bank.resolved-completed-record", admin.toString(), id,
                    e.player().toString());
                return Outcome.ok("bank.resolved-completed", id);
            }
            voidEntry(c, e, DISPUTED);
            notifier.tell(e.player(), "bank.recovered-voided", id, n);
            notifier.record(RecordType.ADMIN, admin, "bank.resolved-voided-record", admin.toString(), id,
                e.player().toString());
            return Outcome.ok("bank.resolved-voided", id);
        });
    }

    // --- steps ---

    /**
     * Steps 3 or 4 failed while the server keeps running (a database or port error; a real crash never gets here).
     * The live inventory is the truth: save it so the file agrees, then settle the row against it at once. If that
     * fails too, undo the item change on the live inventory and save, so the row (still PENDING) meets the "before"
     * count at the next login and is voided. Failures here are added to {@code failure}, which the caller rethrows.
     */
    private void settleInProcess(UUID player, InventoryPort inv, RuntimeException failure, int before, int after,
                                 int diamonds) {
        try {
            inv.save();
            recover(player, inv);
            return;
        } catch (RuntimeException recoveryFailure) {
            failure.addSuppressed(recoveryFailure);
        }
        try {
            int now = inv.plainDiamonds();
            if (now == after && after < before && inv.roomForDiamonds() >= diamonds) {
                inv.addDiamonds(diamonds);    // a deposit's diamonds go back
            } else if (now == after && after > before) {
                inv.removeDiamonds(diamonds); // a withdrawal's diamonds are taken back
            }
            inv.save();
        } catch (RuntimeException undoFailure) {
            failure.addSuppressed(undoFailure);
        }
    }

    /** Step 4: the money side of a row whose inventory side is on disk. */
    private void complete(Connection c, JournalEntry e, String from) throws SQLException {
        mark(c, e.id(), from, DONE);
        String why = "bank " + e.kind() + " #" + e.id();
        if (DEPOSIT.equals(e.kind())) {
            debts.creditMint(e.player(), e.units(), MoneyType.DEPOSIT, e.player(), why);
            return;
        }
        move(ledger.burn(Ledger.ESCROW, e.units(), MoneyType.WITHDRAW, e.player(), why));
        if (e.fee() > 0) {
            move(ledger.transfer(Ledger.ESCROW, Ledger.TREASURY, e.fee(), MoneyType.BANK_FEE, e.player(), why));
        }
    }

    /**
     * The inventory never changed: a deposit leaves nothing to undo; a withdrawal gets its escrow back. The refund
     * is a plain transfer, not a credit through DebtService: it returns the player's own reserved money, which is
     * not income and so does not repay debt (ruling recorded in the task 7 report).
     */
    private void voidEntry(Connection c, JournalEntry e, String from) throws SQLException {
        mark(c, e.id(), from, VOID);
        if (WITHDRAW.equals(e.kind())) {
            String account = Ledger.account(e.player());
            String why = "bank withdraw #" + e.id() + " voided";
            move(ledger.transfer(Ledger.ESCROW, account, e.units(), MoneyType.WITHDRAW, e.player(), why));
            if (e.fee() > 0) {
                move(ledger.transfer(Ledger.ESCROW, account, e.fee(), MoneyType.BANK_FEE, e.player(), why));
            }
        }
    }

    private void dispute(JournalEntry e, int count, int after) {
        JournalEntry marked = db.tx(c -> {
            mark(c, e.id(), PENDING, DISPUTED);
            String id = Long.toString(e.id());
            notifier.tell(e.player(), "bank.disputed", id);
            notifier.record(RecordType.ADMIN, e.player(), "bank.disputed-record", id, e.player().toString(),
                e.kind(), Integer.toString(e.diamonds()), Integer.toString(count), Integer.toString(e.beforeCount()),
                Integer.toString(after));
            return entry(c, e.id());
        });
        for (Consumer<JournalEntry> l : disputeListeners) {
            l.accept(marked);
        }
    }

    // --- storage ---

    private long insert(Connection c, UUID player, String kind, int diamonds, long units, long fee, int before)
        throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO journal(uuid, kind, diamonds, units, fee,"
            + " before_count, state, at) VALUES(?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, player.toString());
            ps.setString(2, kind);
            ps.setInt(3, diamonds);
            ps.setLong(4, units);
            ps.setLong(5, fee);
            ps.setInt(6, before);
            ps.setString(7, PENDING);
            ps.setLong(8, clock.millis());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return keys.getLong(1);
            }
        }
    }

    /** Moves a row from one state to another; throws (rolling the step back) if it is no longer in {@code from}. */
    private static void mark(Connection c, long id, String from, String to) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE journal SET state = ? WHERE id = ? AND state = ?")) {
            ps.setString(1, to);
            ps.setLong(2, id);
            ps.setString(3, from);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("journal row " + id + " is not " + from);
            }
        }
    }

    /** A money movement the journal guarantees is covered; failure means the books are wrong, so roll back. */
    private static void move(boolean moved) {
        if (!moved) {
            throw new IllegalStateException("bank movement refused by the ledger");
        }
    }

    private static JournalEntry entry(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM journal WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    private List<JournalEntry> rows(String sql, String... args) {
        return db.tx(c -> {
            List<JournalEntry> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                for (int i = 0; i < args.length; i++) {
                    ps.setString(i + 1, args[i]);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(read(rs));
                    }
                }
            }
            return out;
        });
    }

    private static JournalEntry read(ResultSet rs) throws SQLException {
        return new JournalEntry(rs.getLong("id"), UUID.fromString(rs.getString("uuid")), rs.getString("kind"),
            rs.getInt("diamonds"), rs.getLong("units"), rs.getLong("fee"), rs.getInt("before_count"),
            rs.getString("state"), Instant.ofEpochMilli(rs.getLong("at")));
    }
}
