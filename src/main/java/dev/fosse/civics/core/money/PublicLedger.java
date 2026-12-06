package dev.fosse.civics.core.money;

import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * The public view of the ledger (E§2.2). Government and admin money is shown per person; wealth tax, bank fees
 * and debt repayments are shown as one aggregate per period and type so no payer is identifiable; private
 * movements (deposit, withdraw, payment) never appear. Aggregates count only rows that reached the Treasury, so a
 * voided withdrawal's fee (refunded to the player) is not public.
 */
public final class PublicLedger {
    /** @param who a player name, "Treasury", or "n payers" for aggregates. */
    public record Line(Instant at, String type, String who, long amount, String reason, boolean adminOverride) {}

    private final Database db;
    private final PlayerDirectory directory;

    public PublicLedger(Database db, PlayerDirectory directory) {
        this.db = db;
        this.directory = directory;
    }

    /** A line before its account is turned into a display name; {@code who} is an account id or a fixed text. */
    private record Raw(Instant at, String type, String who, boolean account, long amount, String reason,
                       boolean adminOverride) {}

    /**
     * Newest first. Skipped salaries appear with amount 0 and reason "skipped". Each source reads only its newest
     * {@code offset + limit} lines, and names are looked up only for the lines returned.
     */
    public List<Line> lines(int limit, int offset) {
        int skip = Math.max(offset, 0);
        int take = Math.max(limit, 0);
        if (take == 0) {
            return List.of();
        }
        int wanted = (int) Math.min((long) skip + take, Integer.MAX_VALUE);
        List<Raw> all = new ArrayList<>(db.tx(c -> {
            List<Raw> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT at, type, from_id, to_id, amount, reason FROM ledger"
                + " WHERE type IN ('TAX_FLAT','SALARY','GRANT','VAULT_IN','VAULT_OUT','ADMIN_MINT','ADMIN_BURN',"
                + "'FINE','COMPENSATION') ORDER BY at DESC, id DESC LIMIT ?")) {
                ps.setInt(1, wanted);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String type = rs.getString(2);
                        boolean receives = switch (type) {
                            case "SALARY", "GRANT", "VAULT_IN", "ADMIN_MINT", "COMPENSATION" -> true;
                            default -> false;
                        };
                        out.add(new Raw(Instant.ofEpochMilli(rs.getLong(1)), type, rs.getString(receives ? 4 : 3),
                            true, rs.getLong(5), rs.getString(6), type.startsWith("ADMIN_")));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT MAX(at) AS last, type, SUM(amount),"
                + " COUNT(DISTINCT CASE type WHEN 'BANK_FEE' THEN actor ELSE from_id END), period FROM ledger"
                + " WHERE type IN ('TAX_WEALTH','BANK_FEE','DEBT_REPAY') AND to_id = 'TREASURY'"
                + " GROUP BY period, type ORDER BY last DESC LIMIT ?")) {
                ps.setInt(1, wanted);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long payers = rs.getLong(4);
                        out.add(new Raw(Instant.ofEpochMilli(rs.getLong(1)), rs.getString(2),
                            payers + (payers == 1 ? " payer" : " payers"), false, rs.getLong(3),
                            "period " + rs.getLong(5), false));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, COALESCE(at, 0) AS at FROM skipped_salaries"
                + " ORDER BY at DESC, rowid DESC LIMIT ?")) {
                ps.setInt(1, wanted);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Raw(Instant.ofEpochMilli(rs.getLong(2)), "SALARY", rs.getString(1), true, 0,
                            "skipped", false));
                    }
                }
            }
            return out;
        }));
        all.sort(Comparator.comparing(Raw::at).reversed()); // stable: ties keep each source's newest-id-first order
        int from = Math.min(skip, all.size());
        int to = (int) Math.min((long) from + take, all.size());
        List<Line> page = new ArrayList<>(to - from);
        for (Raw r : all.subList(from, to)) {
            page.add(new Line(r.at(), r.type(), r.account() ? display(r.who()) : r.who(), r.amount(), r.reason(),
                r.adminOverride()));
        }
        return List.copyOf(page);
    }

    public long treasuryBalance() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM accounts WHERE id = ?")) {
                ps.setString(1, Ledger.TREASURY);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        });
    }

    private String display(String account) {
        if (Ledger.TREASURY.equals(account)) {
            return "Treasury";
        }
        try {
            return directory.name(UUID.fromString(account));
        } catch (IllegalArgumentException e) {
            return account;
        }
    }
}
