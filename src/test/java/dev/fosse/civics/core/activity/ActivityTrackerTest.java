package dev.fosse.civics.core.activity;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ActivityTrackerTest {
    static final UUID A = new UUID(0, 1);
    static final UUID B = new UUID(0, 2);

    Database db;
    FakeClock clock;
    Set<UUID> afk;
    boolean paused;
    long period;
    ActivityTracker tracker;
    AfkSource source = new AfkSource() {
        @Override public boolean isAfk(UUID p) { return afk.contains(p); }
        @Override public String describe() { return "test"; }
    };

    ActivityTracker newTracker() {
        return new ActivityTracker(db, clock, () -> source, () -> paused, () -> period);
    }

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        afk = new HashSet<>();
        paused = false;
        period = 0;
        tracker = newTracker();
    }

    @Test void countsOnlyOnlineNonAfkUnpaused() {
        afk.add(B);
        tracker.tick(List.of(A, B));
        paused = true;
        tracker.tick(List.of(A));
        assertEquals(1, tracker.seconds(A, 0));
        assertEquals(0, tracker.seconds(B, 0));
    }

    @Test void secondsAreSplitByPeriod() {
        for (int i = 0; i < 3; i++) tracker.tick(List.of(A));
        period = 1;
        for (int i = 0; i < 2; i++) tracker.tick(List.of(A));
        assertEquals(3, tracker.seconds(A, 0));
        assertEquals(2, tracker.seconds(A, 1));
    }

    @Test void flushPersistsAndAReloadedTrackerSeesIt() {
        for (int i = 0; i < 4; i++) tracker.tick(List.of(A));
        tracker.flush();
        tracker.tick(List.of(A));
        tracker.flush(A);
        assertEquals(5, newTracker().seconds(A, 0));
    }

    @Test void unflushedSecondsAreLostOnCrashButFlushedAreNot() {
        for (int i = 0; i < 30; i++) tracker.tick(List.of(A));
        tracker.flush();
        for (int i = 0; i < 5; i++) tracker.tick(List.of(A));
        assertEquals(35, tracker.seconds(A, 0));
        assertEquals(30, newTracker().seconds(A, 0));
    }

    @Test void listenersGetOneCallPerActiveSecond() {
        afk.add(B);
        List<String> calls = new ArrayList<>();
        tracker.addListener((id, s) -> calls.add(id + ":" + s));
        tracker.tick(List.of(A, B));
        tracker.tick(List.of(A));
        assertEquals(List.of(A + ":1", A + ":1"), calls);
    }

    @Test void swappedSourceTakesEffectOnTheNextTick() {
        tracker.tick(List.of(A));
        source = new AfkSource() {
            @Override public boolean isAfk(UUID p) { return true; }
            @Override public String describe() { return "all afk"; }
        };
        tracker.tick(List.of(A));
        assertEquals(1, tracker.seconds(A, 0));
    }

    @Test void aThrowingListenerDoesNotSkipTheOthers() {
        List<UUID> seen = new ArrayList<>();
        tracker.addListener((id, s) -> { throw new IllegalStateException("bad listener"); });
        tracker.addListener((id, s) -> seen.add(id));
        assertThrows(IllegalStateException.class, () -> tracker.tick(List.of(A, B)));
        assertEquals(List.of(A, B), seen);
        assertEquals(1, tracker.seconds(B, 0));
    }
}
