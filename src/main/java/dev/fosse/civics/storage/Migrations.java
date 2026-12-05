package dev.fosse.civics.storage;

import java.sql.ResultSet;
import java.sql.Statement;

/** Schema migrations. {@link #apply} is idempotent. */
public final class Migrations {
    private Migrations() {}

    private static final String[] V1 = {
        "CREATE TABLE players(uuid TEXT PRIMARY KEY, last_name TEXT, first_seen INTEGER, last_seen INTEGER)",
        "CREATE TABLE citizens(uuid TEXT PRIMARY KEY, since INTEGER, alt INTEGER DEFAULT 0)",
        "CREATE TABLE citizen_history(uuid TEXT, joined_at INTEGER, left_at INTEGER)",
        "CREATE TABLE government(id INTEGER PRIMARY KEY CHECK(id = 1), leader TEXT, term_ends_at INTEGER,"
            + " recall_cooldown_until INTEGER, paused_at INTEGER)",
        "INSERT INTO government(id) VALUES(1)",
        "CREATE TABLE offices(uuid TEXT PRIMARY KEY, office TEXT)",
        "CREATE TABLE elections(id INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, phase TEXT, round INTEGER,"
            + " opened_at INTEGER, deadline INTEGER, extended INTEGER, closed_at INTEGER, outcome TEXT)",
        "CREATE TABLE election_roll(election_id INTEGER, voter TEXT, PRIMARY KEY(election_id, voter))",
        "CREATE TABLE candidates(election_id INTEGER, uuid TEXT, statement TEXT, withdrawn INTEGER,"
            + " PRIMARY KEY(election_id, uuid))",
        "CREATE TABLE votes_cast(election_id INTEGER, round INTEGER, voter TEXT,"
            + " PRIMARY KEY(election_id, round, voter))",
        "CREATE TABLE tallies(election_id INTEGER, round INTEGER, choice TEXT, count INTEGER,"
            + " PRIMARY KEY(election_id, round, choice))",
        "CREATE TABLE petitions(id INTEGER PRIMARY KEY AUTOINCREMENT, started_at INTEGER, open INTEGER)",
        "CREATE TABLE petition_signatures(petition_id INTEGER, uuid TEXT, PRIMARY KEY(petition_id, uuid))",
        "CREATE TABLE laws(number INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, text TEXT, max_fine INTEGER,"
            + " max_jail_minutes INTEGER, enacted_by TEXT, enacted_at INTEGER, effective_at INTEGER,"
            + " repealed_at INTEGER, announced INTEGER)",
        "CREATE TABLE inbox(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, created_at INTEGER, read_at INTEGER,"
            + " key TEXT, args TEXT)",
        "CREATE TABLE records(id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT, at INTEGER, actor TEXT, key TEXT,"
            + " args TEXT)",
        "CREATE TABLE locations(name TEXT PRIMARY KEY, world TEXT, x INTEGER, y INTEGER, z INTEGER)",
    };

    public static void apply(Database db) {
        db.run(c -> {
            try (Statement s = c.createStatement()) {
                s.execute("CREATE TABLE IF NOT EXISTS schema_version(version INTEGER)");
            }
            int current;
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT COALESCE(MAX(version), 0) FROM schema_version")) {
                current = rs.next() ? rs.getInt(1) : 0;
            }
            if (current < 1) {
                try (Statement s = c.createStatement()) {
                    for (String sql : V1) {
                        s.execute(sql);
                    }
                    s.execute("INSERT INTO schema_version(version) VALUES(1)");
                }
            }
        });
    }
}
