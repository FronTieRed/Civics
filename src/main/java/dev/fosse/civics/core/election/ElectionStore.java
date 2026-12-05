package dev.fosse.civics.core.election;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL for {@link ElectionService}: the {@code elections}, {@code election_roll}, {@code candidates},
 * {@code votes_cast}, {@code tallies}, {@code petitions} and {@code petition_signatures} tables and the
 * recall cooldown of the {@code government} row. No rules live here; every method runs on the caller's
 * transaction.
 */
final class ElectionStore {
    static final String CLOSED = "CLOSED";

    /** One {@code elections} row. {@code closedAt} is null until the row is decided. */
    record Row(long id, String kind, ElectionPhase phase, int round, Instant openedAt, Instant deadline,
               boolean extended, Instant closedAt) {}

    /** One petitions row with its signatures in signing order. */
    record Petition(long id, boolean open, List<UUID> signers) {}

    // ---------------------------------------------------------------- elections

    private static final String ROW_COLUMNS = "id, kind, phase, round, opened_at, deadline, extended, closed_at";

    /** The newest row whose phase is not CLOSED. */
    Optional<Row> current(Connection c) throws SQLException {
        return one(c, "SELECT " + ROW_COLUMNS + " FROM elections WHERE phase <> ? ORDER BY id DESC LIMIT 1", CLOSED);
    }

    /** The newest row in TERM (under a running recall vote it is not the current row). */
    Optional<Row> latestTerm(Connection c) throws SQLException {
        return one(c, "SELECT " + ROW_COLUMNS + " FROM elections WHERE phase = ? ORDER BY id DESC LIMIT 1",
            ElectionPhase.TERM.name());
    }

