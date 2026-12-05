package dev.fosse.civics.core.admin;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.util.UUID;

/**
 * Admin pause flag ({@code government.paused_at}). In phase 1 nothing is frozen by it (elections keep running,
 * G33); the flag and its public record exist so later phases only have to read it.
 */
public final class PauseService {
    private final Database db;
    private final Clock clock;
    private final Notifier notifier;

    public PauseService(Database db, Clock clock, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.notifier = notifier;
    }

    public Outcome pause(UUID admin) {
        return db.tx(c -> {
            if (paused()) {
                return Outcome.fail("admin.already-paused");
            }
            set(clock.millis());
            notifier.record(RecordType.ADMIN, admin, "admin.paused-by", admin.toString());
            return Outcome.ok("admin.paused");
        });
    }

    public Outcome resume(UUID admin) {
        return db.tx(c -> {
            if (!paused()) {
                return Outcome.fail("admin.not-paused");
            }
            set(null);
            notifier.record(RecordType.ADMIN, admin, "admin.resumed-by", admin.toString());
            return Outcome.ok("admin.resumed");
        });
    }

    public boolean paused() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT paused_at FROM government WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getObject(1) != null;
            }
        });
    }

    private void set(Long at) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE government SET paused_at = ? WHERE id = 1")) {
                if (at == null) {
                    ps.setNull(1, java.sql.Types.INTEGER);
                } else {
                    ps.setLong(1, at);
                }
                ps.executeUpdate();
            }
        });
    }
}
