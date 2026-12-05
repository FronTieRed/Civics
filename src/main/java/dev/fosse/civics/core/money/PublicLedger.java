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

    /** Newest first. Skipped salaries appear with amount 0 and reason "skipped". */
    public List<Line> lines(int limit, int offset) {
        List<Line> all = new ArrayList<>(db.tx(c -> {
            List<Line> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT at, type, from_id, to_id, amount, reason FROM ledger"
                + " WHERE type IN ('TAX_FLAT','SALARY','GRANT','VAULT_IN','VAULT_OUT','ADMIN_MINT','ADMIN_BURN',"
                + "'FINE','COMPENSATION') ORDER BY id DESC");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String type = rs.getString(2);
                    boolean receives = switch (type) {
                        case "SALARY", "GRANT", "VAULT_IN", "ADMIN_MINT", "COMPENSATION" -> true;
                        default -> false;
                    };
                    out.add(new Line(Instant.ofEpochMilli(rs.getLong(1)), type,
                        display(rs.getString(receives ? 4 : 3)), rs.getLong(5), rs.getString(6),
                        type.startsWith("ADMIN_")));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT MAX(at), type, SUM(amount),"
                + " COUNT(DISTINCT CASE type WHEN 'BANK_FEE' THEN actor ELSE from_id END), period FROM ledger"
                + " WHERE type IN ('TAX_WEALTH','BANK_FEE','DEBT_REPAY') AND to_id = 'TREASURY'"
                + " GROUP BY period, type");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Line(Instant.ofEpochMilli(rs.getLong(1)), rs.getString(2),
                        rs.getLong(4) + (rs.getLong(4) == 1 ? " payer" : " payers"), rs.getLong(3), "period " + rs.getLong(5), false));
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT s.uuid, COALESCE((SELECT MAX(at) FROM ledger l"
                + " WHERE l.period = s.period), 0) FROM skipped_salaries s ORDER BY s.rowid DESC");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Line(Instant.ofEpochMilli(rs.getLong(2)), "SALARY", display(rs.getString(1)), 0,
                        "skipped", false));
                }
            }
            return out;
        }));
        all.sort(Comparator.comparing(Line::at).reversed()); // stable: ties keep newest-id first
        int from = Math.min(Math.max(offset, 0), all.size());
        int to = (int) Math.min((long) from + Math.max(limit, 0), all.size());
        return List.copyOf(all.subList(from, to));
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
