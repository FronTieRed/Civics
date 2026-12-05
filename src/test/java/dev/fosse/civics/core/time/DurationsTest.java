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

  @Test void rejectsGarbage() {
    for (String s : List.of("", "14", "d", "-3d", "1.5h", "2w"))
      assertThrows(IllegalArgumentException.class, () -> Durations.parse(s), s);
  }
}
