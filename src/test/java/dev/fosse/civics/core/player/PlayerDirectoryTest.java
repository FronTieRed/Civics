package dev.fosse.civics.core.player;

import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlayerDirectoryTest {
    static final UUID A = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
    static final UUID B = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
    FakeClock clock;
    PlayerDirectory dir;

    @BeforeEach void setUp() {
        clock = new FakeClock();
        Database db = TestDb.fresh();
        dir = new PlayerDirectory(db, clock);
    }

    @Test void nameChangeKeepsUuid() {
        dir.seen(A, "Steve"); clock.advance(ofDays(1)); dir.seen(A, "Stefan");
        assertEquals("Stefan", dir.name(A));
        assertEquals(List.of(), dir.findByName("Steve"));
        assertEquals(List.of(A), dir.findByName("STEFAN"));
    }

    @Test void prefixedBedrockNameIsFound() {
        dir.seen(B, ".Gamer_Tag");
        assertEquals(List.of(B), dir.findByName(".gamer_tag"));
        assertEquals(List.of(), dir.findByName("Gamer_Tag"));
    }

    @Test void collidingNamesReturnAllNewestFirst() {
        dir.seen(A, ".LongGamertagAbc"); clock.advance(ofHours(1)); dir.seen(B, ".LongGamertagAbc");
        assertEquals(List.of(B, A), dir.findByName(".longgamertagabc"));
    }

    @Test void unknownUuidGetsShortId() {
        assertEquals(A.toString().substring(0, 8), dir.name(A));
    }

    @Test void lastSeenTracksClockAndUnknownIsEmpty() {
        assertEquals(Optional.empty(), dir.lastSeen(A));
        dir.seen(A, "Steve");
        assertEquals(Optional.of(Instant.parse("2026-01-05T00:00:00Z")), dir.lastSeen(A));
        clock.advance(ofDays(2)); dir.seen(A, "Steve");
        assertEquals(Optional.of(Instant.parse("2026-01-07T00:00:00Z")), dir.lastSeen(A));
    }

    @Test void partialNameDoesNotMatchAndAllListsEveryone() {
        dir.seen(A, "Steve"); dir.seen(B, "Alex");
        assertEquals(List.of(), dir.findByName("Ste"));
        assertEquals(2, dir.all().size());
        assertEquals(true, dir.all().containsAll(List.of(A, B)));
    }

    @Test void namesReplacesEveryUuidInsideEachArgument() {
        dir.seen(A, "Steve");
        dir.seen(B, "Alex");
        assertEquals(List.of("Steve", "Steve: 2, Alex: 1", "plain", ""),
            dir.names(java.util.Arrays.asList(A.toString(), A + ": 2, " + B + ": 1", "plain", null)));
    }

    @Test void namesUsesShortIdForUnknownUuid() {
        UUID c = UUID.fromString("cccccccc-0000-0000-0000-000000000003");
        assertEquals(List.of("by cccccccc"), dir.names(List.of("by " + c)));
    }
}
