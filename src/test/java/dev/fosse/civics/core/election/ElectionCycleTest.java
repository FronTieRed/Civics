package dev.fosse.civics.core.election;

import static dev.fosse.civics.core.election.ElectionPhase.*;
import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.random.RandomGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ElectionCycleTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), D = new UUID(0, 4),
        E = new UUID(0, 5), ADMIN = new UUID(0, 99);
    static final long SEED = 42L;

    static final class NoGroupSync implements GroupSync {
        @Override public void set(UUID player, Office office, boolean member) {}
        @Override public void reconcile(Map<UUID, Office> holders) {}
    }

    Database db;
    FakeClock clock;
    Settings settings;
    RecordingNotifier notifier;
    CitizenshipService citizenship;
    OfficeService offices;
    PlayerDirectory directory;
    RandomGenerator rng;
    ElectionService svc;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        settings = Settings.defaults();
        notifier = new RecordingNotifier();
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        offices = new OfficeService(db, clock, settings, citizenship, notifier, new NoGroupSync());
        directory = new PlayerDirectory(db, clock);
        rng = new Random(SEED);
        svc = new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, rng);
    }

    // ---- helpers ----

    void run(Duration d) {
        clock.advance(d);
        svc.processDue();
    }

    static String id(UUID u) {
        return u.toString();
    }

    void citizens(UUID... ids) {
        for (UUID u : ids) {
            assertTrue(citizenship.join(u).ok());
        }
    }

    /** Runs a full confirmation election that every eligible citizen approves; ends in TERM. */
    void elect(UUID who) {
        if (!citizenship.isCitizen(who)) {
            citizens(who);
        }
        assertTrue(svc.openFirst(ADMIN).ok());
        assertTrue(svc.stand(who, "vote for me").ok());
        run(settings.nominations());
        for (UUID voter : citizenship.eligible()) {
            assertTrue(svc.vote(voter, "YES").ok());
        }
        run(settings.voting());
        assertEquals(Optional.of(who), offices.leader());
        assertEquals(TERM, svc.view().phase());
    }

    ElectionView view() {
        return svc.view();
    }

    List<RecordingNotifier.Announcement> announcements() {
        return notifier.announcements;
    }

    List<UUID> candidateIds() {
        return svc.view().candidates().stream().map(ElectionView.Candidate::uuid).toList();
    }

    // ---- tests ----

    @Test void fullCycleElectsMostVoted() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertEquals(VOTING, svc.view().phase());
        svc.vote(A, id(A)); svc.vote(C, id(A)); svc.vote(D, id(B)); run(ofHours(72));
        assertEquals(Optional.of(A), offices.leader()); assertEquals(TERM, svc.view().phase());
        assertEquals(Map.of(id(A), 2, id(B), 1), svc.results(1).get(0).totals());
        assertEquals(id(A), svc.results(1).get(0).outcome());
        assertTrue(notifier.records.stream().anyMatch(r -> r.type() == RecordType.ELECTION));
        assertTrue(notifier.records.stream().anyMatch(r -> r.type() == RecordType.ADMIN && ADMIN.equals(r.actor())));
    }

    @Test void phaseChangesAreAnnounced() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(A, id(A)); svc.vote(C, id(A)); svc.vote(D, id(B)); run(ofHours(72));
        assertEquals(List.of("election.nominations-open", "election.voting-open", "election.elected"),
            notifier.announcedKeys());
    }

    @Test void voteIsFinalAndSingle() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertTrue(svc.vote(C, id(A)).ok());
        assertTrue(svc.hasVoted(C));
        assertFalse(svc.hasVoted(D));
        assertEquals("election.already-voted", svc.vote(C, id(B)).key());
        assertEquals(1, svc.view().votesCast());
    }

    @Test void voteRejectsChoicesNotOnTheBallot() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertEquals("election.invalid-choice", svc.vote(C, id(D)).key());
        assertEquals("election.invalid-choice", svc.vote(C, "YES").key());
        assertFalse(svc.hasVoted(C));
    }

    @Test void votingOutsideVotingPhaseFails() {
        citizens(A, B); svc.openFirst(ADMIN); svc.stand(A, "a");
        assertEquals("election.not-voting", svc.vote(B, id(A)).key());
    }

    @Test void lateJoinerIsNotOnRoll() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        citizens(E);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertEquals("election.not-on-roll", svc.vote(E, id(A)).key());
        assertEquals(4, svc.view().rollSize());
    }

    @Test void altsAreNotOnRoll() {
        citizens(A, B, C, D);
        citizenship.setAlt(ADMIN, D, true);
        svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertEquals(3, svc.view().rollSize());
        assertEquals("election.not-on-roll", svc.vote(D, id(A)).key());
    }

    @Test void noCandidatesIdlesThenReopensAfter7Days() {
        svc.openFirst(ADMIN); run(ofHours(48)); assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(clock.instant().plus(ofDays(7)), svc.view().deadline());
        run(ofDays(7)); assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(clock.instant().plus(ofHours(48)), svc.view().deadline());
    }

    @Test void reopenedNominationsUseAFreshRoll() {
        citizens(A, B);
        svc.openFirst(ADMIN); run(ofHours(48));
        citizens(C);
        run(ofDays(7));
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(3, svc.view().rollSize());
    }

    @Test void singleCandidateNeedsYesMajority() {
        citizens(A, B, C); svc.openFirst(ADMIN); svc.stand(A, "a"); run(ofHours(48));
        assertEquals(VOTING, svc.view().phase());
        assertTrue(svc.view().confirmation());
        assertEquals("election.invalid-choice", svc.vote(B, id(A)).key());
        assertTrue(svc.vote(A, "YES").ok()); assertTrue(svc.vote(B, "YES").ok()); assertTrue(svc.vote(C, "NO").ok());
        run(ofHours(72));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
        assertEquals(Map.of("YES", 2, "NO", 1), svc.results(1).get(0).totals());
    }

    @Test void singleCandidateTiedConfirmationIsNoCandidates() {
        citizens(A, B); svc.openFirst(ADMIN); svc.stand(A, "a"); run(ofHours(48));
        assertTrue(svc.vote(A, "YES").ok()); assertTrue(svc.vote(B, "NO").ok());
        run(ofHours(72));
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(Map.of("YES", 1, "NO", 1), svc.results(1).get(0).totals());
    }

    @Test void singleCandidateNoMajorityIsNoCandidates() {
        citizens(A, B, C); svc.openFirst(ADMIN); svc.stand(A, "a"); run(ofHours(48));
        svc.vote(A, "YES"); svc.vote(B, "NO"); svc.vote(C, "NO");
        run(ofHours(72));
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(Optional.empty(), offices.leader());
    }

    @Test void lowTurnoutExtendsOnceThenStands() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        Instant votingDeadline = svc.view().deadline();
        svc.vote(C, id(A));
        run(ofHours(72));
        assertEquals(VOTING_EXTENDED, svc.view().phase());
        assertEquals(votingDeadline.plus(ofHours(24)), svc.view().deadline());
        assertEquals(Optional.empty(), offices.leader());
        run(ofHours(24));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
        assertEquals(Map.of(id(A), 1, id(B), 0), svc.results(1).get(0).totals());
    }

    @Test void votesDuringExtensionCount() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(C, id(A));
        run(ofHours(72));
        assertEquals(VOTING_EXTENDED, svc.view().phase());
        assertTrue(svc.vote(A, id(B)).ok()); assertTrue(svc.vote(B, id(B)).ok());
        run(ofHours(24));
        assertEquals(Optional.of(B), offices.leader());
    }

    @Test void zeroVotesAfterExtensionIsNoCandidates() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        run(ofHours(72));
        assertEquals(VOTING_EXTENDED, svc.view().phase());
        run(ofHours(24));
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(clock.instant().plus(ofDays(7)), svc.view().deadline());
        run(ofDays(7));
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(List.of(), svc.view().candidates());
    }

    @Test void turnoutRequirementShrinksWithSmallRoll() {
        citizens(A, B); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertEquals(2, svc.view().rollSize());
        svc.vote(A, id(A)); svc.vote(B, id(A));
        run(ofHours(72));
        assertEquals(TERM, svc.view().phase());
        assertEquals(Optional.of(A), offices.leader());
        assertFalse(notifier.announcedKeys().contains("election.voting-extended"));
    }

    @Test void tieGoesToRunoffBetweenLeadersOnly() {
        citizens(A, B, C, D, E); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); svc.stand(C, "c"); run(ofHours(48));
        Instant votingDeadline = svc.view().deadline();
        svc.vote(A, id(A)); svc.vote(D, id(A)); svc.vote(B, id(B)); svc.vote(E, id(B)); svc.vote(C, id(C));
        run(ofHours(72));
        assertEquals(RUNOFF, svc.view().phase());
        assertEquals(List.of(A, B), candidateIds());
        assertEquals(votingDeadline.plus(ofHours(24)), svc.view().deadline());
        assertEquals(0, svc.view().votesCast());
        assertFalse(svc.hasVoted(A));
        assertEquals("election.invalid-choice", svc.vote(C, id(C)).key());
        assertTrue(svc.vote(C, id(B)).ok());
        run(ofHours(24));
        assertEquals(Optional.of(B), offices.leader());
        assertEquals(Map.of(id(A), 0, id(B), 1), svc.results(1).get(0).totals());
    }

    @Test void runoffTieIsDrawnAndRecorded() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(A, id(A)); svc.vote(B, id(B)); svc.vote(C, id(A)); svc.vote(D, id(B));
        run(ofHours(72));
        assertEquals(RUNOFF, svc.view().phase());
        svc.vote(A, id(A)); svc.vote(B, id(B));
        run(ofHours(24));
        UUID expected = List.of(A, B).get(new Random(SEED).nextInt(2));
        assertEquals(Optional.of(expected), offices.leader());
        assertEquals(TERM, svc.view().phase());
        assertTrue(notifier.records.stream()
            .anyMatch(r -> r.type() == RecordType.ELECTION && r.key().contains("draw")
                && r.args().contains(id(expected))));
    }

    @Test void runoffWithNoVotesIsNoCandidates() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(A, id(A)); svc.vote(B, id(B)); svc.vote(C, id(A)); svc.vote(D, id(B));
        run(ofHours(72));
        run(ofHours(24));
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(Optional.empty(), offices.leader());
    }

    @Test void termRunsFromTakingOffice() {
        elect(A);
        assertEquals(clock.instant().plus(ofDays(14)), svc.view().deadline());
    }

    @Test void termEndOpensNominationsAndIncumbentStays() {
        elect(A); run(ofDays(14)); assertEquals(NOMINATIONS, svc.view().phase()); assertEquals(Optional.of(A), offices.leader());
    }

    @Test void incumbentReplacedOnlyAtResult() {
        citizens(A, B, C);
        elect(A);
        run(ofDays(14));
        svc.stand(B, "b");
        run(ofHours(48));
        assertEquals(Optional.of(A), offices.leader());
        svc.vote(A, "YES"); svc.vote(B, "YES"); svc.vote(C, "YES");
        run(ofHours(72));
        assertEquals(Optional.of(B), offices.leader());
        assertEquals(TERM, svc.view().phase());
    }

    @Test void leaderOnlyCitizenCanElectThemself() {
        citizens(A); svc.openFirst(ADMIN); svc.stand(A, "me"); run(ofHours(48));
        assertTrue(svc.view().confirmation());
        assertTrue(svc.vote(A, "YES").ok());
        run(ofHours(72));
        assertEquals(Optional.of(A), offices.leader());
    }

    @Test void candidateCannotLeaveCitizenship() {
        citizens(A, B); svc.openFirst(ADMIN); svc.stand(A, "a");
        assertEquals("election.candidate-cannot-leave", citizenship.leave(A).key());
        run(ofHours(48));
        assertEquals("election.candidate-cannot-leave", citizenship.leave(A).key());
        assertTrue(citizenship.leave(B).ok());
    }

    @Test void withdrawnCandidateMayLeave() {
        citizens(A, B); svc.openFirst(ADMIN); svc.stand(A, "a");
        assertTrue(svc.withdraw(A).ok());
        assertTrue(citizenship.leave(A).ok());
    }

    @Test void withdrawOnlyDuringNominations() {
        citizens(A, B, C); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); svc.stand(C, "c");
        assertTrue(svc.withdraw(C).ok());
        assertEquals("election.not-candidate", svc.withdraw(C).key());
        assertEquals(List.of(A, B), candidateIds());
        run(ofHours(48));
        assertEquals(VOTING, svc.view().phase());
        assertEquals("election.withdraw-closed", svc.withdraw(A).key());
        assertEquals(List.of(A, B), candidateIds());
    }

    @Test void standingRules() {
        citizens(A, B, C);
        citizenship.setAlt(ADMIN, C, true);
        assertEquals("election.not-nominations", svc.stand(A, "a").key());
        svc.openFirst(ADMIN);
        assertEquals("citizen.not-you", svc.stand(E, "e").key());
        assertEquals("election.is-alt", svc.stand(C, "c").key());
        assertEquals("election.statement-too-long", svc.stand(A, "x".repeat(201)).key());
        assertTrue(svc.stand(A, "x".repeat(200)).ok());
        assertEquals("election.already-candidate", svc.stand(A, "again").key());
        assertEquals("x".repeat(200), svc.view().candidates().get(0).statement());
        run(ofHours(48));
        assertEquals("election.not-nominations", svc.stand(B, "late").key());
    }

    @Test void openFirstOnlyFromNone() {
        assertEquals(NONE, svc.view().phase());
        assertTrue(svc.openFirst(ADMIN).ok());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals("election.already-started", svc.openFirst(ADMIN).key());
        run(ofHours(48));
        assertEquals("election.already-started", svc.openFirst(ADMIN).key());
    }

    @Test void viewHidesRunningTotals() {
        for (RecordComponent rc : ElectionView.class.getRecordComponents()) {
            assertFalse(Map.class.isAssignableFrom(rc.getType()), rc.getName());
            assertFalse(rc.getName().toLowerCase().contains("total"), rc.getName());
        }
        for (RecordComponent rc : ElectionView.Candidate.class.getRecordComponents()) {
            assertTrue(List.of("uuid", "statement").contains(rc.getName()), rc.getName());
        }
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(A, id(A)); svc.vote(B, id(A)); svc.vote(C, id(A));
        assertEquals(List.of(), svc.results(10));
        run(ofHours(72));
        assertEquals(1, svc.results(10).size());
    }

    @Test void resultsAreNewestFirst() {
        citizens(A, B);
        svc.openFirst(ADMIN); run(ofHours(48));             // election 1: no candidates
        run(ofDays(7));
        svc.stand(A, "a"); run(ofHours(48));                // election 2
        svc.vote(A, "YES"); svc.vote(B, "YES"); run(ofHours(72));
        List<ElectionService.Result> results = svc.results(10);
        assertEquals(2, results.size());
        assertEquals(id(A), results.get(0).outcome());
        assertEquals(Map.of(), results.get(1).totals());
        assertTrue(results.get(0).id() > results.get(1).id());
        assertTrue(results.get(0).closedAt().isAfter(results.get(1).closedAt()));
        assertEquals(1, svc.results(1).size());
    }

    @Test void restartAfterLongDowntimeWalksAllTransitions() {
        citizens(A, B, C); svc.openFirst(ADMIN); svc.stand(A, "a"); svc.stand(B, "b");
        clock.advance(ofDays(30));
        new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, rng).processDue();
        // nominations closed -> voting closed with 0 votes -> extended -> 0 votes -> idle -> reopened (7 d) -> ...
        assertNotEquals(VOTING, view().phase()); assertEquals(Optional.empty(), offices.leader());
        assertEquals(announcements().stream().distinct().count(), announcements().size());   // nothing announced twice
        // Day 0 open, 2 voting, 5 extended, 6 idle, 13 reopen, 15 idle, 22 reopen, 24 idle until 31.
        assertEquals(IDLE_NO_CANDIDATES, view().phase());
        assertEquals(Instant.parse("2026-01-05T00:00:00Z").plus(ofDays(31)), view().deadline());
        assertEquals(List.of(
            "election.nominations-open", "election.voting-open", "election.voting-extended", "election.no-votes",
            "election.nominations-open", "election.no-candidates",
            "election.nominations-open", "election.no-candidates"), notifier.announcedKeys());
    }

    @Test void processDueIsIdempotentWhenNothingIsDue() {
        citizens(A, B); svc.openFirst(ADMIN);
        int before = announcements().size();
        svc.processDue(); svc.processDue();
        assertEquals(before, announcements().size());
        assertEquals(NOMINATIONS, view().phase());
    }

    @Test void deadlineThatDoesNotAdvanceFailsInsteadOfLooping() {
        Settings s = settings;
        Settings zeroReopen = new Settings(s.leaderTitle(), s.maxPolice(), s.rejoinCooldown(), s.judgeInactive(),
            s.leaderAbsent(), s.term(), s.nominations(), s.voting(), s.runoff(), s.turnoutExtension(),
            s.minTurnout(), Duration.ZERO, s.recallThreshold(), s.recallCooldown(), s.statementMax(),
            s.lawNotice(), s.lawTitleMax(), s.lawTextMax(), s.inboxRetention(), s.displayZone(), s.cancelWord(),
            s.doneWord(), s.economyEnabled(), s.economy());
        ElectionService broken = new ElectionService(db, clock, zeroReopen, citizenship, offices, directory,
            notifier, rng);
        broken.openFirst(ADMIN);
        clock.advance(ofHours(48));
        assertThrows(IllegalStateException.class, broken::processDue);
        assertEquals(NOMINATIONS, broken.view().phase());   // the failing transition was rolled back
    }

    @Test void voterWhoLeftAfterRollKeepsVoteButCannotVoteLater() {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        assertTrue(svc.vote(C, id(A)).ok());
        assertTrue(citizenship.leave(C).ok());
        assertEquals(4, svc.view().rollSize());
        assertEquals(1, svc.view().votesCast());
        assertTrue(citizenship.leave(D).ok());
        assertEquals("citizen.not-you", svc.vote(D, id(A)).key());
        svc.vote(A, id(A)); svc.vote(B, id(B));
        run(ofHours(72));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(Map.of(id(A), 2, id(B), 1), svc.results(1).get(0).totals());
    }

    @Test void ballotIsSecret() throws Exception {
        citizens(A, B, C, D); svc.openFirst(ADMIN);
        svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
        svc.vote(C, id(B));
        db.run(c -> {
            assertEquals(1, TestDb.count(c, "SELECT COUNT(*) FROM votes_cast"));
            assertEquals(List.of("election_id", "round", "voter"), columns(c, "votes_cast"));
            assertFalse(columns(c, "tallies").contains("voter"));
        });
    }

    static List<String> columns(java.sql.Connection c, String table) throws java.sql.SQLException {
        try (var rs = c.createStatement().executeQuery("PRAGMA table_info(" + table + ")")) {
            List<String> out = new java.util.ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString("name"));
            }
            return out;
        }
    }

    @Test void phaseEnumIsExactlyTheSpecified() {
        assertEquals(List.of("NONE", "NOMINATIONS", "VOTING", "VOTING_EXTENDED", "RUNOFF", "RECALL_VOTE",
            "IDLE_NO_CANDIDATES", "TERM"), Arrays.stream(ElectionPhase.values()).map(Enum::name).toList());
    }
}
