package dev.fosse.civics.core.admin;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Optional;
import java.util.UUID;

/** Admin-set block locations (Town Hall, law lectern), one row per kind in the {@code locations} table. */
public final class Locations {
    /** A block position by world name; pure Java so core stays free of Bukkit types. */
    public record BlockPos(String world, int x, int y, int z) {}

    public enum Kind { TOWN_HALL, LAW_LECTERN }

    private final Database db;
    private final Notifier notifier;

    public Locations(Database db, Notifier notifier) {
        this.db = db;
        this.notifier = notifier;
    }

    public Outcome set(UUID admin, Kind kind, BlockPos pos) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "INSERT INTO locations(name, world, x, y, z) VALUES(?,?,?,?,?) ON CONFLICT(name) DO UPDATE SET"
                        + " world = excluded.world, x = excluded.x, y = excluded.y, z = excluded.z")) {
                ps.setString(1, kind.name());
                ps.setString(2, pos.world());
                ps.setInt(3, pos.x());
                ps.setInt(4, pos.y());
                ps.setInt(5, pos.z());
                ps.executeUpdate();
            }
            String x = String.valueOf(pos.x());
            String y = String.valueOf(pos.y());
            String z = String.valueOf(pos.z());
            return switch (kind) {
                case TOWN_HALL -> {
                    notifier.record(RecordType.ADMIN, admin, "admin.townhall-set-by", admin.toString(), pos.world(),
                        x, y, z);
                    yield Outcome.ok("admin.townhall-set", pos.world(), x, y, z);
                }
                case LAW_LECTERN -> {
                    notifier.record(RecordType.ADMIN, admin, "admin.lectern-set-by", admin.toString(), pos.world(),
                        x, y, z);
                    yield Outcome.ok("admin.lectern-set", pos.world(), x, y, z);
                }
            };
        });
    }

    public Optional<BlockPos> get(Kind kind) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT world, x, y, z FROM locations WHERE name = ?")) {
                ps.setString(1, kind.name());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.<BlockPos>empty();
                    }
                    return Optional.of(new BlockPos(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
                }
            }
        });
    }
}
