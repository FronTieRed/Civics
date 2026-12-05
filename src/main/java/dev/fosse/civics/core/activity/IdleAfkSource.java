package dev.fosse.civics.core.activity;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/** Fallback AFK source: a player is AFK once their last touch is older than {@code idleAfter}. */
public final class IdleAfkSource implements AfkSource {
    private final Clock clock;
    private final Supplier<Duration> idleAfter;
    private final Map<UUID, Long> lastTouch = new ConcurrentHashMap<>();

    public IdleAfkSource(Clock clock, Supplier<Duration> idleAfter) {
        this.clock = clock;
        this.idleAfter = idleAfter;
    }

    public void touch(UUID player) {
        lastTouch.put(player, clock.millis());
    }

    public void forget(UUID player) {
        lastTouch.remove(player);
    }

    @Override public boolean isAfk(UUID player) {
        long now = clock.millis();
        long last = lastTouch.computeIfAbsent(player, id -> now); // never touched: active from first sight
        return now - last > idleAfter.get().toMillis();
    }

    @Override public String describe() {
        return "internal (" + idleAfter.get().toMinutes() + " min)";
    }
}
