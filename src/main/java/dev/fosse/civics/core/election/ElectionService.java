package dev.fosse.civics.core.election;

import static dev.fosse.civics.core.election.ElectionPhase.IDLE_NO_CANDIDATES;
import static dev.fosse.civics.core.election.ElectionPhase.NOMINATIONS;
import static dev.fosse.civics.core.election.ElectionPhase.RUNOFF;
import static dev.fosse.civics.core.election.ElectionPhase.TERM;
import static dev.fosse.civics.core.election.ElectionPhase.VOTING;
import static dev.fosse.civics.core.election.ElectionPhase.VOTING_EXTENDED;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * The deadline-driven election cycle (spec section 4.1, G1-G8).
 *
 * <p>Storage: each election is one {@code elections} row. The row of the current cycle step has its
 * {@link ElectionPhase} name in {@code phase}; a superseded row has {@value #CLOSED}. A decided row stays
 * current in {@code TERM} (deadline = term end) and an undecided one in {@code IDLE_NO_CANDIDATES}
 * (deadline = reopen time) until the next nominations open in a new row with a fresh roll. No current row
 * means {@code NONE}. Ballots are secret: {@code votes_cast} says who voted, {@code tallies} counts per
 * choice, nothing links the two (spec section 3.3).
 */
public final class ElectionService {
    public static final String YES = "YES";
    public static final String NO = "NO";
    static final String KIND_LEADER = "LEADER";
    static final String CLOSED = "CLOSED";
    static final String OUTCOME_NO_CANDIDATES = "NO_CANDIDATES";
    static final String OUTCOME_NO_VOTES = "NO_VOTES";
    static final String OUTCOME_REJECTED = "REJECTED";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");

    /** A closed election: {@code outcome} is the winner's UUID string or a NO_CANDIDATES/NO_VOTES/REJECTED reason. */
    public record Result(long id, Instant closedAt, String outcome, Map<String, Integer> totals) {
        public Result {
            totals = Collections.unmodifiableMap(new LinkedHashMap<>(totals));
        }
    }

    private record Row(long id, String kind, ElectionPhase phase, int round, Instant deadline) {}

    private final Database db;
    private final Clock clock;
    private final Settings settings;
    private final CitizenshipService citizenship;
    private final OfficeService offices;
    @SuppressWarnings("unused") // Task 9: absence rule
    private final PlayerDirectory directory;
    private final Notifier notifier;
    private final RandomGenerator random;

    public ElectionService(Database db, Clock clock, Settings settings, CitizenshipService citizenship,
                           OfficeService offices, PlayerDirectory directory, Notifier notifier,
                           RandomGenerator random) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.citizenship = citizenship;
        this.offices = offices;
        this.directory = directory;
        this.notifier = notifier;
        this.random = random;
        citizenship.addBlocker(this::blockLeave);
    }

    // ---------------------------------------------------------------- actions

    /** Opens the very first nominations. Only possible while no election exists. */
    public Outcome openFirst(UUID admin) {
        return db.tx(c -> {
            if (current(c).isPresent()) {
                return Outcome.fail("election.already-started");
            }
            long id = openNominations(c, clock.instant());
            notifier.record(RecordType.ADMIN, admin, "election.opened-by-admin", String.valueOf(id));
            return Outcome.ok("election.opened", String.valueOf(id));
        });
    }

    public Outcome stand(UUID player, String statement) {
        processDue();
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            if (cur.isEmpty() || cur.get().phase() != NOMINATIONS) {
                return Outcome.fail("election.not-nominations");
            }
            if (!citizenship.isCitizen(player)) {
                return Outcome.fail("citizen.not");
            }
            if (citizenship.isAlt(player)) {
                return Outcome.fail("election.is-alt");
            }
            String text = statement == null ? "" : statement.strip();
            if (text.length() > settings.statementMax()) {
                return Outcome.fail("election.statement-too-long", String.valueOf(settings.statementMax()));
            }
            long id = cur.get().id();
            if (isStanding(c, id, player)) {
                return Outcome.fail("election.already-candidate");
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO candidates(election_id, uuid, statement, withdrawn) VALUES(?, ?, ?, 0) "
                        + "ON CONFLICT(election_id, uuid) DO UPDATE SET statement = excluded.statement, withdrawn = 0")) {
                ps.setLong(1, id);
                ps.setString(2, player.toString());
                ps.setString(3, text);
                ps.executeUpdate();
            }
            return Outcome.ok("election.standing");
        });
    }

    public Outcome withdraw(UUID player) {
        processDue();
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            if (cur.isEmpty() || cur.get().phase() != NOMINATIONS) {
                return Outcome.fail("election.withdraw-closed");
            }
            long id = cur.get().id();
            if (!isStanding(c, id, player)) {
                return Outcome.fail("election.not-candidate");
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE candidates SET withdrawn = 1 WHERE election_id = ? AND uuid = ?")) {
                ps.setLong(1, id);
                ps.setString(2, player.toString());
                ps.executeUpdate();
            }
            return Outcome.ok("election.withdrawn");
        });
    }

    /** Casts a secret ballot. {@code choice} is a candidate UUID string, or YES / NO in a confirmation vote. */
    public Outcome vote(UUID voter, String choice) {
        processDue();
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            if (cur.isEmpty() || !cur.get().phase().isVoting()) {
                return Outcome.fail("election.not-voting");
            }
            Row r = cur.get();
            if (!onRoll(c, r.id(), voter)) {
                return Outcome.fail("election.not-on-roll");
            }
            if (!citizenship.isCitizen(voter)) {
                return Outcome.fail("citizen.not");
            }
            if (hasVoted(c, r, voter)) {
                return Outcome.fail("election.already-voted");
            }
            if (choice == null || !choices(c, r).contains(choice)) {
                return Outcome.fail("election.invalid-choice");
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO votes_cast(election_id, round, voter) VALUES(?, ?, ?)")) {
                ps.setLong(1, r.id());
                ps.setInt(2, r.round());
                ps.setString(3, voter.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO tallies(election_id, round, choice, count) VALUES(?, ?, ?, 1) "
                        + "ON CONFLICT(election_id, round, choice) DO UPDATE SET count = count + 1")) {
                ps.setLong(1, r.id());
                ps.setInt(2, r.round());
                ps.setString(3, choice);
                ps.executeUpdate();
            }
            return Outcome.ok("election.voted");
        });
    }

    // ---------------------------------------------------------------- queries

    /** Whether the player has voted in the current round. False outside voting. */
    public boolean hasVoted(UUID voter) {
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            return cur.isPresent() && cur.get().phase().isVoting() && hasVoted(c, cur.get(), voter);
        });
    }

    public ElectionView view() {
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            if (cur.isEmpty()) {
                return new ElectionView(ElectionPhase.NONE, null, List.of(), false, 0, 0);
            }
            Row r = cur.get();
            List<ElectionView.Candidate> candidates = new ArrayList<>();
            boolean confirmation = false;
            if (r.phase() == NOMINATIONS || r.phase().isVoting()) {
                List<UUID> ballot = ballot(c, r);
                Map<UUID, String> statements = statements(c, r.id());
                for (UUID u : ballot) {
                    candidates.add(new ElectionView.Candidate(u, statements.getOrDefault(u, "")));
                }
                confirmation = r.phase().isVoting() && isConfirmation(r, ballot);
            }
            return new ElectionView(r.phase(), r.deadline(), candidates, confirmation, rollSize(c, r.id()),
                votesCast(c, r.id(), r.round()));
        });
    }

    /** Closed elections, newest first, with the totals of their final round. */
    public List<Result> results(int limit) {
        return db.tx(c -> {
            List<Result> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, closed_at, outcome, round FROM elections WHERE closed_at IS NOT NULL "
                        + "ORDER BY closed_at DESC, id DESC LIMIT ?")) {
                ps.setInt(1, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        long id = rs.getLong(1);
                        out.add(new Result(id, Instant.ofEpochMilli(rs.getLong(2)), rs.getString(3),
                            tallies(c, id, rs.getInt(4))));
                    }
                }
            }
            return out;
        });
    }

    // ---------------------------------------------------------------- deadlines

    /**
     * Applies every transition due at {@code clock.instant()}, one per transaction, in order. Each next
     * deadline is based on the stored deadline, so after downtime the cycle is replayed exactly as if the
     * server had been up (intermediate deadlines may already be past; the loop walks them).
     */
    public void processDue() {
        while (db.tx(this::stepIfDue)) {
            // one transition per transaction
        }
    }

    private boolean stepIfDue(Connection c) throws SQLException {
        Optional<Row> cur = current(c);
        if (cur.isEmpty() || cur.get().deadline().isAfter(clock.instant())) {
            return false;
        }
        Row r = cur.get();
        switch (r.phase()) {
            case NOMINATIONS -> closeNominations(c, r);
            case VOTING, VOTING_EXTENDED, RUNOFF -> closeVoting(c, r);
            case IDLE_NO_CANDIDATES, TERM -> {
                // TERM end: the incumbent stays Leader until the next result (G1).
                setPhase(c, r.id(), CLOSED);
                openNominations(c, r.deadline());
            }
            default -> throw new IllegalStateException("No transition for election phase " + r.phase());
        }
        Row next = current(c).orElseThrow(() -> new IllegalStateException("Election transition left no current row"));
        if (!next.deadline().isAfter(r.deadline())) {
            throw new IllegalStateException("Election deadline did not advance from " + r.deadline() + " ("
                + r.phase() + " -> " + next.phase() + "); check the configured durations");
        }
        return true;
    }

    private long openNominations(Connection c, Instant at) throws SQLException {
        Instant deadline = at.plus(settings.nominations());
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO elections(kind, phase, round, opened_at, deadline, extended, closed_at, outcome) "
                    + "VALUES(?, ?, 1, ?, ?, 0, NULL, NULL)")) {
            ps.setString(1, KIND_LEADER);
            ps.setString(2, NOMINATIONS.name());
            ps.setLong(3, at.toEpochMilli());
            ps.setLong(4, deadline.toEpochMilli());
            ps.executeUpdate();
        }
        long id;
        try (PreparedStatement ps = c.prepareStatement("SELECT last_insert_rowid()");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            id = rs.getLong(1);
        }
        // Roll fixed now. During catch-up nobody can have joined while the server was down, so the
        // current eligible list is the list at {@code at}.
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO election_roll(election_id, voter) VALUES(?, ?)")) {
            for (UUID voter : citizenship.eligible()) {
                ps.setLong(1, id);
                ps.setString(2, voter.toString());
                ps.executeUpdate();
            }
        }
        notifier.announce("election.nominations-open", String.valueOf(id), when(deadline));
        return id;
    }

    private void closeNominations(Connection c, Row r) throws SQLException {
        Instant at = r.deadline();
        List<UUID> ballot = ballot(c, r);
        if (ballot.isEmpty()) {
            idle(c, r, at, OUTCOME_NO_CANDIDATES, Map.of());
            return;
        }
        Instant deadline = at.plus(settings.voting());
        update(c, r.id(), VOTING, r.round(), deadline);
        if (ballot.size() == 1) {
            notifier.announce("election.confirmation-open", String.valueOf(r.id()), ballot.get(0).toString(),
                when(deadline));
        } else {
            notifier.announce("election.voting-open", String.valueOf(r.id()), String.valueOf(ballot.size()),
                when(deadline));
        }
    }

    private void closeVoting(Connection c, Row r) throws SQLException {
        Instant at = r.deadline();
        int votes = votesCast(c, r.id(), r.round());
        int required = Math.min(settings.minTurnout(), rollSize(c, r.id()));
        if (r.phase() == VOTING && votes < required) {
            Instant deadline = at.plus(settings.turnoutExtension());
            update(c, r.id(), VOTING_EXTENDED, r.round(), deadline);
            try (PreparedStatement ps = c.prepareStatement("UPDATE elections SET extended = 1 WHERE id = ?")) {
                ps.setLong(1, r.id());
                ps.executeUpdate();
            }
            notifier.announce("election.voting-extended", String.valueOf(r.id()), String.valueOf(votes),
                String.valueOf(required), when(deadline));
            return;
        }
        List<UUID> ballot = ballot(c, r);
        List<String> choices = choices(c, r);
        zeroFill(c, r, choices);
        Map<String, Integer> totals = tallies(c, r.id(), r.round());
        if (votes == 0) {
            idle(c, r, at, OUTCOME_NO_VOTES, totals);
            return;
        }
        if (isConfirmation(r, ballot)) {
            if (totals.get(YES) > totals.get(NO)) {
                elect(c, r, at, ballot.get(0), totals);
            } else {
                idle(c, r, at, OUTCOME_REJECTED, totals);
            }
            return;
        }
        int max = ballot.stream().mapToInt(u -> totals.get(u.toString())).max().orElseThrow();
        List<UUID> leaders = ballot.stream().filter(u -> totals.get(u.toString()) == max).toList();
        if (leaders.size() == 1) {
            elect(c, r, at, leaders.get(0), totals);
        } else if (r.phase() != RUNOFF) {
            Instant deadline = at.plus(settings.runoff());
            update(c, r.id(), RUNOFF, r.round() + 1, deadline);
            notifier.record(RecordType.ELECTION, null, "election.result-runoff", String.valueOf(r.id()),
                totalsText(totals));
            notifier.announce("election.runoff-open", String.valueOf(r.id()), String.valueOf(leaders.size()),
                when(deadline));
        } else {
            UUID winner = leaders.get(random.nextInt(leaders.size()));
            notifier.record(RecordType.ELECTION, null, "election.runoff-draw", String.valueOf(r.id()),
                winner.toString(), String.valueOf(leaders.size()));
            elect(c, r, at, winner, totals);
        }
    }

    private void elect(Connection c, Row r, Instant at, UUID winner, Map<String, Integer> totals)
            throws SQLException {
        Instant termEnds = at.plus(settings.term()); // G1: the term runs from taking office
        offices.installLeader(winner, termEnds);
        finish(c, r.id(), TERM, termEnds, at, winner.toString());
        notifier.record(RecordType.ELECTION, null, "election.result-elected", String.valueOf(r.id()),
            winner.toString(), totalsText(totals));
        notifier.announce("election.elected", String.valueOf(r.id()), winner.toString(), when(termEnds));
    }

    private void idle(Connection c, Row r, Instant at, String outcome, Map<String, Integer> totals)
            throws SQLException {
        Instant reopen = at.plus(settings.reopenAfterNoCandidates());
        finish(c, r.id(), IDLE_NO_CANDIDATES, reopen, at, outcome);
        String id = String.valueOf(r.id());
        switch (outcome) {
            case OUTCOME_NO_CANDIDATES -> {
                notifier.record(RecordType.ELECTION, null, "election.result-no-candidates", id);
                notifier.announce("election.no-candidates", id, when(reopen));
            }
            case OUTCOME_NO_VOTES -> {
                notifier.record(RecordType.ELECTION, null, "election.result-no-votes", id);
                notifier.announce("election.no-votes", id, when(reopen));
            }
            case OUTCOME_REJECTED -> {
                notifier.record(RecordType.ELECTION, null, "election.result-rejected", id, totalsText(totals));
                notifier.announce("election.rejected", id, when(reopen));
            }
            default -> throw new IllegalArgumentException(outcome);
        }
    }

    // ---------------------------------------------------------------- leave blocker (G7)

    private Optional<Outcome> blockLeave(UUID citizen) {
        return db.tx(c -> {
            Optional<Row> cur = current(c);
            if (cur.isPresent() && cur.get().phase().isContested() && isStanding(c, cur.get().id(), citizen)) {
                return Optional.of(Outcome.fail("election.candidate-cannot-leave"));
            }
            return Optional.<Outcome>empty();
        });
    }

    // ---------------------------------------------------------------- storage helpers

    private Optional<Row> current(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT id, kind, phase, round, deadline FROM elections WHERE phase <> ? ORDER BY id DESC LIMIT 1")) {
            ps.setString(1, CLOSED);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Row(rs.getLong(1), rs.getString(2), ElectionPhase.valueOf(rs.getString(3)),
                    rs.getInt(4), Instant.ofEpochMilli(rs.getLong(5))));
            }
        }
    }

    private void update(Connection c, long id, ElectionPhase phase, int round, Instant deadline) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE elections SET phase = ?, round = ?, deadline = ? WHERE id = ?")) {
            ps.setString(1, phase.name());
            ps.setInt(2, round);
            ps.setLong(3, deadline.toEpochMilli());
            ps.setLong(4, id);
            ps.executeUpdate();
        }
    }

    private void finish(Connection c, long id, ElectionPhase phase, Instant deadline, Instant closedAt,
                        String outcome) throws SQLException {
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

    private void setPhase(Connection c, long id, String phase) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("UPDATE elections SET phase = ? WHERE id = ?")) {
            ps.setString(1, phase);
            ps.setLong(2, id);
            ps.executeUpdate();
        }
    }

    /** Standing (not withdrawn) candidates in standing order. */
    private List<UUID> standing(Connection c, long id) throws SQLException {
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

    /** The candidates on the current round's ballot: round 1 everyone standing, runoff the round-1 leaders (G4). */
    private List<UUID> ballot(Connection c, Row r) throws SQLException {
        List<UUID> all = standing(c, r.id());
        if (r.round() <= 1) {
            return all;
        }
        Map<String, Integer> first = tallies(c, r.id(), 1);
        int max = all.stream().mapToInt(u -> first.getOrDefault(u.toString(), 0)).max().orElse(0);
        return all.stream().filter(u -> first.getOrDefault(u.toString(), 0) == max).toList();
    }

    private boolean isConfirmation(Row r, List<UUID> ballot) {
        return KIND_LEADER.equals(r.kind()) && r.round() == 1 && ballot.size() == 1;
    }

    private List<String> choices(Connection c, Row r) throws SQLException {
        List<UUID> ballot = ballot(c, r);
        if (isConfirmation(r, ballot)) {
            return List.of(YES, NO);
        }
        return ballot.stream().map(UUID::toString).toList();
    }

    private Map<UUID, String> statements(Connection c, long id) throws SQLException {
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

    private boolean isStanding(Connection c, long id, UUID player) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM candidates WHERE election_id = ? AND uuid = ? AND withdrawn = 0")) {
            ps.setLong(1, id);
            ps.setString(2, player.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean onRoll(Connection c, long id, UUID voter) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM election_roll WHERE election_id = ? AND voter = ?")) {
            ps.setLong(1, id);
            ps.setString(2, voter.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean hasVoted(Connection c, Row r, UUID voter) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM votes_cast WHERE election_id = ? AND round = ? AND voter = ?")) {
            ps.setLong(1, r.id());
            ps.setInt(2, r.round());
            ps.setString(3, voter.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private int rollSize(Connection c, long id) throws SQLException {
        return count(c, "SELECT COUNT(*) FROM election_roll WHERE election_id = ?", id);
    }

    private int votesCast(Connection c, long id, int round) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM votes_cast WHERE election_id = ? AND round = ?")) {
            ps.setLong(1, id);
            ps.setInt(2, round);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private int count(Connection c, String sql, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    /** Ensures every choice of the closing round has a tally row, so totals list zero counts too. */
    private void zeroFill(Connection c, Row r, List<String> choices) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT OR IGNORE INTO tallies(election_id, round, choice, count) VALUES(?, ?, ?, 0)")) {
            for (String choice : choices) {
                ps.setLong(1, r.id());
                ps.setInt(2, r.round());
                ps.setString(3, choice);
                ps.executeUpdate();
            }
        }
    }

    /** Totals of one round, highest count first. */
    private Map<String, Integer> tallies(Connection c, long id, int round) throws SQLException {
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

    private static String totalsText(Map<String, Integer> totals) {
        return totals.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
            .collect(Collectors.joining(", "));
    }

    private String when(Instant t) {
        return WHEN.withZone(settings.displayZone()).format(t);
    }
}
