package dev.fosse.civics.core.money;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.citizen.LeaveBlocker;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Debt records and the rule that every credit to a player repays that player's debt first, oldest first, in the
 * same transaction. A debt is a record, not money; it never enters the ledger invariant. Every credit to a player
 * anywhere must go through {@link #credit} or {@link #creditMint}.
 */
public final class DebtService {
    private final Database db;
    private final Clock clock;
    private final Ledger ledger;
    private final Notifier notifier;

    public DebtService(Database db, Clock clock, Ledger ledger, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.ledger = ledger;
        this.notifier = notifier;
    }

    /** Register this with {@code CitizenshipService.addBlocker}: a debtor cannot leave. */
    public LeaveBlocker blocker() {
        return citizen -> owed(citizen) > 0
            ? Optional.of(Outcome.fail("money.debt-blocks-leaving"))
            : Optional.empty();
    }

    public void add(UUID player, String origin, String originRef, long amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("debt must be positive");
        }
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO debts(uuid, origin, origin_ref, remaining, created_at) VALUES(?,?,?,?,?)")) {
                ps.setString(1, player.toString());
                ps.setString(2, origin);
                ps.setString(3, originRef);
                ps.setLong(4, amount);
                ps.setLong(5, clock.millis());
                ps.executeUpdate();
            }
        });
    }

    public long owed(UUID player) {
        return db.tx(c -> owedIn(c, player));
    }

    /** Every player who owes something, with the total. Visible to Police and the Leader only. */
    public Map<UUID, Long> debtors() {
        return db.tx(c -> {
            Map<UUID, Long> out = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, SUM(remaining) FROM debts"
                + " WHERE remaining > 0 GROUP BY uuid ORDER BY MIN(created_at), MIN(id)");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
                }
            }
            return out;
        });
    }

    /** Voluntary repayment: pays the smallest of the request, the debt and the balance. */
    public Outcome repay(UUID player, long amount) {
        if (amount <= 0) {
            return Outcome.fail("money.bad-amount");
        }
        return db.tx(c -> {
            long owed = owedIn(c, player);
            if (owed == 0) {
                return Outcome.fail("money.no-debt");
            }
            long pay = Math.min(amount, Math.min(owed, ledger.balance(Ledger.account(player))));
            if (pay <= 0) {
                return Outcome.fail("money.insufficient");
            }
            settle(c, player, pay, "voluntary repayment");
            return Outcome.ok("money.repaid", Long.toString(pay), Long.toString(owed - pay));
        });
    }

    /** Removes the debts of one origin (a pardoned fine, say). */
    public void cancel(String origin, String originRef) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM debts WHERE origin = ? AND origin_ref = ?")) {
                ps.setString(1, origin);
                ps.setString(2, originRef);
                ps.executeUpdate();
            }
        });
    }

    /** Moves money to a player, then repays their debt from it. False, and nothing changed, if the transfer fails. */
    public boolean credit(String from, UUID to, long amount, MoneyType type, UUID actor, String reason) {
        return db.tx(c -> {
            if (!ledger.transfer(from, Ledger.account(to), amount, type, actor, reason)) {
                return false;
            }
            repayFromCredit(c, to, amount);
            return true;
        });
    }

    /** Mints to a player (deposit or admin mint), then repays their debt from it. */
    public void creditMint(UUID to, long amount, MoneyType type, UUID actor, String reason) {
        db.run(c -> {
            ledger.mint(Ledger.account(to), amount, type, actor, reason);
            repayFromCredit(c, to, amount);
        });
    }

    private void repayFromCredit(Connection c, UUID player, long amount) throws SQLException {
        long owed = owedIn(c, player);
        long pay = Math.min(amount, owed);
        if (pay > 0) {
            settle(c, player, pay, "debt repayment");
            notifier.tell(player, "money.debt-repaid", Long.toString(pay), Long.toString(owed - pay));
        }
    }

    /** Moves pay to the treasury and reduces debts oldest first. Caller guarantees pay <= owed and <= balance. */
    private void settle(Connection c, UUID player, long pay, String reason) throws SQLException {
        if (!ledger.transfer(Ledger.account(player), Ledger.TREASURY, pay, MoneyType.DEBT_REPAY, player, reason)) {
            throw new IllegalStateException("debt repayment exceeds balance");
        }
        long left = pay;
        try (PreparedStatement sel = c.prepareStatement(
            "SELECT id, remaining FROM debts WHERE uuid = ? AND remaining > 0 ORDER BY created_at, id")) {
            sel.setString(1, player.toString());
            try (ResultSet rs = sel.executeQuery()) {
                while (rs.next() && left > 0) {
                    long take = Math.min(left, rs.getLong(2));
                    try (PreparedStatement up = c.prepareStatement(
                        "UPDATE debts SET remaining = remaining - ? WHERE id = ?")) {
                        up.setLong(1, take);
                        up.setLong(2, rs.getLong(1));
                        up.executeUpdate();
                    }
                    left -= take;
                }
            }
        }
    }

    private static long owedIn(Connection c, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
            "SELECT COALESCE(SUM(remaining), 0) FROM debts WHERE uuid = ?")) {
            ps.setString(1, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }
}
