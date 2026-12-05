package dev.fosse.civics.core.citizen;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.time.Durations;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Join, leave and alt rules for citizens. */
public final class CitizenshipService {
    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final Notifier notifier;
    private final List<LeaveBlocker> blockers = new CopyOnWriteArrayList<>();
    private final List<Consumer<UUID>> leaveListeners = new CopyOnWriteArrayList<>();

    public CitizenshipService(Database db, Clock clock, Settings settings, Notifier notifier) {
        this(db, clock, () -> settings, notifier);
    }

    public CitizenshipService(Database db, Clock clock, Supplier<Settings> settings, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.notifier = notifier;
    }

    public void addBlocker(LeaveBlocker blocker) {
        blockers.add(blocker);
    }

    /** Listeners run inside the leave transaction, after the citizen row is removed. */
    public void onLeave(Consumer<UUID> listener) {
        leaveListeners.add(listener);
    }

    public Outcome join(UUID player) {
        return db.tx(c -> {
            if (isCitizen(player)) {
                return Outcome.fail("citizen.already");
            }
            long now = clock.instant().toEpochMilli();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT MAX(left_at) FROM citizen_history WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        long left = rs.getLong(1);
                        if (!rs.wasNull()) {
                            long readyAt = left + settings.get().rejoinCooldown().toMillis();
                            if (now < readyAt) {
                                return Outcome.fail("citizen.cooldown",
                                    Durations.format(Duration.ofMillis(readyAt - now)));
                            }
                        }
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO citizens(uuid, since, alt) VALUES(?, ?, 0)")) {
                ps.setString(1, player.toString());
                ps.setLong(2, now);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO citizen_history(uuid, joined_at, left_at) VALUES(?, ?, NULL)")) {
                ps.setString(1, player.toString());
                ps.setLong(2, now);
                ps.executeUpdate();
            }
            return Outcome.ok("citizen.joined");
        });
    }

    public Outcome leave(UUID player) {
        return db.tx(c -> {
            if (!isCitizen(player)) {
                return Outcome.fail("citizen.not-you");
            }
            for (LeaveBlocker b : blockers) {
                Optional<Outcome> veto = b.blocks(player);
                if (veto.isPresent()) {
                    return veto.get();
                }
            }
            long now = clock.instant().toEpochMilli();
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM citizens WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE citizen_history SET left_at = ? WHERE uuid = ? AND left_at IS NULL")) {
                ps.setLong(1, now);
                ps.setString(2, player.toString());
                ps.executeUpdate();
            }
            for (Consumer<UUID> l : leaveListeners) {
                l.accept(player);
            }
            return Outcome.ok("citizen.left");
        });
    }

    public boolean isCitizen(UUID player) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM citizens WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    public boolean isAlt(UUID player) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT alt FROM citizens WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() && rs.getInt(1) != 0;
                }
            }
        });
    }

    public Outcome setAlt(UUID admin, UUID target, boolean alt) {
        return db.tx(c -> {
            if (!isCitizen(target)) {
                return Outcome.fail("citizen.not");
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE citizens SET alt = ? WHERE uuid = ?")) {
                ps.setInt(1, alt ? 1 : 0);
                ps.setString(2, target.toString());
                ps.executeUpdate();
            }
            notifier.record(RecordType.ADMIN, admin, "admin.alt-set", target.toString(), String.valueOf(alt));
            return Outcome.ok("admin.alt-set", target.toString(), String.valueOf(alt));
        });
    }

    public List<UUID> citizens() {
        return query("SELECT uuid FROM citizens ORDER BY since, uuid");
    }

    /** Citizens minus alts. */
    public List<UUID> eligible() {
        return query("SELECT uuid FROM citizens WHERE alt = 0 ORDER BY since, uuid");
    }

    public boolean wasCitizenAt(UUID player, Instant at) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT 1 FROM citizen_history WHERE uuid = ? AND joined_at <= ? "
                        + "AND (left_at IS NULL OR left_at > ?)")) {
                long t = at.toEpochMilli();
                ps.setString(1, player.toString());
                ps.setLong(2, t);
                ps.setLong(3, t);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        });
    }

    private List<UUID> query(String sql) {
        return db.tx(c -> {
            List<UUID> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(UUID.fromString(rs.getString(1)));
                }
            }
            return out;
        });
    }
}
