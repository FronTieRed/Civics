package dev.fosse.civics.storage;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

/**
 * Single-connection SQLite access. All work runs inside {@link #tx}; calls are serialised by one lock,
 * reentrant on the same thread (an inner call joins the outer transaction). Side effects that must not happen for
 * work that is rolled back (chat messages, permission groups) go through {@link #afterCommit}.
 */
public final class Database implements AutoCloseable {
    @FunctionalInterface
    public interface SqlFn<T> {
        T apply(Connection c) throws SQLException;
    }

    @FunctionalInterface
    public interface SqlConsumer {
        void accept(Connection c) throws SQLException;
    }

    private final Connection conn;
    private final ReentrantLock lock = new ReentrantLock();
    private int depth;
    /** Id of the open outermost transaction; only touched by the lock holder. */
    private String txId;
    /** Tasks waiting for the outermost commit of the open transaction; only touched by the lock holder. */
    private final List<Runnable> afterCommit = new ArrayList<>();
    private volatile Consumer<Throwable> afterCommitError = Database::logAfterCommitError;

    private Database(Connection conn) {
        this.conn = conn;
    }

    public static Database open(Path file) {
        return connect("jdbc:sqlite:" + file.toAbsolutePath());
    }

    /** In-memory database; lives exactly as long as this Database (one shared connection). */
    public static Database inMemory() {
        return connect("jdbc:sqlite::memory:");
    }

    private static Database connect(String url) {
        try {
            Connection c = DriverManager.getConnection(url);
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA synchronous=FULL");
                s.execute("PRAGMA foreign_keys=ON");
                s.execute("PRAGMA busy_timeout=5000");
            }
            c.setAutoCommit(false);
            return new Database(c);
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot open database " + url, e);
        }
    }

    public <T> T tx(SqlFn<T> work) {
        T result;
        List<Runnable> committed = null;
        lock.lock();
        try {
            boolean outermost = depth == 0;
            if (outermost) {
                txId = UUID.randomUUID().toString();
            }
            depth++;
            try {
                result = work.apply(conn);
                if (outermost) {
                    conn.commit();
                    committed = List.copyOf(afterCommit);
                    afterCommit.clear();
                }
            } catch (Throwable t) {
                if (outermost) {
                    afterCommit.clear();
                    try {
                        conn.rollback();
                    } catch (SQLException re) {
                        t.addSuppressed(re);
                    }
                }
                if (t instanceof IllegalStateException ise) {
                    throw ise;
                }
                if (t instanceof Error err) {
                    throw err;
                }
                throw new IllegalStateException("Database transaction failed: " + t.getMessage(), t);
            } finally {
                depth--;
                if (outermost) {
                    txId = null;
                }
            }
        } finally {
            lock.unlock();
        }
        if (committed != null) {
            runAll(committed); // outside the transaction: a task may open a new one
        }
        return result;
    }

    /** Id shared by all work in the open outermost transaction of this thread; a fresh id when none is open. */
    public String txId() {
        return lock.isHeldByCurrentThread() && txId != null ? txId : UUID.randomUUID().toString();
    }

    /**
     * Runs {@code task} once the work of this thread is committed: at once when no transaction is open on this
     * thread, otherwise right after the outermost commit. If that transaction rolls back the task is dropped. A task
     * that throws is reported to the {@link #onAfterCommitError} handler; the other tasks still run.
     */
    public void afterCommit(Runnable task) {
        Objects.requireNonNull(task, "task");
        if (lock.isHeldByCurrentThread() && depth > 0) {
            afterCommit.add(task);
            return;
        }
        runAll(List.of(task));
    }

    /** Where failures of {@link #afterCommit} tasks go; by default the {@link System.Logger} of this class. */
    public void onAfterCommitError(Consumer<Throwable> handler) {
        this.afterCommitError = Objects.requireNonNull(handler, "handler");
    }

    private void runAll(List<Runnable> tasks) {
        for (Runnable task : tasks) {
            try {
                task.run();
            } catch (RuntimeException e) {
                afterCommitError.accept(e);
            }
        }
    }

    private static void logAfterCommitError(Throwable t) {
        System.getLogger(Database.class.getName())
            .log(System.Logger.Level.ERROR, "A task run after a database commit failed", t);
    }

    public void run(SqlConsumer work) {
        tx(c -> {
            work.accept(c);
            return null;
        });
    }

    @Override
    public void close() {
        lock.lock();
        try {
            conn.close();
        } catch (SQLException e) {
            throw new IllegalStateException("Cannot close database", e);
        } finally {
            lock.unlock();
        }
    }
}
