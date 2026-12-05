package dev.fosse.civics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Test clock: UTC, starts 2026-01-05T00:00:00Z, moves only via {@link #advance}. */
public final class FakeClock extends Clock {
    private Instant now = Instant.parse("2026-01-05T00:00:00Z");

    public void set(String instant) {
        now = Instant.parse(instant);
    }

    public void advance(Duration d) {
        now = now.plus(d);
    }

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }
}
