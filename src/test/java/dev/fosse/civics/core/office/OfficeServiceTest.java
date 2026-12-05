package dev.fosse.civics.core.office;

import static dev.fosse.civics.core.office.Office.JUDGE;
import static dev.fosse.civics.core.office.Office.POLICE;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OfficeServiceTest {
    static final UUID L = new UUID(0, 1), P1 = new UUID(0, 2), P2 = new UUID(0, 3), P3 = new UUID(0, 4),
        X = new UUID(0, 5), OUTSIDER = new UUID(0, 6), ALT = new UUID(0, 7), ADMIN = new UUID(0, 99);
    static final Map<UUID, String> NAMES = Map.of(L, "L", P1, "P1", P2, "P2", P3, "P3", X, "X", ALT, "ALT");

    static final class FakeGroupSync implements GroupSync {
        final List<String> calls = new ArrayList<>();
        List<String> calls() { return calls; }
        @Override public void set(UUID player, Office office, boolean member) {
            calls.add("set " + NAMES.get(player) + " " + office + " " + member);
        }
        @Override public void reconcile(Map<UUID, Office> holders) { calls.add("reconcile " + holders.size()); }
    }

    FakeClock clock;
    RecordingNotifier notifier;
    CitizenshipService citizenship;
    FakeGroupSync sync;
    OfficeService offices;
    Instant later;

    Database db;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        citizenship = new CitizenshipService(db, clock, Settings.defaults(), notifier);
        sync = new FakeGroupSync();
        offices = new OfficeService(db, clock, Settings.defaults(), citizenship, notifier, sync);
        later = clock.instant().plusSeconds(86400);
    }

    void citizens(UUID... ids) {
        for (UUID id : ids) {
            assertTrue(citizenship.join(id).ok());
        }
    }

    @Test void leaderAppointsUpToMaxPolice() {
        citizens(L, P1, P2, P3); offices.installLeader(L, later);
        assertTrue(offices.appoint(L, P1, POLICE).ok());
        assertTrue(offices.appoint(L, P2, POLICE).ok());
        assertEquals("office.police-full", offices.appoint(L, P3, POLICE).key());
        assertEquals(List.of("set P1 POLICE true", "set P2 POLICE true"), sync.calls().subList(1, 3));
        assertEquals(List.of(P1, P2), offices.police());
    }

    @Test void groupsAreNotTouchedWhenTheTransactionRollsBack() {
        citizens(L, P1, P2);
        offices.installLeader(L, later);
        assertTrue(offices.appoint(L, P2, JUDGE).ok());
        List<String> before = List.copyOf(sync.calls());
        assertThrows(IllegalStateException.class, () -> db.run(c -> {
            assertTrue(offices.appoint(L, P1, POLICE).ok());
            assertTrue(offices.dismiss(L, P2).ok());
            offices.installLeader(P1, later);
            offices.vacateLeader();
            assertEquals(before, sync.calls(), "no group change before the commit");
            throw new java.sql.SQLException("boom");
        }));
        assertEquals(before, sync.calls());
        assertEquals(Optional.of(L), offices.leader());
        assertEquals(List.of(), offices.police());
    }

    @Test void groupsChangeAfterTheCommit() {
        citizens(L, P1);
        offices.installLeader(L, later);
        int before = sync.calls().size();
        db.run(c -> {
            assertTrue(offices.appoint(L, P1, POLICE).ok());
            assertEquals(before, sync.calls().size());
        });
        assertEquals("set P1 POLICE true", sync.calls().get(before));
    }

    @Test void onePersonOneOffice() {
        citizens(L, P1); offices.installLeader(L, later);
        assertTrue(offices.appoint(L, P1, POLICE).ok());
        assertEquals("office.already-holds", offices.appoint(L, P1, JUDGE).key());
        assertEquals(Optional.empty(), offices.judge());
    }

    @Test void judgeSeatTakenAndLeaderCannotAppointSelf() {
        citizens(L, P1, P2); offices.installLeader(L, later);
        assertTrue(offices.appoint(L, P1, JUDGE).ok());
        assertEquals("office.judge-taken", offices.appoint(L, P2, JUDGE).key());
        assertEquals("office.self", offices.appoint(L, L, POLICE).key());
        assertEquals(Optional.of(P1), offices.judge());
    }

    @Test void onlyLeaderAppoints() {
        citizens(L, P1, P2); offices.installLeader(L, later);
        assertEquals("office.not-leader", offices.appoint(P1, P2, POLICE).key());
        assertEquals("office.not-leader", offices.dismiss(P1, P2).key());
    }

    @Test void noLeaderMeansNoAppointing() {
        citizens(P1, P2);
        assertEquals("office.not-leader", offices.appoint(P1, P2, POLICE).key());
    }

    @Test void altAndNonCitizenRefused() {
        citizens(L, ALT); offices.installLeader(L, later);
        citizenship.setAlt(ADMIN, ALT, true);
        assertEquals("office.is-alt", offices.appoint(L, ALT, POLICE).key());
        assertEquals("office.not-citizen", offices.appoint(L, OUTSIDER, POLICE).key());
        assertEquals(List.of(), offices.police());
    }

    @Test void newLeaderDropsOldOffice() {
        citizens(L, P1); offices.installLeader(L, later);
        offices.appoint(L, P1, JUDGE);
        offices.installLeader(P1, later);
        assertEquals(Optional.empty(), offices.judge());
        assertEquals(Optional.of(P1), offices.leader());
        assertEquals(Optional.of(Office.LEADER), offices.officeOf(P1));
        assertTrue(sync.calls().contains("set P1 JUDGE false"));
        assertTrue(sync.calls().contains("set P1 LEADER true"));
        assertTrue(sync.calls().contains("set L LEADER false"));
    }

    @Test void leavingCitizenshipRemovesOffice() {
        citizens(L, P1); offices.installLeader(L, later);
        offices.appoint(L, P1, POLICE);
        assertTrue(citizenship.leave(P1).ok());
        assertEquals(List.of(), offices.police());
        assertEquals(Optional.empty(), offices.officeOf(P1));
        assertTrue(sync.calls().contains("set P1 POLICE false"));
    }

    @Test void appointeesSurviveLeaderChange() {
        citizens(L, P1, X); offices.installLeader(L, later);
        offices.appoint(L, P1, POLICE);
        offices.vacateLeader();
        assertEquals(Optional.empty(), offices.leader());
        offices.installLeader(X, later);
        assertEquals(List.of(P1), offices.police());
        assertEquals(Optional.of(X), offices.leader());
    }

    @Test void dismissRemovesOfficeAndNotifies() {
        citizens(L, P1, P2); offices.installLeader(L, later);
        offices.appoint(L, P1, POLICE);
        assertEquals("office.dismiss-not-holder", offices.dismiss(L, P2).key());
        assertTrue(offices.dismiss(L, P1).ok());
        assertEquals(List.of(), offices.police());
        assertTrue(sync.calls().contains("set P1 POLICE false"));
        assertTrue(notifier.toldKeys().contains("office.dismissed"));
        assertTrue(notifier.announcedKeys().contains("office.dismissed-announce"));
    }

    @Test void holdersListsEveryone() {
        citizens(L, P1, P2); offices.installLeader(L, later);
        offices.appoint(L, P1, POLICE); offices.appoint(L, P2, JUDGE);
        assertEquals(Map.of(L, Office.LEADER, P1, POLICE, P2, JUDGE), offices.holders());
    }
}
