package dev.fosse.civics.core.citizen;

import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CitizenshipServiceTest {
    static final UUID A = new UUID(0, 1), B = new UUID(0, 2), ADMIN = new UUID(0, 99);
    FakeClock clock;
    RecordingNotifier notifier;
    CitizenshipService svc;

    @BeforeEach void setUp() {
        Database db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        svc = new CitizenshipService(db, clock, Settings.defaults(), notifier);
    }

    @Test void joinThenLeaveThenCooldown() {
        assertTrue(svc.join(A).ok());
        assertFalse(svc.join(A).ok());
        assertTrue(svc.leave(A).ok());
        assertFalse(svc.isCitizen(A));
        Outcome o = svc.join(A);
        assertEquals("citizen.cooldown", o.key());
        assertEquals(List.of("7d"), o.args());
        clock.advance(ofDays(7));
        assertTrue(svc.join(A).ok());
    }

    @Test void blockerStopsLeaving() {
        svc.join(A);
        svc.addBlocker(u -> Optional.of(Outcome.fail("x.blocked")));
        assertEquals("x.blocked", svc.leave(A).key());
        assertTrue(svc.isCitizen(A));
    }

    @Test void leaveListenersRun() {
        svc.join(A);
        List<UUID> seen = new ArrayList<>();
        List<Boolean> stillCitizen = new ArrayList<>();
        svc.onLeave(u -> {
            seen.add(u);
            stillCitizen.add(svc.isCitizen(u));
        });
        svc.leave(A);
        assertEquals(List.of(A), seen);
        assertEquals(List.of(false), stillCitizen);
    }

    @Test void leaveWhenNotCitizenFails() {
        assertEquals("citizen.not-you", svc.leave(A).key());
    }

    @Test void altsAreCitizensButNotEligible() {
        svc.join(A);
        svc.join(B);
        assertTrue(svc.setAlt(ADMIN, B, true).ok());
        assertEquals(List.of(A), svc.eligible());
        assertEquals(List.of(A, B), svc.citizens());
        assertTrue(svc.isCitizen(B));
        assertTrue(svc.isAlt(B));
        assertFalse(svc.isAlt(A));
        assertEquals(RecordType.ADMIN, notifier.records.get(0).type());
        assertEquals(ADMIN, notifier.records.get(0).actor());
    }

    @Test void setAltOnNonCitizenFails() {
        assertEquals("citizen.not", svc.setAlt(ADMIN, A, true).key());
    }

    @Test void historyAnswersWasCitizenAt() {
        svc.join(A);
        Instant t1 = clock.instant();
        clock.advance(ofDays(1));
        svc.leave(A);
        assertTrue(svc.wasCitizenAt(A, t1));
        assertFalse(svc.wasCitizenAt(A, clock.instant()));
        assertFalse(svc.wasCitizenAt(B, t1));
    }
}
