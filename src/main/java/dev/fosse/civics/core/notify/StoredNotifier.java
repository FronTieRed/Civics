package dev.fosse.civics.core.notify;

import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Notifier backed by the {@code inbox} and {@code records} tables. Inbox and record rows are written inside the
 * caller's transaction; chat messages to online players are sent only after it commits ({@link Database#afterCommit}).
 */
public final class StoredNotifier implements Notifier {
    private static final char SEP = '\u001F';

    private final Database db;
    private final Clock clock;
    private final OnlineView online;
    private final Supplier<Collection<UUID>> citizens;

    public StoredNotifier(Database db, Clock clock, OnlineView online, Supplier<Collection<UUID>> citizens) {
        this.db = db;
        this.clock = clock;
        this.online = online;
        this.citizens = citizens;
    }

    /**
     * Each argument is written preceded by U+001F, so [] is "" and [""] is "\u001F": every list,
     * including empty-string arguments, round-trips.
     */
    static String encode(List<String> args) {
        StringBuilder sb = new StringBuilder();
        for (String a : args) {
            sb.append(SEP).append(a);
        }
        return sb.toString();
    }

    static List<String> decode(String s) {
        if (s == null || s.isEmpty()) {
            return List.of();
        }
        return List.of(s.substring(1).split(String.valueOf(SEP), -1));
    }

    @Override
    public void tell(UUID to, String key, String... args) {
        List<String> a = List.of(args);
        if (online.online().contains(to)) {
            db.afterCommit(() -> online.send(to, key, a));
        } else {
            store(to, key, a);
        }
    }

    @Override
    public void announce(String key, String... args) {
        List<String> a = List.of(args);
        Set<UUID> here = new HashSet<>(online.online());
        db.afterCommit(() -> {
            for (UUID u : here) {
                online.send(u, key, a);
            }
        });
        for (UUID c : new HashSet<>(citizens.get())) {
            if (!here.contains(c)) {
                store(c, key, a);
            }
        }
    }

    @Override
    public void record(RecordType type, UUID actor, String key, String... args) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO records(type, at, actor, key, args) VALUES(?,?,?,?,?)")) {
                ps.setString(1, type.name());
                ps.setLong(2, clock.millis());
                ps.setString(3, actor == null ? null : actor.toString());
                ps.setString(4, key);
                ps.setString(5, encode(List.of(args)));
                ps.executeUpdate();
            }
        });
    }

    private void store(UUID to, String key, List<String> args) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO inbox(uuid, created_at, read_at, key, args) VALUES(?,?,NULL,?,?)")) {
                ps.setString(1, to.toString());
                ps.setLong(2, clock.millis());
                ps.setString(3, key);
                ps.setString(4, encode(args));
                ps.executeUpdate();
            }
        });
    }

    public List<InboxEntry> unread(UUID who) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, created_at, key, args FROM inbox WHERE uuid=? AND read_at IS NULL ORDER BY id")) {
                ps.setString(1, who.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    List<InboxEntry> out = new ArrayList<>();
                    while (rs.next()) {
                        out.add(new InboxEntry(rs.getLong(1), Instant.ofEpochMilli(rs.getLong(2)),
                            rs.getString(3), decode(rs.getString(4))));
                    }
                    return out;
                }
            }
        });
    }

    public void markRead(UUID who) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE inbox SET read_at=? WHERE uuid=? AND read_at IS NULL")) {
                ps.setLong(1, clock.millis());
                ps.setString(2, who.toString());
                ps.executeUpdate();
            }
        });
    }

    /** Newest first. */
    public List<RecordEntry> records(RecordType type, int limit, int offset) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id, type, at, actor, key, args FROM records WHERE type=? ORDER BY id DESC LIMIT ? OFFSET ?")) {
                ps.setString(1, type.name());
                ps.setInt(2, limit);
                ps.setInt(3, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    List<RecordEntry> out = new ArrayList<>();
                    while (rs.next()) {
                        String actor = rs.getString(4);
                        out.add(new RecordEntry(rs.getLong(1), RecordType.valueOf(rs.getString(2)),
                            Instant.ofEpochMilli(rs.getLong(3)), actor == null ? null : UUID.fromString(actor),
                            rs.getString(5), decode(rs.getString(6))));
                    }
                    return out;
                }
            }
        });
    }

    /** Delete read inbox entries whose read time is older than the retention. */
    public void purge(Duration retention) {
        long cutoff = clock.instant().minus(retention).toEpochMilli();
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "DELETE FROM inbox WHERE read_at IS NOT NULL AND read_at < ?")) {
                ps.setLong(1, cutoff);
                ps.executeUpdate();
            }
        });
    }
}
