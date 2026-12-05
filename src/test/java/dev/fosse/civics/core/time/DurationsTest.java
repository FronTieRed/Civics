package dev.fosse.civics.core.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class DurationsTest {
  @Test void parsesUnits() {
    assertEquals(Duration.ofDays(14), Durations.parse("14d"));
    assertEquals(Duration.ofHours(48), Durations.parse("48h"));
    assertEquals(Duration.ofMinutes(30), Durations.parse("30m"));
    assertEquals(Duration.ofSeconds(45), Durations.parse("45s"));
  }

  @Test void formatsTwoLargestUnits() {
    assertEquals("6d 23h", Durations.format(Duration.ofDays(7).minusMinutes(30)));
    assertEquals("7d", Durations.format(Duration.ofDays(7)));
    assertEquals("5h 10m", Durations.format(Duration.ofMinutes(310)));
    assertEquals("45s", Durations.format(Duration.ofSeconds(45)));
    assertEquals("0s", Durations.format(Duration.ZERO));
  }

  @Test void rejectsGarbage() {
    for (String s : List.of("", "14", "d", "-3d", "1.5h", "2w"))
      assertThrows(IllegalArgumentException.class, () -> Durations.parse(s), s);
  }

  @Test void rejectsNull() {
    assertThrows(IllegalArgumentException.class, () -> Durations.parse(null));
  }

  @Test void rejectsOverflowAndValuesAboveTheCap() {
    assertEquals(Duration.ofDays(3650), Durations.parse("3650d"));
    assertEquals(Durations.MAX, Duration.ofDays(3650));
    for (String s : List.of("3651d", "87601h", "9223372036854775807d", "99999999999999999999s",
        "9223372036854775807s"))
      assertThrows(IllegalArgumentException.class, () -> Durations.parse(s), s);
  }
}
