package dev.fosse.civics.core.law;

import static dev.fosse.civics.core.law.Law.Status.ACTIVE;
import static dev.fosse.civics.core.law.Law.Status.PENDING;
import static dev.fosse.civics.core.law.Law.Status.REPEALED;
import static java.time.Duration.ofHours;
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
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LawServiceTest {
    static final UUID L = new UUID(0, 1), P = new UUID(0, 2), A = new UUID(0, 3);

    Database db;
    FakeClock clock;
    RecordingNotifier notifier;
    CitizenshipService citizenship;
    OfficeService offices;
    LawService laws;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        citizenship = new CitizenshipService(db, clock, Settings.defaults(), notifier);
        offices = new OfficeService(db, clock, Settings.defaults(), citizenship, notifier, new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        });
        laws = new LawService(db, clock, Settings.defaults(), offices, notifier);
    }

    void elect(UUID who) {
        assertTrue(citizenship.join(who).ok());
        offices.installLeader(who, clock.instant().plus(Duration.ofDays(14)));
    }

    void run(Duration d) {
        clock.advance(d);
        laws.processDue();
    }

    @Test void enactedLawIsPendingForNoticePeriodThenActive() {
        elect(L);
        assertTrue(laws.enact(L, "No griefing", "Do not grief.", 50, 10).ok());
        assertEquals(PENDING, laws.get(1).get().status(clock.instant()));
        assertEquals(List.of(), laws.active());
        run(ofHours(24));
        assertEquals(1, laws.active().size());
        assertEquals(ACTIVE, laws.get(1).get().status(clock.instant()));
        assertEquals(List.of("law.enacted", "law.in-effect"), notifier.announcedKeys());
        assertEquals(List.of("law.enacted", "law.in-effect"), notifier.recordedKeys());
        assertEquals(RecordType.LAW, notifier.records.get(0).type());
        assertEquals(L, notifier.records.get(0).actor());
        assertNull(notifier.records.get(1).actor());
    }

    @Test void activationAnnouncedOnceAcrossRestarts() {
        elect(L);
        assertTrue(laws.enact(L, "No griefing", "Do not grief.", 50, 10).ok());
        run(ofHours(24));
        laws.processDue();
        LawService restarted = new LawService(db, clock, Settings.defaults(), offices, notifier);
        restarted.processDue();
        clock.advance(ofHours(5));
        restarted.processDue();
        assertEquals(List.of("law.enacted", "law.in-effect"), notifier.announcedKeys());
        assertEquals(1, restarted.active().size());
    }

    @Test void pendingLawIsNotAnnouncedBeforeItsTime() {
        elect(L);
        assertTrue(laws.enact(L, "t", "x", 0, 0).ok());
        run(ofHours(23));
        assertEquals(List.of("law.enacted"), notifier.announcedKeys());
        assertEquals(List.of(), laws.active());
    }

    @Test void repealIsImmediateAndNumbersAreNeverReused() {
        elect(L);
        assertTrue(laws.enact(L, "One", "first", 0, 0).ok());
        run(ofHours(24));
        assertTrue(laws.repeal(L, 1).ok());
        assertEquals(REPEALED, laws.get(1).get().status(clock.instant()));
        assertEquals(List.of(), laws.active());
        assertTrue(laws.enact(L, "Two", "second", 0, 0).ok());
        assertEquals(2, laws.all().size());
        assertEquals(Optional.of("Two"), laws.get(2).map(Law::title));
        assertEquals(List.of(1, 2), laws.all().stream().map(Law::number).toList());
        assertEquals(RecordType.LAW, notifier.records.stream().filter(r -> r.key().equals("law.repealed"))
            .findFirst().get().type());
        assertTrue(notifier.announcedKeys().contains("law.repealed"));
    }

    @Test void repealingLastLawStillNeverReusesItsNumber() {
        elect(L);
        assertTrue(laws.enact(L, "One", "first", 0, 0).ok());
        assertTrue(laws.repeal(L, 1).ok());
        assertTrue(laws.enact(L, "Two", "second", 0, 0).ok());
        assertEquals(2, laws.get(2).get().number());
    }

    @Test void repealingPendingLawMeansItNeverTakesEffect() {
        elect(L);
        assertTrue(laws.enact(L, "One", "first", 0, 0).ok());
        assertTrue(laws.repeal(L, 1).ok());
        run(ofHours(48));
        assertEquals(List.of(), laws.active());
        assertEquals(List.of("law.enacted", "law.repealed"), notifier.announcedKeys());
    }

    @Test void repealUnknownOrTwiceFails() {
        elect(L);
        assertEquals("law.unknown", laws.repeal(L, 7).key());
        assertTrue(laws.enact(L, "One", "first", 0, 0).ok());
        assertTrue(laws.repeal(L, 1).ok());
        Outcome again = laws.repeal(L, 1);
        assertFalse(again.ok());
        assertEquals("law.already-repealed", again.key());
    }

    @Test void onlyLeaderEnactsOrRepeals() {
        elect(L);
        assertEquals("office.not-leader", laws.enact(P, "t", "x", 0, 0).key());
        assertTrue(laws.enact(L, "t", "x", 0, 0).ok());
        assertEquals("office.not-leader", laws.repeal(P, 1).key());
        assertEquals(1, laws.all().size());
        assertEquals(PENDING, laws.get(1).get().status(clock.instant()));
    }

    @Test void limitsEnforced() {
        elect(L);
        assertEquals("law.title-too-long", laws.enact(L, "x".repeat(41), "x", 0, 0).key());
        assertTrue(laws.enact(L, "x".repeat(40), "x", 0, 0).ok());
        assertEquals("law.text-too-long", laws.enact(L, "t", "x".repeat(1501), 0, 0).key());
        assertTrue(laws.enact(L, "t", "x".repeat(1500), 0, 0).ok());
        assertEquals("law.bad-number", laws.enact(L, "t", "x", -1, 0).key());
        assertEquals("law.bad-number", laws.enact(L, "t", "x", 0, -1).key());
        assertEquals("law.title-blank", laws.enact(L, "  ", "x", 0, 0).key());
        assertEquals("law.text-blank", laws.enact(L, "t", "\n ", 0, 0).key());
        assertEquals(2, laws.all().size());
    }

    @Test void textStoredVerbatim() {
        elect(L);
        String title = "<red>Rule§c";
        String text = "line one\n<bold>line two§l";
        assertTrue(laws.enact(L, title, text, 5, 6).ok());
        Law law = laws.get(1).get();
        assertEquals(title, law.title());
        assertEquals(text, law.text());
        assertEquals(5, law.maxFine());
        assertEquals(6, law.maxJailMinutes());
        assertEquals(L, law.enactedBy());
        assertEquals(clock.instant(), law.enactedAt());
        assertEquals(clock.instant().plus(ofHours(24)), law.effectiveAt());
    }

    @Test void noLeaderNoLaws() {
        assertTrue(citizenship.join(A).ok());
        assertFalse(laws.enact(A, "t", "x", 0, 0).ok());
    }

    @Test void vacancyKeepsExistingLawsInForceButBlocksChanges() {
        elect(L);
        assertTrue(laws.enact(L, "t", "x", 0, 0).ok());
        run(ofHours(24));
        offices.vacateLeader();
        assertEquals(1, laws.active().size());
        assertEquals("office.not-leader", laws.enact(L, "u", "y", 0, 0).key());
        assertEquals("office.not-leader", laws.repeal(L, 1).key());
    }

    @Test void versionIncrementsOnEnactRepealAndActivation() {
        elect(L);
        long v0 = laws.version();
        assertTrue(laws.enact(L, "t", "x", 0, 0).ok());
        long v1 = laws.version();
        assertTrue(v1 > v0);
        run(ofHours(24));
        long v2 = laws.version();
        assertTrue(v2 > v1);
        laws.processDue();
        assertEquals(v2, laws.version());
        assertTrue(laws.repeal(L, 1).ok());
        assertTrue(laws.version() > v2);
        assertEquals(laws.version(), new LawService(db, clock, Settings.defaults(), offices, notifier).version());
    }

    @Test void failedCallsDoNotChangeVersion() {
        elect(L);
        long v = laws.version();
        laws.enact(P, "t", "x", 0, 0);
        laws.enact(L, "", "x", 0, 0);
        laws.repeal(L, 3);
        assertEquals(v, laws.version());
    }

    @Test void settingsAreReadThroughTheSupplierOnEveryCall() {
        Settings[] current = {Settings.defaults()};
        LawService live = new LawService(db, clock, () -> current[0], offices, notifier);
        elect(L);
        String title = "x".repeat(41);
        assertEquals("law.title-too-long", live.enact(L, title, "t", 0, 0).key());
        Settings d = Settings.defaults();
        current[0] = new Settings(d.leaderTitle(), d.maxPolice(), d.rejoinCooldown(), d.judgeInactive(),
            d.leaderAbsent(), d.term(), d.nominations(), d.voting(), d.runoff(), d.turnoutExtension(),
            d.minTurnout(), d.reopenAfterNoCandidates(), d.recallThreshold(), d.recallCooldown(), d.statementMax(),
            d.lawNotice(), 60, d.lawTextMax(), d.inboxRetention(), d.displayZone(), d.cancelWord(), d.doneWord(), d.economyEnabled(), d.economy());
        assertTrue(live.enact(L, title, "t", 0, 0).ok());
    }
}
