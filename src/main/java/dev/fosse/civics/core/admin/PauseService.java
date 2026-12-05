package dev.fosse.civics.core.admin;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Admin pause flag ({@code government.paused_at}). Elections keep running (G33); from phase 2 the pause freezes
 * activity counting and period closing (E§8), and on resume every {@link #onResume} listener learns how long the
 * pause lasted, so the tax period boundary can move by that much.
 */
public final class PauseService {
    private final Database db;
    private final Clock clock;
    private final Notifier notifier;
    private final List<Consumer<Duration>> resumeListeners = new CopyOnWriteArrayList<>();

    public PauseService(Database db, Clock clock, Notifier notifier) {
        this.db = db;
        this.clock = clock;
        this.notifier = notifier;
    }

    /**
     * Called inside the resume transaction with the time since the pause began. A listener that throws rolls the
     * resume back (Civics stays paused) and the exception reaches the caller.
     */
    public void onResume(Consumer<Duration> pausedFor) {
        resumeListeners.add(pausedFor);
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
            Long since = pausedAt();
            if (since == null) {
                return Outcome.fail("admin.not-paused");
            }
            set(null);
            Duration pausedFor = Duration.ofMillis(Math.max(0, clock.millis() - since));
            for (Consumer<Duration> l : resumeListeners) {
                l.accept(pausedFor);
            }
            notifier.record(RecordType.ADMIN, admin, "admin.resumed-by", admin.toString());
            return Outcome.ok("admin.resumed");
        });
    }

    public boolean paused() {
        return pausedAt() != null;
    }

    /** When the pause began (epoch millis), or null while not paused. */
    private Long pausedAt() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT paused_at FROM government WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                long at = rs.getLong(1);
                return rs.wasNull() ? null : at;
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
