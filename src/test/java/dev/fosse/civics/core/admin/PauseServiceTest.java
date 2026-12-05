package dev.fosse.civics.core.admin;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.notify.RecordEntry;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PauseServiceTest {
    static final UUID ADMIN = new UUID(0, 99);

    Database db;
    FakeClock clock;
    StoredNotifier notifier;
    PauseService pause;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        OnlineView nobody = new OnlineView() {
            @Override public Set<UUID> online() { return Set.of(); }
            @Override public void send(UUID to, String key, List<String> args) {}
        };
        notifier = new StoredNotifier(db, clock, nobody, List::of);
        pause = new PauseService(db, clock, notifier);
    }

    @Test void pauseAndResumeAreRecorded() {
        assertFalse(pause.paused());
        assertTrue(pause.pause(ADMIN).ok());
        assertTrue(pause.paused());
        clock.advance(Duration.ofMinutes(5));
        assertTrue(pause.resume(ADMIN).ok());
        assertFalse(pause.paused());
        List<RecordEntry> records = notifier.records(RecordType.ADMIN, 10, 0);
        assertEquals(2, records.size());
        assertEquals(List.of("admin.resumed-by", "admin.paused-by"), records.stream().map(RecordEntry::key).toList());
        assertEquals(ADMIN, records.get(0).actor());
        assertEquals(List.of(ADMIN.toString()), records.get(1).args());
    }

    @Test void doublePauseRefused() {
        assertTrue(pause.pause(ADMIN).ok());
        Outcome again = pause.pause(ADMIN);
        assertFalse(again.ok());
        assertEquals("admin.already-paused", again.key());
        assertTrue(pause.paused());
        assertEquals(1, notifier.records(RecordType.ADMIN, 10, 0).size());
    }

    @Test void resumeWhenNotPausedRefused() {
        Outcome o = pause.resume(ADMIN);
        assertFalse(o.ok());
        assertEquals("admin.not-paused", o.key());
        assertEquals(0, notifier.records(RecordType.ADMIN, 10, 0).size());
    }

    @Test void pauseIsStoredInTheGovernmentRow() {
        pause.pause(ADMIN);
        long at = db.tx(c -> Long.parseLong(TestDb.str(c, "SELECT paused_at FROM government WHERE id = 1")));
        assertEquals(clock.millis(), at);
        assertTrue(new PauseService(db, clock, notifier).paused(), "survives a restart");
        pause.resume(ADMIN);
        assertNull(db.tx(c -> TestDb.str(c, "SELECT paused_at FROM government WHERE id = 1")));
    }

    @Test void resumeTellsListenersThePausedDuration() {
        List<Duration> heard = new java.util.ArrayList<>();
        pause.onResume(heard::add);
        assertTrue(pause.pause(ADMIN).ok());
        clock.advance(Duration.ofHours(6));
        assertTrue(pause.resume(ADMIN).ok());
        assertEquals(List.of(Duration.ofHours(6)), heard);
        assertFalse(pause.resume(ADMIN).ok());
        assertEquals(1, heard.size(), "a refused resume tells nobody");
    }

    @Test void aFailingResumeListenerRollsTheResumeBack() {
        pause.onResume(d -> { throw new IllegalStateException("boom"); });
        assertTrue(pause.pause(ADMIN).ok());
        assertThrows(IllegalStateException.class, () -> pause.resume(ADMIN));
        assertTrue(pause.paused(), "the resume and the anchor shift commit together or not at all");
    }
}
