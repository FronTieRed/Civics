package dev.fosse.civics.storage;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Single-connection SQLite access. All work runs inside {@link #tx}; calls are serialised by one lock,
 * reentrant on the same thread (an inner call joins the outer transaction).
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
        lock.lock();
        try {
            boolean outermost = depth == 0;
            depth++;
            try {
                T result = work.apply(conn);
                if (outermost) {
                    conn.commit();
                }
                return result;
            } catch (Throwable t) {
                if (outermost) {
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
            }
        } finally {
            lock.unlock();
        }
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
