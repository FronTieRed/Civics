package dev.fosse.civics.core.time;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Durations {
  private static final Pattern FORMAT = Pattern.compile("^(\\d+)([dhms])$");

  private Durations() {}

  /** Parses values like {@code 14d}, {@code 48h}, {@code 30m}, {@code 45s}. */
  public static Duration parse(String text) {
    if (text == null) throw new IllegalArgumentException("duration is null");
    Matcher m = FORMAT.matcher(text);
    if (!m.matches()) throw new IllegalArgumentException("invalid duration: '" + text + "'");
    long n;
    try {
      n = Long.parseLong(m.group(1));
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("invalid duration: '" + text + "'", e);
    }
    try {
      return switch (m.group(2)) {
        case "d" -> Duration.ofDays(n);
        case "h" -> Duration.ofHours(n);
        case "m" -> Duration.ofMinutes(n);
        default -> Duration.ofSeconds(n);
      };
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("duration too large: '" + text + "'", e);
    }
  }
}
