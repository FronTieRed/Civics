package dev.fosse.civics.core.admin;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LocationsTest {
    static final UUID ADMIN = new UUID(0, 99);

    Database db;
    RecordingNotifier notifier;
    Locations locations;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        notifier = new RecordingNotifier();
        locations = new Locations(db, notifier);
    }

    @Test void unsetLocationIsEmpty() {
        assertEquals(Optional.empty(), locations.get(Kind.TOWN_HALL));
        assertEquals(Optional.empty(), locations.get(Kind.LAW_LECTERN));
    }

    @Test void setIsStoredRecordedAndKeptPerKind() {
        BlockPos hall = new BlockPos("world", 10, 64, -5);
        Outcome o = locations.set(ADMIN, Kind.TOWN_HALL, hall);
        assertTrue(o.ok());
        assertEquals("admin.townhall-set", o.key());
        assertEquals(List.of("world", "10", "64", "-5"), o.args());
        assertEquals(Optional.of(hall), locations.get(Kind.TOWN_HALL));
        assertEquals(Optional.empty(), locations.get(Kind.LAW_LECTERN));
        assertEquals(1, notifier.records.size());
        RecordingNotifier.Recorded r = notifier.records.get(0);
        assertEquals(RecordType.ADMIN, r.type());
        assertEquals(ADMIN, r.actor());
        assertEquals("admin.townhall-set-by", r.key());
        assertEquals(List.of(ADMIN.toString(), "world", "10", "64", "-5"), r.args());
    }

    @Test void settingAgainReplaces() {
        locations.set(ADMIN, Kind.LAW_LECTERN, new BlockPos("world", 1, 2, 3));
        Outcome o = locations.set(ADMIN, Kind.LAW_LECTERN, new BlockPos("nether", 4, 5, 6));
        assertEquals("admin.lectern-set", o.key());
        assertEquals(Optional.of(new BlockPos("nether", 4, 5, 6)), locations.get(Kind.LAW_LECTERN));
        assertEquals(1, (int) db.tx(c -> TestDb.count(c, "SELECT COUNT(*) FROM locations")));
        assertEquals(List.of("admin.lectern-set-by", "admin.lectern-set-by"), notifier.recordedKeys());
    }
}
