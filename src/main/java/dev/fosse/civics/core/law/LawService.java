package dev.fosse.civics.core.law;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** Enacting and repealing laws. Only the sitting Leader changes the law book; vacancy freezes it. */
public final class LawService {
    private static final String COLS = "number, title, text, max_fine, max_jail_minutes, enacted_by, enacted_at,"
        + " effective_at, repealed_at";

    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final OfficeService offices;
    private final Notifier notifier;

    public LawService(Database db, Clock clock, Settings settings, OfficeService offices, Notifier notifier) {
        this(db, clock, () -> settings, offices, notifier);
    }

    public LawService(Database db, Clock clock, Supplier<Settings> settings, OfficeService offices, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.offices = offices;
        this.notifier = notifier;
    }

    public Outcome enact(UUID leader, String title, String text, long maxFine, int maxJailMinutes) {
        return db.tx(c -> {
            if (!offices.leader().filter(leader::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            if (title == null || title.isBlank()) {
                return Outcome.fail("law.title-blank");
            }
            if (text == null || text.isBlank()) {
                return Outcome.fail("law.text-blank");
            }
            if (title.length() > settings.get().lawTitleMax()) {
                return Outcome.fail("law.title-too-long", String.valueOf(settings.get().lawTitleMax()));
            }
            if (text.length() > settings.get().lawTextMax()) {
                return Outcome.fail("law.text-too-long", String.valueOf(settings.get().lawTextMax()));
            }
            if (maxFine < 0 || maxJailMinutes < 0) {
                return Outcome.fail("law.bad-number");
            }
            Instant now = clock.instant();
            Instant effective = now.plus(settings.get().lawNotice());
            int number;
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO laws(title, text, max_fine, max_jail_minutes, enacted_by, enacted_at, effective_at,"
                        + " repealed_at, announced) VALUES (?,?,?,?,?,?,?,NULL,0)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, title);
                ps.setString(2, text);
                ps.setLong(3, maxFine);
                ps.setInt(4, maxJailMinutes);
                ps.setString(5, leader.toString());
                ps.setLong(6, now.toEpochMilli());
                ps.setLong(7, effective.toEpochMilli());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    keys.next();
                    number = keys.getInt(1);
                }
            }
            String n = String.valueOf(number);
            notifier.announce("law.enacted", n, title, String.valueOf(settings.get().lawNotice().toHours()));
            notifier.record(RecordType.LAW, leader, "law.enacted", n, title);
            return Outcome.ok("law.enacted", n, title);
        });
    }

    public Outcome repeal(UUID leader, int number) {
        return db.tx(c -> {
            if (!offices.leader().filter(leader::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            Optional<Law> law = get(number);
            if (law.isEmpty()) {
                return Outcome.fail("law.unknown", String.valueOf(number));
            }
            if (law.get().repealedAt() != null) {
                return Outcome.fail("law.already-repealed", String.valueOf(number));
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE laws SET repealed_at = ? WHERE number = ?")) {
                ps.setLong(1, clock.instant().toEpochMilli());
                ps.setInt(2, number);
                ps.executeUpdate();
            }
            String n = String.valueOf(number);
            notifier.announce("law.repealed", n, law.get().title());
            notifier.record(RecordType.LAW, leader, "law.repealed", n, law.get().title());
            return Outcome.ok("law.repealed", n, law.get().title());
        });
    }

    public List<Law> all() {
        return query("SELECT " + COLS + " FROM laws ORDER BY number");
    }

    public List<Law> active() {
        Instant now = clock.instant();
        return all().stream().filter(l -> l.status(now) == Law.Status.ACTIVE).toList();
    }

    public Optional<Law> get(int number) {
        return query("SELECT " + COLS + " FROM laws WHERE number = " + number).stream().findFirst();
    }

    /** Announce, once, every law whose notice period has passed. Safe to call repeatedly and at startup. */
    public void processDue() {
        db.run(c -> {
            List<Law> due = query("SELECT " + COLS + " FROM laws WHERE announced = 0 AND repealed_at IS NULL"
                + " AND effective_at <= " + clock.instant().toEpochMilli() + " ORDER BY number");
            for (Law law : due) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE laws SET announced = 1 WHERE number = ?")) {
                    ps.setInt(1, law.number());
                    ps.executeUpdate();
                }
                String n = String.valueOf(law.number());
                notifier.announce("law.in-effect", n, law.title());
                notifier.record(RecordType.LAW, null, "law.in-effect", n, law.title());
            }
        });
    }

    /**
     * Changes whenever the law book changes. Derived, not stored: enactments + repeals + announced activations,
     * each of which only ever grows, so it is monotonic and survives restarts.
     */
    public long version() {
        return db.tx(c -> {
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT COUNT(*) + COUNT(repealed_at) + COALESCE(SUM(announced), 0)"
                     + " FROM laws")) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    private List<Law> query(String sql) {
        return db.tx(c -> {
            List<Law> out = new ArrayList<>();
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                while (rs.next()) {
                    out.add(read(rs));
                }
            }
            return out;
        });
    }

    private static Law read(ResultSet rs) throws SQLException {
        long repealed = rs.getLong(9);
        Instant repealedAt = rs.wasNull() ? null : Instant.ofEpochMilli(repealed);
        return new Law(rs.getInt(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getInt(5),
            UUID.fromString(rs.getString(6)), Instant.ofEpochMilli(rs.getLong(7)),
            Instant.ofEpochMilli(rs.getLong(8)), repealedAt);
    }
}
