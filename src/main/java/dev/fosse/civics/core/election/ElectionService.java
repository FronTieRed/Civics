package dev.fosse.civics.core.election;

import static dev.fosse.civics.core.election.ElectionPhase.IDLE_NO_CANDIDATES;
import static dev.fosse.civics.core.election.ElectionPhase.NOMINATIONS;
import static dev.fosse.civics.core.election.ElectionPhase.RECALL_VOTE;
import static dev.fosse.civics.core.election.ElectionPhase.RUNOFF;
import static dev.fosse.civics.core.election.ElectionPhase.TERM;
import static dev.fosse.civics.core.election.ElectionPhase.VOTING;
import static dev.fosse.civics.core.election.ElectionPhase.VOTING_EXTENDED;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionStore.Petition;
import dev.fosse.civics.core.election.ElectionStore.Row;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.core.time.Durations;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

/**
 * The deadline-driven election cycle (spec section 4.1, G1-G8) and mid-term changes: resignation,
 * recall, absence and leaving citizenship (G5, G6).
 *
 * <p>Storage: each election is one {@code elections} row. The row of the current cycle step has its
 * {@link ElectionPhase} name in {@code phase}; a superseded row has {@code CLOSED}. A decided row stays
 * current in {@code TERM} (deadline = term end) and an undecided one in {@code IDLE_NO_CANDIDATES}
 * (deadline = reopen time) until the next nominations open in a new row with a fresh roll. No current row
 * means {@code NONE}. Ballots are secret: {@code votes_cast} says who voted, {@code tallies} counts per
 * choice, nothing links the two (spec section 3.3).
 *
 * <p>A recall vote is a separate row of kind {@code RECALL} in {@code RECALL_VOTE}, opened on top of the
 * TERM row (which keeps its term end); the Leader is its only candidate and the choices are YES / NO. When
 * the recall fails the recall row closes and the TERM row is current again. Every vacancy during TERM,
 * RECALL_VOTE or IDLE closes those rows and opens nominations at once; a vacancy while an election is
 * already running only empties the office.
 */
public final class ElectionService {
    public static final String YES = "YES";
    public static final String NO = "NO";
    static final String KIND_LEADER = "LEADER";
    static final String KIND_RECALL = "RECALL";
    static final String CLOSED = ElectionStore.CLOSED;
    public static final String OUTCOME_NO_CANDIDATES = "NO_CANDIDATES";
    public static final String OUTCOME_NO_VOTES = "NO_VOTES";
    public static final String OUTCOME_REJECTED = "REJECTED";
    public static final String OUTCOME_RECALLED = "RECALLED";
    public static final String OUTCOME_NOT_RECALLED = "NOT_RECALLED";
    public static final String OUTCOME_RECALL_CANCELLED = "RECALL_CANCELLED";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm z");

    /**
     * A closed election or recall vote. {@code outcome} is the winner's UUID string, a NO_CANDIDATES /
     * NO_VOTES / REJECTED reason, or for a recall vote RECALLED / NOT_RECALLED / RECALL_CANCELLED.
     */
    public record Result(long id, Instant closedAt, String outcome, Map<String, Integer> totals) {
        public Result {
            totals = Collections.unmodifiableMap(new LinkedHashMap<>(totals));
        }
    }

    /**
     * The newest recall petition. Signatures are public (G5), listed in signing order.
     *
     * @param open whether it can still be signed; false when there is none or it has closed
     * @param needed signatures that open a recall vote, at the current number of eligible citizens
     */
    public record PetitionView(boolean open, List<UUID> signers, int needed) {
        public PetitionView {
            signers = List.copyOf(signers);
        }
    }

    private enum Vacancy { RESIGNED, ABSENT, LEFT, RECALLED }

    private enum StepKind { DEADLINE, TERM_END, ABSENT }

    private record Step(StepKind kind, Instant at) {}

    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final CitizenshipService citizenship;
    private final OfficeService offices;
    private final PlayerDirectory directory;
    private final Notifier notifier;
    private final RandomGenerator random;
    private final ElectionStore store = new ElectionStore();

    public ElectionService(Database db, Clock clock, Settings settings, CitizenshipService citizenship,
                           OfficeService offices, PlayerDirectory directory, Notifier notifier,
                           RandomGenerator random) {
        this(db, clock, () -> settings, citizenship, offices, directory, notifier, random);
    }

    public ElectionService(Database db, Clock clock, Supplier<Settings> settings, CitizenshipService citizenship,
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
        citizenship.onLeave(this::onCitizenLeft);
    }

