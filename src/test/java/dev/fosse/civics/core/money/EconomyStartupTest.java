package dev.fosse.civics.core.money;

import static java.time.Duration.ofDays;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.activity.AfkSource;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EconomyStartupTest {
    static final UUID A = new UUID(0, 1), ADMIN = new UUID(0, 99);

    /** Every observable step, in the order it happened. */
    final List<String> events = new ArrayList<>();

    final class Events extends RecordingNotifier {
        @Override public void tell(UUID to, String key, String... args) {
            events.add("tell " + key);
            super.tell(to, key, args);
        }

        @Override public void announce(String key, String... args) {
            events.add("announce " + key);
            super.announce(key, args);
        }

        @Override public void record(RecordType type, UUID actor, String key, String... args) {
            events.add("record " + key);
            super.record(type, actor, key, args);
        }
    }

    final EconomyStartup.Log log = new EconomyStartup.Log() {
        @Override public void info(String message) { events.add("info " + message); }
        @Override public void warn(String message) { events.add("warn " + message); }
        @Override public void error(String message) { events.add("error " + message); }
    };

    Database db;
    FakeClock clock;
    Events notifier;
    Settings settings;
    Ledger ledger;
    TaxService tax;
    PeriodCloser closer;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        notifier = new Events();
        settings = Settings.defaults();
        CitizenshipService citizenship = new CitizenshipService(db, clock, () -> settings, notifier);
        OfficeService offices = new OfficeService(db, clock, () -> settings, citizenship, notifier, new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        });
        tax = new TaxService(db, clock, () -> settings, offices, notifier);
        ledger = new Ledger(db, clock);
        DebtService debts = new DebtService(db, clock, ledger, notifier);
        AfkSource never = new AfkSource() {
            @Override public boolean isAfk(UUID player) { return false; }
            @Override public String describe() { return "never"; }
        };
        ActivityTracker activity = new ActivityTracker(db, clock, () -> never, () -> false, tax::currentPeriod);
        closer = new PeriodCloser(db, () -> settings, tax, ledger, debts, activity, citizenship, offices,
            new PauseService(db, clock, notifier), notifier);
        assertTrue(citizenship.join(A).ok());
    }

    void sql(String statement) {
        db.run(c -> {
            try (var ps = c.prepareStatement(statement)) {
                ps.executeUpdate();
            }
        });
    }

    long lastClosed() {
        return db.tx(c -> Long.parseLong(TestDb.str(c, "SELECT last_closed_period FROM economy_meta WHERE id = 1")));
    }

    @Test void cleanStartAuditsAndLogsOnly() {
        Ledger.Audit audit = EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        assertTrue(audit.ok());
        assertEquals(tax.currentPeriod() - 1, lastClosed(), "the first run starts counting from now (R5)");
        assertEquals(List.of("info Civics money audit passed: 0 units in circulation."), events);
    }

    /** Close missed periods, then announce clamps, then audit (record on mismatch), then the rate warning. */
    @Test void stepsRunInOrder() {
        closer.processDue(); // the economy existed before this start
        ledger.mint(Ledger.account(A), 110, MoneyType.ADMIN_MINT, ADMIN, "test");
        sql("UPDATE tax_rates SET flat = 10, wealth_bp = 900 WHERE effective_period = 0"); // 9% > the 5% cap
        sql("INSERT INTO activity(uuid, period, seconds) VALUES('" + A + "', " + tax.currentPeriod() + ", 3600)");
        ledger.lockRate(20); // config says 10
        clock.advance(ofDays(7)); // the period ended while the server was down
        sql("UPDATE accounts SET balance = balance + 7 WHERE id = 'TREASURY'"); // money no ledger row explains
        events.clear();

        Ledger.Audit audit = EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);

        assertFalse(audit.ok());
        assertEquals(tax.currentPeriod() - 1, lastClosed(), "the missed period was closed");
        assertEquals(List.of("tell tax.collected", "announce tax.clamped", "error", "record admin.audit-mismatch-record",
            "warn"), events.stream().map(e -> e.startsWith("error ") ? "error"
                : e.startsWith("warn ") ? "warn" : e).toList());
        assertTrue(events.get(4).contains("20 per diamond is locked in"), events.get(4));
        assertEquals(List.of("117", "110"), notifier.records.get(0).args(),
            "balances and minted minus burned in the record");
    }

    @Test void theSameAuditMismatchIsRecordedOnceButLoggedAtEveryStart() {
        sql("UPDATE accounts SET balance = balance + 7 WHERE id = 'TREASURY'");
        EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        assertEquals(1, notifier.records.size());
        assertEquals(2, events.stream().filter(e -> e.startsWith("error ")).count());

        sql("UPDATE accounts SET balance = balance + 1 WHERE id = 'TREASURY'"); // a different mismatch
        EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        assertEquals(2, notifier.records.size());
        assertEquals(List.of("8", "0"), notifier.records.get(1).args());

        sql("UPDATE accounts SET balance = 0 WHERE id = 'TREASURY'"); // fixed: passes
        EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        sql("UPDATE accounts SET balance = 8 WHERE id = 'TREASURY'"); // the same figures again later
        EconomyStartup.run(ledger, tax, closer, notifier, () -> settings, log);
        assertEquals(3, notifier.records.size());
    }

    @Test void rateWarningOnlyWhenTheLockedRateDiffers() {
        EconomyStartup.warnIfRateDiffers(ledger, () -> settings, log);
        ledger.lockRate(10);
        EconomyStartup.warnIfRateDiffers(ledger, () -> settings, log);
        assertTrue(events.isEmpty(), events.toString());
    }
}
