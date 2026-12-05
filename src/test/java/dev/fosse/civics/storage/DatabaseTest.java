package dev.fosse.civics.storage;

import static dev.fosse.civics.storage.TestDb.count;
import static dev.fosse.civics.storage.TestDb.exec;
import static dev.fosse.civics.storage.TestDb.str;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {
    @Test void migrationsAreIdempotent() {
        Database db = Database.inMemory();
        Migrations.apply(db);
        Migrations.apply(db);
        assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM schema_version")));
        assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM government"))); // row id=1 seeded
    }

    @Test void failedTransactionRollsBack() {
        Database db = TestDb.fresh();
        assertThrows(IllegalStateException.class, () -> db.run(c -> {
            exec(c, "INSERT INTO citizens(uuid, since) VALUES('a', 1)");
            throw new SQLException("boom");
        }));
        assertEquals(0, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM citizens")));
    }

    @Test void nestedTxJoinsOuter() {
        Database db = TestDb.fresh();
        assertThrows(IllegalStateException.class, () -> db.run(outer -> {
            db.run(inner -> exec(inner, "INSERT INTO citizens(uuid, since) VALUES('b', 2)"));
            assertEquals(1, count(outer, "SELECT COUNT(*) FROM citizens"));
            throw new SQLException("outer fails");
        }));
        assertEquals(0, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM citizens")));
    }

    @Test void fileDatabaseUsesWalAndFullSync(@TempDir Path dir) {
        Database db = Database.open(dir.resolve("civics.db"));
        try {
            assertEquals("wal", db.tx(c -> str(c, "PRAGMA journal_mode")));
            assertEquals(2, (int) db.tx(c -> count(c, "PRAGMA synchronous"))); // 2 = FULL
        } finally {
            db.close();
        }
    }
}