    // ---------------------------------------------------------------- election actions

    /** Opens the very first nominations. Only possible while no election exists. */
    public Outcome openFirst(UUID admin) {
        return db.tx(c -> {
            if (store.current(c).isPresent()) {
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
            Optional<Row> cur = store.current(c);
            if (cur.isEmpty() || cur.get().phase() != NOMINATIONS) {
                return Outcome.fail("election.not-nominations");
            }
            if (!citizenship.isCitizen(player)) {
                return Outcome.fail("citizen.not-you");
            }
            if (citizenship.isAlt(player)) {
                return Outcome.fail("election.is-alt");
            }
            String text = statement == null ? "" : statement.strip();
            if (text.length() > settings.get().statementMax()) {
                return Outcome.fail("election.statement-too-long", String.valueOf(settings.get().statementMax()));
            }
            long id = cur.get().id();
            if (store.isStanding(c, id, player)) {
                return Outcome.fail("election.already-candidate");
            }
            store.stand(c, id, player, text);
            return Outcome.ok("election.standing");
        });
    }

    public Outcome withdraw(UUID player) {
        processDue();
        return db.tx(c -> {
            Optional<Row> cur = store.current(c);
            if (cur.isEmpty() || cur.get().phase() != NOMINATIONS) {
                return Outcome.fail("election.withdraw-closed");
            }
            long id = cur.get().id();
            if (!store.isStanding(c, id, player)) {
                return Outcome.fail("election.not-candidate");
            }
            store.withdraw(c, id, player);
            return Outcome.ok("election.withdrawn");
        });
    }

    /** Casts a secret ballot. {@code choice} is a candidate UUID string, or YES / NO in a confirmation or recall vote. */
    public Outcome vote(UUID voter, String choice) {
        processDue();
        return db.tx(c -> {
            Optional<Row> cur = store.current(c);
            if (cur.isEmpty() || !cur.get().phase().isVoting()) {
                return Outcome.fail("election.not-voting");
            }
            Row r = cur.get();
            if (!store.onRoll(c, r.id(), voter)) {
                return Outcome.fail("election.not-on-roll");
            }
            if (!citizenship.isCitizen(voter)) {
                return Outcome.fail("citizen.not-you");
            }
            if (store.hasVoted(c, r.id(), r.round(), voter)) {
                return Outcome.fail("election.already-voted");
            }
            if (choice == null || !choices(c, r).contains(choice)) {
                return Outcome.fail("election.invalid-choice");
            }
            store.castVote(c, r.id(), r.round(), voter, choice);
            return Outcome.ok("election.voted");
        });
    }

    // ---------------------------------------------------------------- mid-term actions (G5, G6)

    /** The Leader steps down; nominations open at once (or the running election simply continues). */
    public Outcome resign(UUID player) {
        processDue();
        return db.tx(c -> {
            if (!offices.leader().filter(player::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            vacate(c, clock.instant(), player, Vacancy.RESIGNED);
            return Outcome.ok("election.resigned");
        });
    }

    /** Starts a recall petition; the starter's own signature is the first one. TERM only. */
    public Outcome startPetition(UUID player) {
        processDue();
        return db.tx(c -> {
            Optional<UUID> leader = termLeader(c);
            if (leader.isEmpty()) {
                return Outcome.fail("election.petition-closed");
            }
            Optional<Outcome> refused = refuseSigner(leader.get(), player);
            if (refused.isPresent()) {
                return refused.get();
            }
            Instant now = clock.instant();
            Optional<Instant> cooldown = store.recallCooldownUntil(c);
            if (cooldown.isPresent() && now.isBefore(cooldown.get())) {
                return Outcome.fail("election.recall-cooldown",
                    Durations.format(Duration.between(now, cooldown.get())));
            }
            if (store.openPetition(c).isPresent()) {
                return Outcome.fail("election.petition-exists");
            }
            long petition = store.insertPetition(c, now);
            store.sign(c, petition, player);
            int needed = needed(leader.get());
            notifier.record(RecordType.ELECTION, player, "election.petition-opened", String.valueOf(petition),
                leader.get().toString());
            notifier.announce("election.petition-announce", player.toString(), leader.get().toString(),
                String.valueOf(needed));
            openRecallIfReached(c, leader.get());
            return Outcome.ok("election.petition-started", String.valueOf(needed));
        });
    }

    /** Signs the open recall petition. TERM only. */
    public Outcome signPetition(UUID player) {
        processDue();
        return db.tx(c -> {
            Optional<UUID> leader = termLeader(c);
            if (leader.isEmpty()) {
                return Outcome.fail("election.petition-closed");
            }
            Optional<Petition> petition = store.openPetition(c);
            if (petition.isEmpty()) {
                return Outcome.fail("election.no-petition");
            }
            Optional<Outcome> refused = refuseSigner(leader.get(), player);
            if (refused.isPresent()) {
                return refused.get();
            }
            if (petition.get().signers().contains(player)) {
                return Outcome.fail("election.already-signed");
            }
            store.sign(c, petition.get().id(), player);
            int signatures = petition.get().signers().size() + 1;
            int needed = needed(leader.get());
            openRecallIfReached(c, leader.get());
            return Outcome.ok("election.petition-signed", String.valueOf(signatures), String.valueOf(needed));
        });
    }

    /** The newest petition (open or closed), or a closed empty view if there never was one. */
    public PetitionView petition() {
        return db.tx(c -> {
            int needed = needed(offices.leader().orElse(null));
            return store.latestPetition(c)
                .map(p -> new PetitionView(p.open(), p.signers(), needed))
                .orElseGet(() -> new PetitionView(false, List.of(), needed));
        });
    }

    // ---------------------------------------------------------------- queries

    /** Whether the player has voted in the current round. False outside voting. */
    public boolean hasVoted(UUID voter) {
        return db.tx(c -> {
            Optional<Row> cur = store.current(c);
            return cur.isPresent() && cur.get().phase().isVoting()
                && store.hasVoted(c, cur.get().id(), cur.get().round(), voter);
        });
    }

    public ElectionView view() {
        return db.tx(c -> {
            Optional<Row> cur = store.current(c);
            if (cur.isEmpty()) {
                return new ElectionView(ElectionPhase.NONE, null, List.of(), false, 0, 0);
            }
            Row r = cur.get();
            List<ElectionView.Candidate> candidates = new ArrayList<>();
            boolean confirmation = false;
            if (r.phase() == NOMINATIONS || r.phase().isVoting()) {
                List<UUID> ballot = ballot(c, r);
                Map<UUID, String> statements = store.statements(c, r.id());
                for (UUID u : ballot) {
                    candidates.add(new ElectionView.Candidate(u, statements.getOrDefault(u, "")));
                }
                confirmation = r.phase().isVoting() && isConfirmation(r, ballot);
            }
            Instant deadline = r.phase() == RECALL_VOTE ? scheduled(c, r).at() : r.deadline();
            return new ElectionView(r.phase(), deadline, candidates, confirmation, store.rollSize(c, r.id()),
                store.votesCast(c, r.id(), r.round()));
        });
    }

    /** Closed elections and recall votes, newest first, with the totals of their final round. */
    public List<Result> results(int limit) {
        return db.tx(c -> {
            List<Result> out = new ArrayList<>();
            for (ElectionStore.Closed row : store.closed(c, limit)) {
                out.add(new Result(row.id(), row.closedAt(), row.outcome(), store.tallies(c, row.id(), row.round())));
            }
            return out;
        });
    }

    // ---------------------------------------------------------------- deadlines

    /**
     * Applies every transition due at {@code clock.instant()}, one per transaction, in time order. Each
     * next deadline is based on the instant of the transition that caused it, so after downtime the cycle
     * is replayed exactly as if the server had been up (intermediate deadlines may already be past; the
     * loop walks them). Besides the stored deadline, TERM and RECALL_VOTE also end when the Leader has
     * been absent longer than {@code leaderAbsent}, and a recall vote ends when the term ends first.
     */
    public void processDue() {
        while (db.tx(this::stepIfDue)) {
            // one transition per transaction
        }
    }

    private boolean stepIfDue(Connection c) throws SQLException {
        Optional<Row> cur = store.current(c);
        if (cur.isEmpty()) {
            return false;
        }
        Row r = cur.get();
        Step step = nextStep(c, r);
        if (step.at().isAfter(clock.instant())) {
            return false;
        }
        switch (step.kind()) {
            case ABSENT -> vacate(c, step.at(), offices.leader().orElseThrow(), Vacancy.ABSENT);
            case TERM_END -> {
                // The term ends under a running recall vote: the vote is moot, the incumbent stays (G1).
                cancelRecall(c, r, step.at());
                Row term = store.current(c).orElseThrow();
                endTerm(c, term, step.at());
            }
            case DEADLINE -> {
                switch (r.phase()) {
                    case NOMINATIONS -> closeNominations(c, r);
                    case VOTING, VOTING_EXTENDED, RUNOFF -> closeVoting(c, r);
                    case RECALL_VOTE -> closeRecall(c, r);
                    case TERM -> endTerm(c, r, r.deadline());
                    case IDLE_NO_CANDIDATES -> {
                        store.close(c, r.id());
                        openNominations(c, r.deadline());
                    }
                    default -> throw new IllegalStateException("No transition for election phase " + r.phase());
                }
            }
        }
        Row next = store.current(c).orElseThrow(() -> new IllegalStateException("Election transition left no current row"));
        if (!nextStep(c, next).at().isAfter(step.at())) {
            throw new IllegalStateException("Election deadline did not advance from " + step.at() + " ("
                + r.phase() + " -> " + next.phase() + "); check the configured durations");
        }
        return true;
    }

    /** The earliest pending transition of the current row: its deadline, a term end under a recall vote, or absence. */
    private Step nextStep(Connection c, Row r) throws SQLException {
        Step step = scheduled(c, r);
        if (r.phase() == TERM || r.phase() == RECALL_VOTE) {
            Optional<Instant> absent = absentAt(c, r);
            if (absent.isPresent() && !absent.get().isAfter(step.at())) {
                step = new Step(StepKind.ABSENT, absent.get());
            }
        }
        return step;
    }

    /** The row's deadline; for a recall vote, the term end instead when that comes first. */
    private Step scheduled(Connection c, Row r) throws SQLException {
        if (r.phase() == RECALL_VOTE) {
            Row term = store.latestTerm(c)
                .orElseThrow(() -> new IllegalStateException("Recall vote without a term"));
            if (!term.deadline().isAfter(r.deadline())) {
                return new Step(StepKind.TERM_END, term.deadline());
            }
        }
        return new Step(StepKind.DEADLINE, r.deadline());
    }

    /**
     * When the Leader counts as absent: just after {@code leaderAbsent} has passed ("older than") since they
     * were last seen or took office, whichever is later. Taking office restarts the absence clock, so the
     * instant always lies after the start of the term. A Leader never seen has no data and is never absent.
     */
    private Optional<Instant> absentAt(Connection c, Row r) throws SQLException {
        Optional<UUID> leader = offices.leader();
        if (leader.isEmpty()) {
            return Optional.empty();
        }
        Row term = r.phase() == TERM ? r : store.latestTerm(c).orElse(r);
        Instant tookOffice = term.closedAt() != null ? term.closedAt() : term.openedAt();
        return directory.lastSeen(leader.get()).map(seen ->
            (seen.isAfter(tookOffice) ? seen : tookOffice).plus(settings.get().leaderAbsent()).plusMillis(1));
    }

    private void endTerm(Connection c, Row term, Instant at) throws SQLException {
        // TERM end: the incumbent stays Leader until the next result (G1).
        store.closePetitions(c);
        store.close(c, term.id());
        openNominations(c, at);
    }

    private long openNominations(Connection c, Instant at) throws SQLException {
        Instant deadline = at.plus(settings.get().nominations());
        long id = store.insert(c, KIND_LEADER, NOMINATIONS, at, deadline);
        // Roll fixed now. During catch-up nobody can have joined while the server was down, so the
        // current eligible list is the list at {@code at}.
        store.addRoll(c, id, citizenship.eligible());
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
        Instant deadline = at.plus(settings.get().voting());
        store.update(c, r.id(), VOTING, r.round(), deadline);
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
        int votes = store.votesCast(c, r.id(), r.round());
        int required = Math.min(settings.get().minTurnout(), store.rollSize(c, r.id()));
        if (r.phase() == VOTING && votes < required) {
            Instant deadline = at.plus(settings.get().turnoutExtension());
            store.extend(c, r.id(), VOTING_EXTENDED, deadline);
            notifier.announce("election.voting-extended", String.valueOf(r.id()), String.valueOf(votes),
                String.valueOf(required), when(deadline));
            return;
        }
        List<UUID> ballot = ballot(c, r);
        store.zeroFill(c, r.id(), r.round(), choices(c, r));
        Map<String, Integer> totals = store.tallies(c, r.id(), r.round());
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
            Instant deadline = at.plus(settings.get().runoff());
            store.update(c, r.id(), RUNOFF, r.round() + 1, deadline);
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
        Instant termEnds = at.plus(settings.get().term()); // G1: the term runs from taking office
        offices.installLeader(winner, termEnds);
        store.finish(c, r.id(), TERM, termEnds, at, winner.toString());
        notifier.record(RecordType.ELECTION, null, "election.result-elected", String.valueOf(r.id()),
            winner.toString(), totalsText(totals));
        notifier.announce("election.elected", String.valueOf(r.id()), winner.toString(), when(termEnds));
    }

    private void idle(Connection c, Row r, Instant at, String outcome, Map<String, Integer> totals)
            throws SQLException {
        Instant reopen = at.plus(settings.get().reopenAfterNoCandidates());
        store.finish(c, r.id(), IDLE_NO_CANDIDATES, reopen, at, outcome);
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

    // ---------------------------------------------------------------- recall (G5)

    /** Opens the recall vote once the open petition has enough signatures. */
    private void openRecallIfReached(Connection c, UUID leader) throws SQLException {
        Optional<Petition> petition = store.openPetition(c);
        if (petition.isEmpty() || petition.get().signers().size() < needed(leader)) {
            return;
        }
        Instant now = clock.instant();
        Instant deadline = now.plus(settings.get().voting());
        long id = store.insert(c, KIND_RECALL, RECALL_VOTE, now, deadline);
        store.stand(c, id, leader, "");
        store.addRoll(c, id, eligibleExcept(leader)); // the Leader cannot vote on their own recall
        store.closePetitions(c);
        notifier.record(RecordType.ELECTION, null, "election.recall-petition-passed", String.valueOf(id),
            leader.toString(), String.valueOf(petition.get().signers().size()));
        notifier.announce("election.recall-open", String.valueOf(id), leader.toString(), when(deadline));
    }

    private void closeRecall(Connection c, Row r) throws SQLException {
        Instant at = r.deadline();
        String id = String.valueOf(r.id());
        int votes = store.votesCast(c, r.id(), r.round());
        int required = Math.min(settings.get().minTurnout(), store.rollSize(c, r.id()));
        if (!r.extended() && votes < required) {
            Instant deadline = at.plus(settings.get().turnoutExtension());
            store.extend(c, r.id(), RECALL_VOTE, deadline);
            notifier.announce("election.recall-extended", id, String.valueOf(votes), String.valueOf(required),
                when(deadline));
            return;
        }
        store.zeroFill(c, r.id(), r.round(), List.of(YES, NO));
        Map<String, Integer> totals = store.tallies(c, r.id(), r.round());
        UUID leader = store.standing(c, r.id()).get(0);
        if (totals.get(YES) > totals.get(NO)) {   // a tie keeps the Leader
            store.closeDecided(c, r.id(), at, OUTCOME_RECALLED);
            notifier.record(RecordType.ELECTION, null, "election.result-recalled", id, leader.toString(),
                totalsText(totals));
            notifier.announce("election.recalled", id, leader.toString());
            vacate(c, at, leader, Vacancy.RECALLED);
        } else {
            store.closeDecided(c, r.id(), at, OUTCOME_NOT_RECALLED);
            Instant cooldown = at.plus(settings.get().recallCooldown());
            store.setRecallCooldownUntil(c, cooldown);
            notifier.record(RecordType.ELECTION, null, "election.result-not-recalled", id, leader.toString(),
                totalsText(totals));
            notifier.announce("election.recall-failed", id, leader.toString(), when(cooldown));
        }
    }

    /** Ends a running recall vote without a decision (the term ended or the office fell vacant). */
    private void cancelRecall(Connection c, Row r, Instant at) throws SQLException {
        String id = String.valueOf(r.id());
        store.zeroFill(c, r.id(), r.round(), List.of(YES, NO));
        store.closeDecided(c, r.id(), at, OUTCOME_RECALL_CANCELLED);
        notifier.record(RecordType.ELECTION, null, "election.result-recall-cancelled", id);
        notifier.announce("election.recall-cancelled", id);
    }

    private int needed(UUID leader) {
        int others = eligibleExcept(leader).size();
        return Math.max(1, (int) Math.ceil(settings.get().recallThreshold() * others - 1e-9));
    }

    private List<UUID> eligibleExcept(UUID leader) {
        return citizenship.eligible().stream().filter(u -> !u.equals(leader)).toList();
    }

    /** The Leader during TERM; empty in any other phase (petitions are refused outside TERM). */
    private Optional<UUID> termLeader(Connection c) throws SQLException {
        Optional<Row> cur = store.current(c);
        if (cur.isEmpty() || cur.get().phase() != TERM) {
            return Optional.empty();
        }
        return offices.leader();
    }

    private Optional<Outcome> refuseSigner(UUID leader, UUID player) {
        if (!citizenship.isCitizen(player)) {
            return Optional.of(Outcome.fail("citizen.not-you"));
        }
        if (leader.equals(player)) {
            return Optional.of(Outcome.fail("election.petition-leader"));
        }
        if (citizenship.isAlt(player)) {
            return Optional.of(Outcome.fail("election.petition-alt"));
        }
        return Optional.empty();
    }

    // ---------------------------------------------------------------- vacancy (G6)

    /**
     * Empties the Leader's office and closes any open petition. In TERM, RECALL_VOTE (the recall is
     * cancelled unless it is what removed the Leader) or IDLE the current rows close and nominations open
     * at {@code at}; while an election is already running it simply continues.
     */
    private void vacate(Connection c, Instant at, UUID leader, Vacancy reason) throws SQLException {
        offices.vacateLeader();
        store.closePetitions(c);
        String who = leader.toString();
        switch (reason) {
            case RESIGNED -> {
                notifier.record(RecordType.ELECTION, leader, "election.vacancy-resigned", who);
                notifier.announce("election.leader-resigned", who);
            }
            case ABSENT -> {
                notifier.record(RecordType.ELECTION, null, "election.vacancy-absent", who,
                    Durations.format(settings.get().leaderAbsent()));
                notifier.announce("election.leader-absent", who, Durations.format(settings.get().leaderAbsent()));
            }
            case LEFT -> {
                notifier.record(RecordType.ELECTION, null, "election.vacancy-left", who);
                notifier.announce("election.leader-left", who);
            }
            case RECALLED -> {
                // recorded and announced by closeRecall
            }
        }
        Optional<Row> cur = store.current(c);
        if (cur.isPresent() && cur.get().phase() == RECALL_VOTE) {
            cancelRecall(c, cur.get(), at);
            cur = store.current(c);
        }
        if (cur.isPresent() && (cur.get().phase() == TERM || cur.get().phase() == IDLE_NO_CANDIDATES)) {
            store.close(c, cur.get().id());
            openNominations(c, at);
        }
    }

    /** Runs inside the leave transaction: a Leader who leaves citizenship leaves office. */
    private void onCitizenLeft(UUID player) {
        db.run(c -> {
            if (offices.leader().filter(player::equals).isPresent()) {
                vacate(c, clock.instant(), player, Vacancy.LEFT);
            }
        });
    }

    // ---------------------------------------------------------------- leave blocker (G7)

    private Optional<Outcome> blockLeave(UUID citizen) {
        return db.tx(c -> {
            Optional<Row> cur = store.current(c);
            if (cur.isPresent() && cur.get().phase().isContested() && store.isStanding(c, cur.get().id(), citizen)) {
                return Optional.of(Outcome.fail("election.candidate-cannot-leave"));
            }
            return Optional.<Outcome>empty();
        });
    }

    // ---------------------------------------------------------------- ballot rules

    /** The candidates on the current round's ballot: round 1 everyone standing, runoff the round-1 leaders (G4). */
    private List<UUID> ballot(Connection c, Row r) throws SQLException {
        List<UUID> all = store.standing(c, r.id());
        if (r.round() <= 1) {
            return all;
        }
        Map<String, Integer> first = store.tallies(c, r.id(), 1);
        int max = all.stream().mapToInt(u -> first.getOrDefault(u.toString(), 0)).max().orElse(0);
        return all.stream().filter(u -> first.getOrDefault(u.toString(), 0) == max).toList();
    }

    /** YES / NO votes: a single-candidate Leader election, and every recall vote. */
    private boolean isConfirmation(Row r, List<UUID> ballot) {
        if (KIND_RECALL.equals(r.kind())) {
            return true;
        }
        return KIND_LEADER.equals(r.kind()) && r.round() == 1 && ballot.size() == 1;
    }

    private List<String> choices(Connection c, Row r) throws SQLException {
        List<UUID> ballot = ballot(c, r);
        if (isConfirmation(r, ballot)) {
            return List.of(YES, NO);
        }
        return ballot.stream().map(UUID::toString).toList();
    }

    private static String totalsText(Map<String, Integer> totals) {
        return totals.entrySet().stream().map(e -> e.getKey() + ": " + e.getValue())
            .collect(Collectors.joining(", "));
    }

    private String when(Instant t) {
        return WHEN.withZone(settings.get().displayZone()).format(t);
    }
}
