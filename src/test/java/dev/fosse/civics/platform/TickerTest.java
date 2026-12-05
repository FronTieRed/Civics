package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.platform.Ticker.Job;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

class TickerTest {
    ServerMock server;
    Plugin plugin;
    Logger log;
    final List<LogRecord> logged = new ArrayList<>();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { logged.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        });
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    @Test void jobsRunAtTheirOwnCadenceInSeconds() {
        AtomicInteger second = new AtomicInteger(), minute = new AtomicInteger(), hour = new AtomicInteger();
        Ticker t = new Ticker(plugin, log, List.of(
            new Job("due", 1, second::incrementAndGet),
            new Job("seen", 60, minute::incrementAndGet),
            new Job("purge", 3600, hour::incrementAndGet)));
        t.start();
        server.getScheduler().performTicks(19);
        assertEquals(0, second.get());
        server.getScheduler().performTicks(1);
        assertEquals(1, second.get());
        server.getScheduler().performTicks(20 * 59);
        assertEquals(60, second.get());
        assertEquals(1, minute.get());
        assertEquals(0, hour.get());
        server.getScheduler().performTicks(20 * 3540);
        assertEquals(3600, second.get());
        assertEquals(60, minute.get());
        assertEquals(1, hour.get());
    }

    @Test void aFailingJobIsLoggedAndNeitherItNorTheOthersStop() {
        AtomicInteger calls = new AtomicInteger(), other = new AtomicInteger();
        Ticker t = new Ticker(plugin, log, List.of(
            new Job("broken", 1, () -> {
                calls.incrementAndGet();
                throw new IllegalStateException("boom");
            }),
            new Job("fine", 1, other::incrementAndGet)));
        t.start();
        server.getScheduler().performTicks(20 * 3);
        assertEquals(3, calls.get());
        assertEquals(3, other.get());
        assertEquals(3, logged.size());
        assertEquals(Level.SEVERE, logged.get(0).getLevel());
        assertTrue(logged.get(0).getMessage().contains("broken"), logged.get(0).getMessage());
        assertEquals("boom", logged.get(0).getThrown().getMessage());
    }

    @Test void stopCancelsTheTask() {
        AtomicInteger calls = new AtomicInteger();
        Ticker t = new Ticker(plugin, log, List.of(new Job("due", 1, calls::incrementAndGet)));
        t.start();
        server.getScheduler().performTicks(20);
        t.stop();
        server.getScheduler().performTicks(100);
        assertEquals(1, calls.get());
    }
}