    private Optional<Row> one(Connection c, String sql, String arg) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, arg);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                long closed = rs.getLong(8);
                Instant closedAt = rs.wasNull() ? null : Instant.ofEpochMilli(closed);
                return Optional.of(new Row(rs.getLong(1), rs.getString(2), ElectionPhase.valueOf(rs.getString(3)),
                    rs.getInt(4), Instant.ofEpochMilli(rs.getLong(5)), Instant.ofEpochMilli(rs.getLong(6)),
                    rs.getInt(7) != 0, closedAt));
            }
        }
    }

    /** Inserts a round-1 row and returns its id. */
    long insert(Connection c, String kind, ElectionPhase phase, Instant openedAt, Instant deadline)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO elections(kind, phase, round, opened_at, deadline, extended, closed_at, outcome) "
                    + "VALUES(?, ?, 1, ?, ?, 0, NULL, NULL)")) {
            ps.setString(1, kind);
            ps.setString(2, phase.name());
            ps.setLong(3, openedAt.toEpochMilli());
            ps.setLong(4, deadline.toEpochMilli());
            ps.executeUpdate();
        }
        return lastId(c);
    }

    void update(Connection c, long id, ElectionPhase phase, int round, Instant deadline) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE elections SET phase = ?, round = ?, deadline = ? WHERE id = ?")) {
            ps.setString(1, phase.name());
            ps.setInt(2, round);
            ps.setLong(3, deadline.toEpochMilli());
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    /** Sets a new deadline and marks the row as having used its one turnout extension. */
    void extend(Connection c, long id, ElectionPhase phase, Instant deadline) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE elections SET phase = ?, deadline = ?, extended = 1 WHERE id = ?")) {
            ps.setString(1, phase.name());
            ps.setLong(2, deadline.toEpochMilli());
            ps.setLong(3, id);
            ps.executeUpdate();
        }
    }

    /** Records the decision of a row that stays current (TERM or IDLE_NO_CANDIDATES). */
    void finish(Connection c, long id, ElectionPhase phase, Instant deadline, Instant closedAt, String outcome)
            throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE elections SET phase = ?, deadline = ?, closed_at = ?, outcome = ? WHERE id = ?")) {
            ps.setString(1, phase.name());
            ps.setLong(2, deadline.toEpochMilli());
            ps.setLong(3, closedAt.toEpochMilli());
            ps.setString(4, outcome);
            ps.setLong(5, id);
            ps.executeUpdate();
        }
    }

    /** Decides a row and retires it at once (a recall vote). */
    void closeDecided(Connection c, long id, Instant closedAt, String outcome) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE elections SET phase = ?, closed_at = ?, outcome = ? WHERE id = ?")) {
            ps.setString(1, CLOSED);
            ps.setLong(2, closedAt.toEpochMilli());
            ps.setString(3, outcome);
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    /** Retires an already-decided row (TERM / IDLE) without touching its decision. */
    void close(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE elections SET phase = ? WHERE id = ?")) {
            ps.setString(1, CLOSED);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** Closed (decided) rows, newest first: id, closed_at, outcome, final round. */
    record Closed(long id, Instant closedAt, String outcome, int round) {}

    List<Closed> closed(Connection c, int limit) throws SQLException {
        List<Closed> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, closed_at, outcome, round FROM elections WHERE closed_at IS NOT NULL "
                    + "ORDER BY closed_at DESC, id DESC LIMIT ?")) {
            ps.setInt(1, limit);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Closed(rs.getLong(1), Instant.ofEpochMilli(rs.getLong(2)), rs.getString(3),
                        rs.getInt(4)));
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- roll, candidates, ballots

    void addRoll(Connection c, long id, List<UUID> voters) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO election_roll(election_id, voter) VALUES(?, ?)")) {
            for (UUID voter : voters) {
                ps.setLong(1, id);
                ps.setString(2, voter.toString());
                ps.executeUpdate();
            }
        }
    }

    boolean onRoll(Connection c, long id, UUID voter) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM election_roll WHERE election_id = ? AND voter = ?")) {
            ps.setLong(1, id);
            ps.setString(2, voter.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    int rollSize(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM election_roll WHERE election_id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Adds a candidate, or re-activates one who withdrew (with the new statement). */
    void stand(Connection c, long id, UUID player, String statement) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO candidates(election_id, uuid, statement, withdrawn) VALUES(?, ?, ?, 0) "
                    + "ON CONFLICT(election_id, uuid) DO UPDATE SET statement = excluded.statement, withdrawn = 0")) {
            ps.setLong(1, id);
            ps.setString(2, player.toString());
            ps.setString(3, statement);
            ps.executeUpdate();
        }
    }

    void withdraw(Connection c, long id, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE candidates SET withdrawn = 1 WHERE election_id = ? AND uuid = ?")) {
            ps.setLong(1, id);
            ps.setString(2, player.toString());
            ps.executeUpdate();
        }
    }

    /** Standing (not withdrawn) candidates in standing order. */
    List<UUID> standing(Connection c, long id) throws SQLException {
        List<UUID> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT uuid FROM candidates WHERE election_id = ? AND withdrawn = 0 ORDER BY rowid")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(UUID.fromString(rs.getString(1)));
                }
            }
        }
        return out;
    }

    boolean isStanding(Connection c, long id, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM candidates WHERE election_id = ? AND uuid = ? AND withdrawn = 0")) {
            ps.setLong(1, id);
            ps.setString(2, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    Map<UUID, String> statements(Connection c, long id) throws SQLException {
        Map<UUID, String> out = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, statement FROM candidates WHERE election_id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(UUID.fromString(rs.getString(1)), rs.getString(2));
                }
            }
        }
        return out;
    }

    /** One secret ballot: who voted goes to votes_cast, the choice only increments its tally. */
    void castVote(Connection c, long id, int round, UUID voter, String choice) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO votes_cast(election_id, round, voter) VALUES(?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            ps.setString(3, voter.toString());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO tallies(election_id, round, choice, count) VALUES(?, ?, ?, 1) "
                    + "ON CONFLICT(election_id, round, choice) DO UPDATE SET count = count + 1")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            ps.setString(3, choice);
            ps.executeUpdate();
        }
    }

    boolean hasVoted(Connection c, long id, int round, UUID voter) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM votes_cast WHERE election_id = ? AND round = ? AND voter = ?")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            ps.setString(3, voter.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    int votesCast(Connection c, long id, int round) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM votes_cast WHERE election_id = ? AND round = ?")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Ensures every choice of the closing round has a tally row, so totals list zero counts too. */
    void zeroFill(Connection c, long id, int round, List<String> choices) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT OR IGNORE INTO tallies(election_id, round, choice, count) VALUES(?, ?, ?, 0)")) {
            for (String choice : choices) {
                ps.setLong(1, id);
                ps.setInt(2, round);
                ps.setString(3, choice);
                ps.executeUpdate();
            }
        }
    }

    /** Totals of one round, highest count first. */
    Map<String, Integer> tallies(Connection c, long id, int round) throws SQLException {
        Map<String, Integer> out = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT choice, count FROM tallies WHERE election_id = ? AND round = ? ORDER BY count DESC, choice")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- petitions

    /** The newest petition, open or not. */
    Optional<Petition> latestPetition(Connection c) throws SQLException {
        long id;
        boolean open;
        try (PreparedStatement ps = c.prepareStatement("SELECT id, open FROM petitions ORDER BY id DESC LIMIT 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            id = rs.getLong(1);
            open = rs.getInt(2) != 0;
        }
        List<UUID> signers = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT uuid FROM petition_signatures WHERE petition_id = ? ORDER BY rowid")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    signers.add(UUID.fromString(rs.getString(1)));
                }
            }
        }
        return Optional.of(new Petition(id, open, List.copyOf(signers)));
    }

    Optional<Petition> openPetition(Connection c) throws SQLException {
        return latestPetition(c).filter(Petition::open);
    }

    long insertPetition(Connection c, Instant startedAt) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO petitions(started_at, open) VALUES(?, 1)")) {
            ps.setLong(1, startedAt.toEpochMilli());
            ps.executeUpdate();
        }
        return lastId(c);
    }

    void sign(Connection c, long petitionId, UUID signer) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO petition_signatures(petition_id, uuid) VALUES(?, ?)")) {
            ps.setLong(1, petitionId);
            ps.setString(2, signer.toString());
            ps.executeUpdate();
        }
    }

    /** Closes every open petition. */
    void closePetitions(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE petitions SET open = 0 WHERE open = 1")) {
            ps.executeUpdate();
        }
    }

    // ---------------------------------------------------------------- government

    Optional<Instant> recallCooldownUntil(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT recall_cooldown_until FROM government WHERE id = 1");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return Optional.empty();
            }
            long until = rs.getLong(1);
            return rs.wasNull() ? Optional.empty() : Optional.of(Instant.ofEpochMilli(until));
        }
    }

    void setRecallCooldownUntil(Connection c, Instant until) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE government SET recall_cooldown_until = ? WHERE id = 1")) {
            ps.setLong(1, until.toEpochMilli());
            ps.executeUpdate();
        }
    }

    private static long lastId(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT last_insert_rowid()");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }
}
