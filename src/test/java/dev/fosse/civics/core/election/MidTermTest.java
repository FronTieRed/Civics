package dev.fosse.civics.core.election;

import static dev.fosse.civics.core.election.ElectionPhase.*;
import static dev.fosse.civics.core.office.Office.POLICE;
import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static java.time.Duration.ofSeconds;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MidTermTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), D = new UUID(0, 4),
        E = new UUID(0, 5), F = new UUID(0, 6), G = new UUID(0, 7), ADMIN = new UUID(0, 99);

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
    ElectionService svc;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        settings = Settings.defaults();
        notifier = new RecordingNotifier();
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        offices = new OfficeService(db, clock, settings, citizenship, notifier, new NoGroupSync());
        directory = new PlayerDirectory(db, clock);
        svc = new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, new Random(42L));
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

    /** Elects A among A..others, then B starts and the rest sign until the recall vote opens. */
    void openRecall(UUID... signers) {
        assertTrue(svc.startPetition(signers[0]).ok());
        for (int i = 1; i < signers.length; i++) {
            assertTrue(svc.signPetition(signers[i]).ok());
        }
        assertEquals(RECALL_VOTE, svc.view().phase());
    }

    static void assertFail(String key, Outcome o) {
        assertFalse(o.ok(), () -> "expected failure " + key + " but was " + o);
        assertEquals(key, o.key());
    }

    // ---- brief tests ----

    @Test void resignationOpensNominationsAndKeepsAppointees() {
        citizens(A, B);
        elect(A); assertTrue(offices.appoint(A, B, POLICE).ok()); assertTrue(svc.resign(A).ok());
        assertEquals(Optional.empty(), offices.leader()); assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(List.of(B), offices.police());
        assertTrue(notifier.announcedKeys().contains("election.leader-resigned"));
        assertTrue(notifier.records.stream().anyMatch(r -> r.type() == RecordType.ELECTION
            && r.key().equals("election.vacancy-resigned") && r.args().contains(id(A))));
        assertEquals(clock.instant().plus(settings.nominations()), svc.view().deadline());
    }

    @Test void petitionThresholdIsCeil40PercentExcludingLeader() {
        citizens(A, B, C, D, E, F); elect(A);                      // 5 others -> ceil(2.0) = 2
        svc.startPetition(B); assertEquals(2, svc.petition().needed()); assertEquals(TERM, svc.view().phase());
        svc.signPetition(C); assertEquals(RECALL_VOTE, svc.view().phase());
    }

    @Test void leaderAndAltsCannotSign() {
        citizens(A, B, C, D, E, F);
        assertTrue(citizenship.setAlt(ADMIN, F, true).ok());
        elect(A);
        assertFail("election.petition-leader", svc.startPetition(A));
        assertFail("election.petition-alt", svc.startPetition(F));
        assertTrue(svc.startPetition(B).ok());
        assertFail("election.petition-leader", svc.signPetition(A));
        assertFail("election.petition-alt", svc.signPetition(F));
        assertEquals(List.of(B), svc.petition().signers());
        assertEquals(2, svc.petition().needed());                 // B..E = 4 eligible non-leaders -> ceil(1.6) = 2
        assertEquals(TERM, svc.view().phase());
    }

    @Test void recallYesVacatesAndReopens() {
        citizens(A, B, C, D);
        elect(A);                                                  // 3 others -> ceil(1.2) = 2
        openRecall(B, C);
        ElectionView v = svc.view();
        assertTrue(v.confirmation());
        assertEquals(List.of(A), v.candidates().stream().map(ElectionView.Candidate::uuid).toList());
        assertEquals(3, v.rollSize());
        assertEquals(clock.instant().plus(settings.voting()), v.deadline());
        assertFail("election.not-on-roll", svc.vote(A, "NO"));
        assertFail("election.invalid-choice", svc.vote(B, id(A)));
        assertTrue(svc.vote(B, "YES").ok()); assertTrue(svc.vote(C, "YES").ok()); assertTrue(svc.vote(D, "NO").ok());
        run(settings.voting());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(clock.instant().plus(settings.nominations()), svc.view().deadline());
        ElectionService.Result r = svc.results(1).get(0);
        assertEquals("RECALLED", r.outcome());
        assertEquals(Map.of("YES", 2, "NO", 1), r.totals());
        assertTrue(notifier.recordedKeys().contains("election.result-recalled"));
        assertTrue(notifier.announcedKeys().contains("election.recalled"));
        assertTrue(svc.stand(B, "b").ok());                        // the new nominations accept candidates
    }

    @Test void recallNoRestoresTermAndBlocksPetitionsFor7Days() {
        citizens(A, B, C, D);
        elect(A);
        Instant termEnd = svc.view().deadline();
        openRecall(B, C);
        assertFalse(svc.petition().open());
        svc.vote(B, "YES"); svc.vote(C, "NO"); svc.vote(D, "NO");
        run(settings.voting());
        assertEquals(TERM, svc.view().phase());
        assertEquals(termEnd, svc.view().deadline());
        assertEquals(Optional.of(A), offices.leader());
        assertEquals("NOT_RECALLED", svc.results(1).get(0).outcome());
        assertTrue(notifier.announcedKeys().contains("election.recall-failed"));
        assertFail("election.recall-cooldown", svc.startPetition(B));
        run(ofDays(7).minusSeconds(1));
        assertFail("election.recall-cooldown", svc.startPetition(B));
        run(ofSeconds(1));
        assertTrue(svc.startPetition(B).ok());
        assertTrue(svc.petition().open());
        assertEquals(List.of(B), svc.petition().signers());
    }

    @Test void twoCitizensNeedOneSignature() {
        citizens(A, B); elect(A); svc.startPetition(B); assertEquals(RECALL_VOTE, svc.view().phase());
    }

    @Test void absentLeaderIsVacatedAfter10Days() {
        elect(A); directory.seen(A, "A"); run(ofDays(10).plusSeconds(1));
        assertEquals(Optional.empty(), offices.leader()); assertEquals(NOMINATIONS, svc.view().phase());
        assertTrue(notifier.announcedKeys().contains("election.leader-absent"));
        assertTrue(notifier.recordedKeys().contains("election.vacancy-absent"));
    }

    @Test void leaderLeavingCitizenshipVacates() {
        citizens(A, B);
        elect(A);
        assertTrue(citizenship.leave(A).ok());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(clock.instant().plus(settings.nominations()), svc.view().deadline());
        assertTrue(notifier.announcedKeys().contains("election.leader-left"));
        assertTrue(notifier.recordedKeys().contains("election.vacancy-left"));
    }

    @Test void recallVoteIsSecretButSignaturesArePublic() throws Exception {
        citizens(A, B, C, D, E, F);
        elect(A);
        openRecall(B, C);
        assertEquals(List.of(B, C), svc.petition().signers());
        int recordsBefore = notifier.records.size();
        int announcementsBefore = notifier.announcements.size();
        assertTrue(svc.vote(D, "YES").ok());
        assertTrue(svc.vote(E, "NO").ok());
        assertTrue(svc.vote(F, "YES").ok());
        assertTrue(svc.hasVoted(D));
        run(settings.voting());
        // Nothing published after the votes names a voter.
        for (var r : notifier.records.subList(recordsBefore, notifier.records.size())) {
            assertFalse(r.args().stream().anyMatch(a -> a.contains(id(D)) || a.contains(id(E)) || a.contains(id(F))), r.toString());
        }
        for (var a : notifier.announcements.subList(announcementsBefore, notifier.announcements.size())) {
            assertFalse(a.args().stream().anyMatch(s -> s.contains(id(D)) || s.contains(id(E)) || s.contains(id(F))), a.toString());
        }
        assertEquals(Map.of("YES", 2, "NO", 1), svc.results(1).get(0).totals());
        // The store keeps who voted and the counts, nothing that links the two.
        db.run(c -> {
            assertEquals(List.of("election_id", "round", "voter"), ElectionCycleTest.columns(c, "votes_cast"));
            assertFalse(ElectionCycleTest.columns(c, "tallies").contains("voter"));
        });
        // No public API exposes a voter's choice: only hasVoted(UUID) takes a voter.
        for (var m : ElectionService.class.getMethods()) {
            if (m.getDeclaringClass() == ElectionService.class && List.of(m.getParameterTypes()).equals(List.of(UUID.class))) {
                assertTrue(List.of("hasVoted", "resign", "startPetition", "signPetition", "openFirst", "withdraw").contains(m.getName()), m.getName());
            }
        }
    }

    // ---- additional rules ----

    @Test void petitionsAreRefusedOutsideTerm() {
        citizens(A, B, C, D);
        assertFail("election.petition-closed", svc.startPetition(B));              // NONE
        svc.openFirst(ADMIN);
        assertFail("election.petition-closed", svc.startPetition(B));              // NOMINATIONS
        assertFail("election.petition-closed", svc.signPetition(B));
        svc.stand(A, "a");
        run(settings.nominations());
        assertFail("election.petition-closed", svc.startPetition(B));              // VOTING
        svc.vote(A, "YES"); svc.vote(B, "YES"); svc.vote(C, "YES");
        run(settings.voting());
        assertEquals(TERM, svc.view().phase());
        openRecall(B, C);
        assertFail("election.petition-closed", svc.startPetition(D));              // RECALL_VOTE
        assertFail("election.petition-closed", svc.signPetition(D));
    }

    @Test void petitionSigningRules() {
        citizens(A, B, C, D, E, F);
        elect(A);
        assertFail("election.no-petition", svc.signPetition(B));
        assertFail("citizen.not-you", svc.startPetition(G));
        assertTrue(svc.startPetition(B).ok());
        assertFail("election.petition-exists", svc.startPetition(C));
        assertFail("election.already-signed", svc.signPetition(B));
        assertFail("citizen.not-you", svc.signPetition(G));
        assertEquals(new ElectionService.PetitionView(true, List.of(B), 2), svc.petition());
        assertTrue(notifier.announcedKeys().contains("election.petition-announce"));
    }

    @Test void noPetitionViewIsClosedAndEmpty() {
        citizens(A, B, C);
        elect(A);
        assertEquals(new ElectionService.PetitionView(false, List.of(), 1), svc.petition());  // 2 others -> ceil(0.8) = 1
    }

    @Test void recallRollIsFixedWhenTheVoteOpens() {
        citizens(A, B, C);
        elect(A);
        openRecall(B);
        assertEquals(2, svc.view().rollSize());
        citizens(D);
        assertFail("election.not-on-roll", svc.vote(D, "YES"));
        assertTrue(svc.vote(C, "YES").ok());
    }

    @Test void recallLowTurnoutExtendsOnceThenStands() {
        citizens(A, B, C, D, E, F);
        elect(A);
        openRecall(B, C);
        svc.vote(B, "YES");
        run(settings.voting());
        assertEquals(RECALL_VOTE, svc.view().phase());
        assertEquals(clock.instant().plus(settings.turnoutExtension()), svc.view().deadline());
        assertTrue(notifier.announcedKeys().contains("election.recall-extended"));
        assertTrue(svc.vote(C, "YES").ok());                       // votes during the extension count
        run(settings.turnoutExtension());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(Map.of("YES", 2, "NO", 0), svc.results(1).get(0).totals());
        assertEquals(1, notifier.announcedKeys().stream().filter("election.recall-extended"::equals).count());
    }

    @Test void recallWithNoVotesFails() {
        citizens(A, B, C);
        elect(A);
        openRecall(B);
        run(settings.voting());
        run(settings.turnoutExtension());
        assertEquals(TERM, svc.view().phase());
        assertEquals(Optional.of(A), offices.leader());
        assertEquals("NOT_RECALLED", svc.results(1).get(0).outcome());
    }

    @Test void recallTieFails() {
        citizens(A, B, C, D, E);
        elect(A);
        openRecall(B, C);
        svc.vote(B, "YES"); svc.vote(C, "NO"); svc.vote(D, "YES"); svc.vote(E, "NO");
        run(settings.voting());
        assertEquals(TERM, svc.view().phase());
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(Map.of("YES", 2, "NO", 2), svc.results(1).get(0).totals());
    }

    @Test void onlyTheLeaderCanResign() {
        citizens(A, B);
        assertFail("office.not-leader", svc.resign(A));
        elect(A);
        assertFail("office.not-leader", svc.resign(B));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
    }

    @Test void resignationClosesAnOpenPetition() {
        citizens(A, B, C, D, E, F);
        elect(A);
        svc.startPetition(B);
        assertTrue(svc.resign(A).ok());
        assertFalse(svc.petition().open());
    }

    @Test void vacancyDuringRecallVoteCancelsIt() {
        citizens(A, B, C);
        elect(A);
        openRecall(B);
        svc.vote(B, "YES");
        assertTrue(svc.resign(A).ok());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals("RECALL_CANCELLED", svc.results(1).get(0).outcome());
        assertTrue(notifier.recordedKeys().contains("election.result-recall-cancelled"));
        run(settings.voting());                                      // the old recall deadline does nothing
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());        // only the new nominations closed (nobody stood)
        assertFalse(notifier.announcedKeys().contains("election.recalled"));
        assertFalse(notifier.announcedKeys().contains("election.recall-failed"));
    }

    @Test void termEndDuringRecallVoteCancelsItAndIncumbentStays() {
        citizens(A, B, C);
        elect(A);
        run(ofDays(13));
        openRecall(B);                                              // vote would end 72 h later, after the term
        svc.vote(B, "YES"); svc.vote(C, "YES");
        run(ofDays(1));
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(Optional.of(A), offices.leader());
        assertEquals("RECALL_CANCELLED", svc.results(1).get(0).outcome());
        assertTrue(notifier.announcedKeys().contains("election.recall-cancelled"));
        run(ofHours(72));
        assertFalse(notifier.announcedKeys().contains("election.recalled"));
    }

    @Test void vacancyDuringReElectionOnlyVacates() {
        citizens(A, B);
        elect(A);
        run(settings.term());
        assertEquals(NOMINATIONS, svc.view().phase());
        Instant deadline = svc.view().deadline();
        long opened = notifier.announcedKeys().stream().filter("election.nominations-open"::equals).count();
        assertTrue(svc.resign(A).ok());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(deadline, svc.view().deadline());
        assertEquals(opened, notifier.announcedKeys().stream().filter("election.nominations-open"::equals).count());
        assertTrue(notifier.announcedKeys().contains("election.leader-resigned"));
    }

    @Test void leaderLeavingDuringReElectionOnlyVacates() {
        citizens(A, B);
        elect(A);
        run(settings.term());
        svc.stand(B, "b");
        Instant deadline = svc.view().deadline();
        assertTrue(citizenship.leave(A).ok());
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(deadline, svc.view().deadline());
        assertEquals(List.of(B), svc.view().candidates().stream().map(ElectionView.Candidate::uuid).toList());
    }

    @Test void resignationWhileIdleOpensNominations() {
        citizens(A, B);
        elect(A);
        run(settings.term());
        run(settings.nominations());                                 // nobody stood
        assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
        assertEquals(Optional.of(A), offices.leader());
        assertTrue(svc.resign(A).ok());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(clock.instant().plus(settings.nominations()), svc.view().deadline());
    }

    @Test void absenceIsMeasuredFromLastSeen() {
        elect(A);
        directory.seen(A, "A");
        run(ofDays(3));                                             // 3 + 10 days stays inside the 14-day term
        directory.seen(A, "A");                                     // seen again: the clock restarts
        run(ofDays(10));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
        run(ofSeconds(1));
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
    }

    @Test void leaderNeverSeenIsNotVacatedByAbsence() {
        elect(A);
        run(settings.term().minusSeconds(1));
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
        assertFalse(notifier.announcedKeys().contains("election.leader-absent"));
    }

    @Test void absenceDuringDowntimeIsReplayedInOrder() {
        elect(A);
        directory.seen(A, "A");
        Instant seen = clock.instant();
        run(ofDays(30));
        Instant vacatedAt = seen.plus(settings.leaderAbsent()).plusMillis(1);
        assertEquals(Optional.empty(), offices.leader());
        // vacancy day 10 -> nominations to 12 -> idle to 19 -> nominations to 21 -> idle to 28 -> nominations to 30
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(vacatedAt.plus(ofDays(20)), svc.view().deadline());
        List<String> keys = notifier.announcedKeys();
        int absent = keys.indexOf("election.leader-absent");
        assertEquals(List.of("election.leader-absent", "election.nominations-open", "election.no-candidates",
            "election.nominations-open", "election.no-candidates", "election.nominations-open"),
            keys.subList(absent, keys.size()));
    }

    @Test void absenceDuringRecallVoteVacatesAndCancelsIt() {
        citizens(A, B, C);
        elect(A);
        directory.seen(A, "A");
        run(ofDays(9));
        openRecall(B);
        run(ofDays(1).plusSeconds(1));
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals("RECALL_CANCELLED", svc.results(1).get(0).outcome());
    }

    @Test void petitionClosesWhenTheTermEnds() {
        citizens(A, B, C, D, E, F);
        elect(A);
        svc.startPetition(B);
        run(settings.term());
        assertFalse(svc.petition().open());
        assertFail("election.petition-closed", svc.signPetition(C));
    }

    @Test void newTermStartsWithoutOldPetition() {
        citizens(A, B, C, D, E, F);
        elect(A);
        svc.startPetition(B);
        run(settings.term());
        svc.stand(A, "again");
        run(settings.nominations());
        for (UUID u : List.of(A, B, C)) {
            svc.vote(u, "YES");
        }
        run(settings.voting());
        assertEquals(TERM, svc.view().phase());
        assertTrue(svc.startPetition(C).ok());                     // a fresh petition, not the old one
        assertEquals(List.of(C), svc.petition().signers());
    }

    @Test void winnerAlreadyAbsentWhenTakingOfficeDoesNotJamTheCycle() {
        Settings d = Settings.defaults();
        settings = new Settings(d.leaderTitle(), d.maxPolice(), d.rejoinCooldown(), d.judgeInactive(), ofDays(1),
            d.term(), d.nominations(), d.voting(), d.runoff(), d.turnoutExtension(), d.minTurnout(),
            d.reopenAfterNoCandidates(), d.recallThreshold(), d.recallCooldown(), d.statementMax(), d.lawNotice(),
            d.lawTitleMax(), d.lawTextMax(), d.inboxRetention(), d.displayZone(), d.cancelWord(), d.doneWord(), d.economyEnabled(), d.economy());
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        offices = new OfficeService(db, clock, settings, citizenship, notifier, new NoGroupSync());
        svc = new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, new Random(42L));
        citizens(A, B);
        directory.seen(A, "A");                                     // last seen before the election
        svc.openFirst(ADMIN);
        svc.stand(A, "a");
        run(settings.nominations());
        svc.vote(A, "YES"); svc.vote(B, "YES");
        run(settings.voting());                                     // A was last seen 5 days ago: > leaderAbsent
        Instant tookOffice = clock.instant();
        assertEquals(Optional.of(A), offices.leader());             // installed, no IllegalStateException
        assertEquals(TERM, svc.view().phase());
        run(ofDays(1));                                             // exactly leaderAbsent since taking office
        assertEquals(Optional.of(A), offices.leader());
        assertEquals(TERM, svc.view().phase());
        run(ofSeconds(1));
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(NOMINATIONS, svc.view().phase());
        assertEquals(tookOffice.plus(ofDays(1)).plusMillis(1).plus(settings.nominations()), svc.view().deadline());
        assertDoesNotThrow(() -> svc.stand(B, "b"));
    }
}
