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
        assertEquals(2, calls.get(), "runs at 1 s, then backs off: 2 s, then waits until 4 s");
        assertEquals(3, other.get());
        assertEquals(1, logged.size(), "the same failure is logged once");
        assertEquals(Level.SEVERE, logged.get(0).getLevel());
        assertTrue(logged.get(0).getMessage().contains("broken"), logged.get(0).getMessage());
        assertEquals("boom", logged.get(0).getThrown().getMessage());
    }

    @Test void aFailingJobBacksOffDoublingToAMinuteAndResetsOnSuccess() {
        List<Long> runs = new ArrayList<>();
        AtomicInteger second = new AtomicInteger();
        String[] message = {"boom"};
        boolean[] failing = {true};
        Ticker t = new Ticker(plugin, log, List.of(
            new Job("clock", 1, second::incrementAndGet),
            new Job("broken", 1, () -> {
                runs.add((long) second.get());
                if (failing[0]) throw new IllegalStateException(message[0]);
            })));
        t.start();
        server.getScheduler().performTicks(20 * 250);
        // delays 1, 2, 4, 8, 16, 32, then capped at 60
        assertEquals(List.of(1L, 2L, 4L, 8L, 16L, 32L, 64L, 124L, 184L, 244L), runs);
        assertEquals(1, logged.size());

        message[0] = "another problem";       // a different failure is logged again
        server.getScheduler().performTicks(20 * 60);
        assertEquals(304L, runs.get(runs.size() - 1));
        assertEquals(2, logged.size());
        assertEquals("another problem", logged.get(1).getThrown().getMessage());

        failing[0] = false;                    // success: back to every second
        server.getScheduler().performTicks(20 * 60);
        assertTrue(runs.contains(364L), runs.toString());
        assertEquals(List.of(364L, 365L, 366L, 367L, 368L, 369L, 370L), runs.subList(runs.indexOf(364L), runs.size()));
        int before = runs.size();
        server.getScheduler().performTicks(20 * 3);
        assertEquals(before + 3, runs.size());

        failing[0] = true;                     // a fresh failure after a success starts over at 1 s and is logged
        message[0] = "boom";
        server.getScheduler().performTicks(20 * 4);
        assertEquals(3, logged.stream().filter(r -> r.getLevel() == Level.SEVERE).count());
        assertTrue(logged.stream().anyMatch(r -> r.getLevel() == Level.INFO && r.getMessage().contains("broken")),
            "recovery is logged");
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
