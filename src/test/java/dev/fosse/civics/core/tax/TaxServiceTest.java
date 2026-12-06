package dev.fosse.civics.core.tax;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TaxServiceTest {
    static final UUID L = new UUID(0, 1), OTHER = new UUID(0, 2);

    Database db;
    FakeClock clock;
    RecordingNotifier notifier;
    OfficeService offices;
    AtomicReference<Settings> settings;
    TaxService tax;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new RecordingNotifier();
        settings = new AtomicReference<>(Settings.defaults());
        CitizenshipService citizenship = new CitizenshipService(db, clock, Settings.defaults(), notifier);
        GroupSync noSync = new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        };
        offices = new OfficeService(db, clock, settings::get, citizenship, notifier, noSync);
        assertTrue(citizenship.join(L).ok());
        offices.installLeader(L, clock.instant().plus(Duration.ofDays(30)));
        tax = new TaxService(db, clock, settings::get, offices, notifier);
    }

    static TaxRates rates(long flat) {
        return new TaxRates(flat, 0, 0, 0, 0, 0);
    }

    @Test void periodMathIsUtcAndAnchored() {
        clock.set("2026-01-07T12:00:00Z");
        assertEquals(0, tax.currentPeriod());
        assertEquals(Instant.parse("2026-01-12T00:00:00Z"), tax.periodEnd(0));
        clock.set("2026-03-30T00:00:00Z");
        assertEquals(12, tax.currentPeriod());
    }

    @Test void changeMoreThan24hBeforeBoundaryAppliesNextPeriod() {
        clock.set("2026-01-10T23:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        assertEquals(1, tax.pending().get().effectivePeriod());
        assertEquals(Instant.parse("2026-01-12T00:00:00Z"), tax.pending().get().effectiveAt());
        assertEquals(5, tax.pending().get().rates().flat());
        assertEquals(List.of("tax.change-announced"), notifier.announcedKeys());
        assertEquals(List.of("2026-01-12 00:00 UTC"), notifier.announcements.get(0).args(),
            "the start in the display zone, not a raw instant");
        assertEquals(0, notifier.records.size());
    }

    @Test void changeLessThan24hBeforeBoundarySkipsAPeriod() {
        clock.set("2026-01-11T01:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        assertEquals(2, tax.pending().get().effectivePeriod());
        assertEquals(0, tax.ratesFor(1).flat());
        assertEquals(5, tax.ratesFor(2).flat());
    }

    @Test void secondChangeReplacesPending() {
        clock.set("2026-01-10T23:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        assertEquals(1, tax.pending().get().effectivePeriod());
        clock.set("2026-01-11T01:00:00Z");
        assertTrue(tax.set(L, rates(7)).ok());
        assertEquals(7, tax.pending().get().rates().flat());
        assertEquals(2, tax.pending().get().effectivePeriod());
        int pendingRows = db.tx(c -> TestDb.count(c, "SELECT COUNT(*) FROM tax_rates WHERE effective_period > 0"));
        assertEquals(1, pendingRows);
        assertEquals(0, tax.ratesFor(1).flat());
    }

    @Test void changeExactly24hBeforeBoundaryAppliesThatBoundary() {
        clock.set("2026-01-11T00:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        assertEquals(1, tax.pending().get().effectivePeriod());
    }

    @Test void zeroNoticeAtExactPeriodStartNeverOverwritesInForceRow() {
        Settings d = Settings.defaults();
        Settings.Economy e = d.economy();
        settings.set(withEconomy(d, economy(e, Duration.ZERO, 20, 500, 1000, 50)));
        clock.set("2026-01-12T00:00:00Z");
        assertEquals(1, tax.currentPeriod());
        assertTrue(tax.set(L, rates(5)).ok());
        assertEquals(2, tax.pending().get().effectivePeriod());
        assertEquals(0, tax.ratesFor(1).flat());
    }

    @Test void inForceRatesAreNeverTouchedBySet() {
        clock.set("2026-01-07T00:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        clock.set("2026-01-13T00:00:00Z");
        assertTrue(tax.pending().isEmpty());
        assertEquals(5, tax.ratesFor(tax.currentPeriod()).flat());
        assertTrue(tax.set(L, rates(8)).ok());
        assertEquals(5, tax.ratesFor(1).flat());
        assertEquals(8, tax.ratesFor(2).flat());
    }

    @Test void capsEnforcedPerField() {
        assertOverCap(new TaxRates(21, 0, 0, 0, 0, 0), "flat", "20");
        assertOverCap(new TaxRates(0, 501, 0, 0, 0, 0), "wealth", "500");
        assertOverCap(new TaxRates(0, 0, 1001, 0, 0, 0), "fee", "1000");
        assertOverCap(new TaxRates(0, 0, 0, 51, 0, 0), "salary-leader", "50");
        assertOverCap(new TaxRates(0, 0, 0, 0, 51, 0), "salary-judge", "50");
        assertOverCap(new TaxRates(0, 0, 0, 0, 0, 51), "salary-police", "50");
        assertTrue(tax.set(L, new TaxRates(20, 500, 1000, 50, 50, 50)).ok());
        assertFalse(tax.set(L, rates(-1)).ok());
        assertTrue(tax.pending().isPresent());
    }

    void assertOverCap(TaxRates r, String field, String cap) {
        Outcome o = tax.set(L, r);
        assertFalse(o.ok());
        assertEquals("tax.over-cap", o.key());
        assertEquals(List.of(field, cap), o.args());
        assertTrue(tax.pending().isEmpty());
    }

    @Test void nonLeaderIsRefused() {
        Outcome o = tax.set(OTHER, rates(5));
        assertFalse(o.ok());
        assertEquals("office.not-leader", o.key());
        assertTrue(tax.pending().isEmpty());
    }

    @Test void loweredCharterCapClampsStoredRate() {
        clock.set("2026-01-07T00:00:00Z");
        assertTrue(tax.set(L, new TaxRates(20, 500, 1000, 50, 40, 30)).ok());
        Settings d = Settings.defaults();
        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 10, 100, 200, 5)));
        TaxRates r = tax.ratesFor(1);
        assertEquals(new TaxRates(10, 100, 200, 5, 5, 5), r);
        assertEquals(r, tax.pending().get().rates());
    }

    @Test void announceClampsReportsEachOverCapFieldOnce() {
        clock.set("2026-01-07T00:00:00Z");
        assertTrue(tax.set(L, rates(20)).ok());
        notifier.announcements.clear();
        tax.announceClamps();
        assertTrue(notifier.announcements.isEmpty());
        Settings d = Settings.defaults();
        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 10, 500, 1000, 50)));
        tax.announceClamps();
        assertEquals(1, notifier.announcements.size());
        assertEquals("tax.clamped", notifier.announcements.get(0).key());
        assertEquals(List.of("flat", "10"), notifier.announcements.get(0).args());
    }

    @Test void announceClampsDoesNotRepeatTheSameClampsAtEveryStartOrReload() {
        clock.set("2026-01-07T00:00:00Z");
        assertTrue(tax.set(L, rates(20)).ok());
        notifier.announcements.clear();
        Settings d = Settings.defaults();
        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 10, 500, 1000, 50)));
        tax.announceClamps();
        tax.announceClamps(); // a reload
        tax.announceClamps(); // a restart
        assertEquals(1, notifier.announcements.size());

        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 8, 500, 1000, 50)));
        tax.announceClamps(); // the cap changed: announced again
        assertEquals(2, notifier.announcements.size());
        assertEquals(List.of("flat", "8"), notifier.announcements.get(1).args());

        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 50, 500, 1000, 50)));
        tax.announceClamps(); // no clamp any more
        settings.set(withEconomy(d, economy(d.economy(), d.economy().rateNotice(), 8, 500, 1000, 50)));
        tax.announceClamps(); // the same clamp back again after it was lifted
        assertEquals(3, notifier.announcements.size());
    }

    @Test void negativeValueIsRefusedWithField() {
        Outcome o = tax.set(L, new TaxRates(0, 0, -1, 0, 0, 0));
        assertFalse(o.ok());
        assertEquals("tax.negative", o.key());
        assertEquals(List.of("fee"), o.args());
    }

    @Test void pauseShiftMovesBoundaries() {
        tax.shiftAnchor(Duration.ofHours(6));
        assertEquals(Instant.parse("2026-01-12T06:00:00Z"), tax.periodEnd(0));
        tax.shiftAnchor(Duration.ofHours(6));
        assertEquals(Instant.parse("2026-01-12T12:00:00Z"), tax.periodEnd(0));
        clock.set("2026-01-12T05:00:00Z");
        assertEquals(0, tax.currentPeriod());
    }

    @Test void noLeaderNoChangeButRatesPersist() {
        clock.set("2026-01-07T00:00:00Z");
        assertTrue(tax.set(L, rates(5)).ok());
        offices.vacateLeader();
        assertEquals("office.not-leader", tax.set(L, rates(9)).key());
        clock.set("2026-01-13T00:00:00Z");
        assertEquals(5, tax.ratesFor(tax.currentPeriod()).flat());
        clock.set("2026-06-01T00:00:00Z");
        assertEquals(5, tax.ratesFor(tax.currentPeriod()).flat());
    }

    @Test void salaryPicksByOffice() {
        TaxRates r = new TaxRates(0, 0, 0, 1, 2, 3);
        assertEquals(1, r.salary(Office.LEADER));
        assertEquals(2, r.salary(Office.JUDGE));
        assertEquals(3, r.salary(Office.POLICE));
    }

    private static Settings.Economy economy(Settings.Economy e, Duration notice, long flat, int wealth, int fee,
                                            long salary) {
        return new Settings.Economy(e.currencySingular(), e.currencyPlural(), e.rate(), e.bankReach(),
            e.taxPeriod(), e.taxAnchor(), notice, e.activityThreshold(), e.afkSource(), e.idleAfter(),
            e.activityFlush(), flat, wealth, fee, salary, e.leaderSelfGrant());
    }

    private static Settings withEconomy(Settings s, Settings.Economy e) {
        return new Settings(s.leaderTitle(), s.maxPolice(), s.rejoinCooldown(), s.judgeInactive(), s.leaderAbsent(),
            s.term(), s.nominations(), s.voting(), s.runoff(), s.turnoutExtension(), s.minTurnout(),
            s.reopenAfterNoCandidates(), s.recallThreshold(), s.recallCooldown(), s.statementMax(), s.lawNotice(),
            s.lawTitleMax(), s.lawTextMax(), s.inboxRetention(), s.displayZone(), s.cancelWord(), s.doneWord(),
            s.economyEnabled(), e);
    }
}
