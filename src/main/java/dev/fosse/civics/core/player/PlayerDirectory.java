package dev.fosse.civics.core.player;

import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/** UUID to last-known-name / last-seen lookups. Names are display only; identity is the UUID. */
public final class PlayerDirectory {
    private final Database db;
    private final Clock clock;

    public PlayerDirectory(Database db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    /** Upsert: records the current name and bumps last_seen (first_seen is kept). */
    public void seen(UUID id, String name) {
        long now = clock.millis();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO players(uuid, last_name, first_seen, last_seen) VALUES(?,?,?,?) "
                            + "ON CONFLICT(uuid) DO UPDATE SET last_name=excluded.last_name, last_seen=excluded.last_seen")) {
                ps.setString(1, id.toString());
                ps.setString(2, name);
                ps.setLong(3, now);
                ps.setLong(4, now);
                ps.executeUpdate();
            }
        });
    }

    /** Last known name, or the first 8 characters of the UUID if never seen. */
    public String name(UUID id) {
        String n = db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT last_name FROM players WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            }
        });
        return n != null ? n : id.toString().substring(0, 8);
    }

    public Optional<Instant> lastSeen(UUID id) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT last_seen FROM players WHERE uuid=?")) {
                ps.setString(1, id.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(Instant.ofEpochMilli(rs.getLong(1))) : Optional.<Instant>empty();
                }
            }
        });
    }

    /** Whole-name, case-insensitive match; every match, most recently seen first. */
    public List<UUID> findByName(String name) {
        String wanted = name.toLowerCase(Locale.ROOT);
        return db.tx(c -> {
            List<UUID> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT uuid, last_name FROM players ORDER BY last_seen DESC, uuid");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (rs.getString(2).toLowerCase(Locale.ROOT).equals(wanted)) {
                        out.add(UUID.fromString(rs.getString(1)));
                    }
                }
            }
            return out;
        });
    }

    public List<UUID> all() {
        return db.tx(c -> {
            List<UUID> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM players ORDER BY last_seen DESC, uuid");
                    ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(UUID.fromString(rs.getString(1)));
                }
            }
            return out;
        });
    }
}
