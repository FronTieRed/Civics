package dev.fosse.civics.core.money;

import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.UUID;

/**
 * The single owner of every balance change. All state lives in the database; every operation is one
 * {@link Database#tx}, so it joins an enclosing transaction and rolls back with it. Rows written inside one outer
 * transaction share its tx id. Only {@link #mint} and {@link #burn} touch {@link #WORLD}.
 */
public final class Ledger {
    public static final String TREASURY = "TREASURY";
    public static final String ESCROW = "ESCROW";
    public static final String WORLD = "WORLD";
    /**
     * No mint may push a balance above this (10^15), far below the long range, so that the audit's sums (and SQLite,
     * which turns an overflowing integer sum into an error) stay exact.
     */
    public static final long MAX_BALANCE = 1_000_000_000_000_000L;

    /** balances = sum of all accounts; the books are sound when it equals minted - burned. */
    public record Audit(long balances, long minted, long burned) {
        public boolean ok() {
            return balances == minted - burned;
        }
    }

    private final Database db;
    private final Clock clock;
    private volatile long period;

    public Ledger(Database db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    public static String account(UUID player) {
        return player.toString();
    }

    /** Stamps later rows with this tax period. */
    public void setPeriod(long period) {
        this.period = period;
    }

    /** True for ESCROW and WORLD, accounts no admin or player action may address directly. */
    public static boolean isSystemAccount(String account) {
        return ESCROW.equals(account) || WORLD.equals(account);
    }

    /** 0 for an unknown account. */
    public long balance(String account) {
        return db.tx(c -> balanceIn(c, account));
    }

    public boolean transfer(String from, String to, long amount, MoneyType type, UUID actor, String reason) {
        if (amount <= 0 || from.equals(to) || WORLD.equals(from) || WORLD.equals(to)) {
            return false;
        }
        return db.tx(c -> {
            if (balanceIn(c, from) < amount) {
                return false;
            }
            adjust(c, from, -amount);
            adjust(c, to, amount);
            row(c, from, to, amount, type, actor, reason);
            return true;
        });
    }

    public void mint(String to, long amount, MoneyType type, UUID actor, String reason) {
        if (type != MoneyType.DEPOSIT && type != MoneyType.ADMIN_MINT) {
            throw new IllegalArgumentException("mint cannot use " + type);
        }
        if (amount <= 0 || WORLD.equals(to)) {
            throw new IllegalArgumentException("mint needs a positive amount to a real account");
        }
        if (amount > MAX_BALANCE) {
            throw new IllegalArgumentException("mint of " + amount + " is over the limit of " + MAX_BALANCE);
        }
        boolean minted = db.tx(c -> {
            if (balanceIn(c, to) > MAX_BALANCE - amount) {
                return false;
            }
            adjust(c, to, amount);
            row(c, WORLD, to, amount, type, actor, reason);
            return true;
        });
        if (!minted) {
            throw new IllegalArgumentException("mint would push " + to + " over the limit of " + MAX_BALANCE);
        }
    }

    public boolean burn(String from, long amount, MoneyType type, UUID actor, String reason) {
        if (type != MoneyType.WITHDRAW && type != MoneyType.ADMIN_BURN) {
            throw new IllegalArgumentException("burn cannot use " + type);
        }
        if (amount <= 0 || WORLD.equals(from)) {
            return false;
        }
        return db.tx(c -> {
            if (balanceIn(c, from) < amount) {
                return false;
            }
            adjust(c, from, -amount);
            row(c, from, WORLD, amount, type, actor, reason);
            return true;
        });
    }

    public Audit audit() {
        return db.tx(c -> new Audit(
            scalar(c, "SELECT COALESCE(SUM(balance), 0) FROM accounts"),
            scalar(c, "SELECT COALESCE(SUM(amount), 0) FROM ledger WHERE from_id = 'WORLD'"),
            scalar(c, "SELECT COALESCE(SUM(amount), 0) FROM ledger WHERE to_id = 'WORLD'")));
    }

    /**
     * Remembers the result of a startup audit. Returns true when the audit failed with figures other than the last
     * failure remembered, so that the same mismatch goes into the public record once, not at every start. A passing
     * audit forgets the last failure.
     */
    public boolean rememberAudit(Audit audit) {
        String figures = audit.ok() ? null : audit.balances() + "," + audit.minted() + "," + audit.burned();
        return db.tx(c -> {
            String last;
            try (PreparedStatement ps = c.prepareStatement("SELECT audit_mismatch FROM economy_meta WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                last = rs.next() ? rs.getString(1) : null;
            }
            if (java.util.Objects.equals(last, figures)) {
                return false;
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE economy_meta SET audit_mismatch = ? WHERE id = 1")) {
                ps.setString(1, figures);
                ps.executeUpdate();
            }
            return figures != null;
        });
    }

    /** The locked exchange rate (units per diamond), or 0 while none has been locked yet. */
    public long rate() {
        return db.tx(c -> scalar(c, "SELECT COALESCE(rate, 0) FROM economy_meta WHERE id = 1"));
    }

    /** Stores the rate only if none is stored yet; later calls change nothing. */
    public void lockRate(long rate) {
        if (rate <= 0) {
            throw new IllegalArgumentException("rate must be positive");
        }
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "UPDATE economy_meta SET rate = ? WHERE id = 1 AND rate IS NULL")) {
                ps.setLong(1, rate);
                ps.executeUpdate();
            }
        });
    }

    /**
     * Replaces the stored rate. Only legal while no account holds a balance (changing the rate under live money
     * would silently re-price it); returns false, changing nothing, otherwise. One transaction.
     */
    public boolean setRate(long rate) {
        if (rate <= 0) {
            throw new IllegalArgumentException("rate must be positive");
        }
        return db.tx(c -> {
            if (scalar(c, "SELECT COUNT(*) FROM accounts WHERE balance > 0") > 0) {
                return false;
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE economy_meta SET rate = ? WHERE id = 1")) {
                ps.setLong(1, rate);
                ps.executeUpdate();
            }
            return true;
        });
    }

    /** True while any account holds a non-zero balance. */
    public boolean anyBalance() {
        return db.tx(c -> scalar(c, "SELECT COUNT(*) FROM accounts WHERE balance > 0") > 0);
    }

    private static long scalar(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    private static long balanceIn(Connection c, String account) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM accounts WHERE id = ?")) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    private static void adjust(Connection c, String account, long delta) throws SQLException {
        // Two steps: an upsert would CHECK the proposed insert row first, which is negative for a debit.
        try (PreparedStatement ps = c.prepareStatement("UPDATE accounts SET balance = balance + ? WHERE id = ?")) {
            ps.setLong(1, delta);
            ps.setString(2, account);
            if (ps.executeUpdate() > 0) {
                return;
            }
        }
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO accounts(id, balance) VALUES(?, ?)")) {
            ps.setString(1, account);
            ps.setLong(2, delta);
            ps.executeUpdate();
        }
    }

    private void row(Connection c, String from, String to, long amount, MoneyType type, UUID actor, String reason)
        throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO ledger(tx, at, from_id, to_id, amount, type,"
            + " actor, reason, period) VALUES(?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, db.txId());
            ps.setLong(2, clock.millis());
            ps.setString(3, from);
            ps.setString(4, to);
            ps.setLong(5, amount);
            ps.setString(6, type.name());
            ps.setString(7, actor == null ? null : actor.toString());
            ps.setString(8, reason);
            ps.setLong(9, period);
            ps.executeUpdate();
        }
    }
}
