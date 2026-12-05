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
        assertEquals(2, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM schema_version")));
        assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM government"))); // row id=1 seeded
    }

    @Test void v2AddsMoneyTablesAndSeeds() {
        Database db = TestDb.fresh();
        assertEquals(2, (int) db.tx(c -> count(c, "SELECT MAX(version) FROM schema_version")));
        assertEquals(2, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM accounts")));
        assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM economy_meta WHERE id=1 AND rate IS NULL"
            + " AND anchor_shift_ms=0 AND last_closed_period IS NULL")));
        assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM tax_rates WHERE effective_period=0"
            + " AND flat=0 AND wealth_bp=0 AND fee_bp=0 AND salary_leader=0 AND salary_judge=0"
            + " AND salary_police=0 AND set_by IS NULL AND set_at=0")));
        for (String t : new String[] {"ledger", "debts", "activity", "bank_blocks", "journal", "skipped_salaries"}) {
            assertEquals(0, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM " + t)), t);
        }
    }

    @Test void negativeBalanceIsRejectedByTheDatabaseItself() {
        Database db = TestDb.fresh();
        assertThrows(IllegalStateException.class,
            () -> db.run(c -> exec(c, "UPDATE accounts SET balance = -1 WHERE id='TREASURY'")));
    }

    @Test void v1DatabaseUpgradesInPlaceKeepingData(@TempDir Path dir) {
        Path file = dir.resolve("civics.db");
        Database old = Database.open(file);
        try {
            old.run(c -> {
                exec(c, "CREATE TABLE schema_version(version INTEGER)");
                for (String sql : Migrations.V1) {
                    exec(c, sql);
                }
                exec(c, "INSERT INTO schema_version(version) VALUES(1)");
                exec(c, "INSERT INTO citizens(uuid, since) VALUES('kept', 5)");
            });
        } finally {
            old.close();
        }
        Database db = Database.open(file);
        Migrations.apply(db);
        try {
            assertEquals(1, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM citizens WHERE uuid='kept'")));
            assertEquals(2, (int) db.tx(c -> count(c, "SELECT MAX(version) FROM schema_version")));
            assertEquals(2, (int) db.tx(c -> count(c, "SELECT COUNT(*) FROM accounts")));
        } finally {
            db.close();
        }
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

    @Test void afterCommitOutsideATransactionRunsAtOnce() {
        Database db = TestDb.fresh();
        java.util.List<String> ran = new java.util.ArrayList<>();
        db.afterCommit(() -> ran.add("now"));
        assertEquals(java.util.List.of("now"), ran);
    }

    @Test void afterCommitWaitsForTheOutermostCommit() {
        Database db = TestDb.fresh();
        java.util.List<String> ran = new java.util.ArrayList<>();
        db.run(outer -> {
            db.run(inner -> db.afterCommit(() -> ran.add("inner")));
            db.afterCommit(() -> ran.add("outer"));
            assertEquals(java.util.List.of(), ran, "nothing runs before the outermost commit");
        });
        assertEquals(java.util.List.of("inner", "outer"), ran);
    }

    @Test void afterCommitIsDroppedOnRollback() {
        Database db = TestDb.fresh();
        java.util.List<String> ran = new java.util.ArrayList<>();
        assertThrows(IllegalStateException.class, () -> db.run(c -> {
            db.afterCommit(() -> ran.add("x"));
            throw new SQLException("boom");
        }));
        db.run(c -> {});
        assertEquals(java.util.List.of(), ran, "a rolled-back task never runs, not even after a later commit");
    }

    @Test void aFailingAfterCommitTaskIsReportedAndTheOthersStillRun() {
        Database db = TestDb.fresh();
        java.util.List<Throwable> reported = new java.util.ArrayList<>();
        db.onAfterCommitError(reported::add);
        java.util.List<String> ran = new java.util.ArrayList<>();
        db.run(c -> {
            db.afterCommit(() -> {
                throw new IllegalArgumentException("bad task");
            });
            db.afterCommit(() -> ran.add("second"));
        });
        assertEquals(java.util.List.of("second"), ran);
        assertEquals(1, reported.size());
        assertEquals("bad task", reported.get(0).getMessage());
    }

    @Test void aTaskMayStartAnotherTransaction() {
        Database db = TestDb.fresh();
        java.util.List<String> ran = new java.util.ArrayList<>();
        db.run(c -> db.afterCommit(() -> db.run(c2 -> db.afterCommit(() -> ran.add("nested")))));
        assertEquals(java.util.List.of("nested"), ran);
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
