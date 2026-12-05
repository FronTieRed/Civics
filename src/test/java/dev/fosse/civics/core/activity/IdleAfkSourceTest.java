package dev.fosse.civics.core.activity;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class IdleAfkSourceTest {
    static final UUID A = new UUID(0, 1);

    FakeClock clock = new FakeClock();
    IdleAfkSource src = new IdleAfkSource(clock, () -> Duration.ofMinutes(5));

    @Test void idleAfterFiveMinutesAndBackOnTouch() {
        assertFalse(src.isAfk(A)); // never touched: active from first sight
        clock.advance(Duration.ofMinutes(5));
        assertFalse(src.isAfk(A)); // exactly five minutes is not yet older than five
        clock.advance(Duration.ofSeconds(1));
        assertTrue(src.isAfk(A));
        src.touch(A);
        assertFalse(src.isAfk(A));
    }

    @Test void forgetStartsFresh() {
        src.touch(A);
        clock.advance(Duration.ofMinutes(10));
        assertTrue(src.isAfk(A));
        src.forget(A);
        assertFalse(src.isAfk(A));
    }

    @Test void describesItself() {
        assertEquals("internal (5 min)", src.describe());
    }
}
