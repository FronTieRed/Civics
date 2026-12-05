package dev.fosse.civics.core.activity;

import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Counts active seconds per player and period. One second is added per {@link #tick} to each online player who is
 * not AFK, unless the government is paused. Seconds are kept in memory and written by {@link #flush}; anything
 * unflushed is lost on a crash.
 */
public final class ActivityTracker {
    private final Database db;
    private final Clock clock;
    private final Supplier<AfkSource> afk;
    private final BooleanSupplier paused;
    private final LongSupplier currentPeriod;
    private final List<BiConsumer<UUID, Integer>> listeners = new CopyOnWriteArrayList<>();
    private final Map<UUID, Map<Long, Integer>> pending = new HashMap<>();

    public ActivityTracker(Database db, Clock clock, Supplier<AfkSource> afk, BooleanSupplier paused,
                           LongSupplier currentPeriod) {
        this.db = db;
        this.clock = clock;
        this.afk = afk;
        this.paused = paused;
        this.currentPeriod = currentPeriod;
    }

    /** Called for every active second of every counted player; phase 3 counters hook in here. */
    public void addListener(BiConsumer<UUID, Integer> onActiveSecond) {
        listeners.add(onActiveSecond);
    }

    public void tick(Collection<UUID> online) {
        if (paused.getAsBoolean()) {
            return;
        }
        long period = currentPeriod.getAsLong();
        List<UUID> counted = new ArrayList<>();
        AfkSource source = afk.get();
        for (UUID id : online) {
            if (!source.isAfk(id)) {
                counted.add(id);
            }
        }
        synchronized (pending) {
            for (UUID id : counted) {
                pending.computeIfAbsent(id, k -> new HashMap<>()).merge(period, 1, Integer::sum);
            }
        }
        RuntimeException failure = null; // a throwing listener must not skip the others; rethrown at the end
        for (UUID id : counted) {
            for (BiConsumer<UUID, Integer> l : listeners) {
                try {
                    l.accept(id, 1);
                } catch (RuntimeException e) {
                    if (failure == null) {
                        failure = e;
                    } else {
                        failure.addSuppressed(e);
                    }
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    public long seconds(UUID player, long period) {
        long stored = db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT seconds FROM activity WHERE uuid=? AND period=?")) {
                ps.setString(1, player.toString());
                ps.setLong(2, period);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong(1) : 0L;
                }
            }
        });
        synchronized (pending) {
            return stored + pending.getOrDefault(player, Map.of()).getOrDefault(period, 0);
        }
    }

    public void flush() {
        Map<UUID, Map<Long, Integer>> snapshot;
        synchronized (pending) {
            snapshot = new HashMap<>(pending);
            pending.clear();
        }
        write(snapshot);
    }

    public void flush(UUID player) {
        Map<UUID, Map<Long, Integer>> snapshot = new HashMap<>();
        synchronized (pending) {
            Map<Long, Integer> mine = pending.remove(player);
            if (mine != null) {
                snapshot.put(player, mine);
            }
        }
        write(snapshot);
    }

    private void write(Map<UUID, Map<Long, Integer>> snapshot) {
        if (snapshot.isEmpty()) {
            return;
        }
        try {
            db.tx(c -> {
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO activity(uuid, period, seconds) VALUES(?,?,?) "
                                + "ON CONFLICT(uuid, period) DO UPDATE SET seconds = seconds + excluded.seconds")) {
                    for (var player : snapshot.entrySet()) {
                        for (var e : player.getValue().entrySet()) {
                            ps.setString(1, player.getKey().toString());
                            ps.setLong(2, e.getKey());
                            ps.setInt(3, e.getValue());
                            ps.executeUpdate();
                        }
                    }
                }
                return null;
            });
        } catch (RuntimeException ex) {
            synchronized (pending) { // keep the seconds for the next flush
                for (var player : snapshot.entrySet()) {
                    for (var e : player.getValue().entrySet()) {
                        pending.computeIfAbsent(player.getKey(), k -> new HashMap<>())
                                .merge(e.getKey(), e.getValue(), Integer::sum);
                    }
                }
            }
            throw ex;
        }
    }
}
