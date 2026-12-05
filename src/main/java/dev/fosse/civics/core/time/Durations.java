package dev.fosse.civics.core.time;

import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Durations {
  private static final Pattern FORMAT = Pattern.compile("^(\\d+)([dhms])$");

  /** Largest duration any setting may hold; keeps {@code Instant.plus} far from overflow. */
  public static final Duration MAX = Duration.ofDays(3650);

  private Durations() {}

  /** Human-readable: the two largest non-zero adjacent units, e.g. {@code 6d 23h}, {@code 5h 10m}, {@code 45s}. */
  public static String format(Duration d) {
    long s = Math.max(0, d.getSeconds() + (d.getNano() > 0 ? 1 : 0));
    long[] v = {s / 86400, s % 86400 / 3600, s % 3600 / 60, s % 60};
    String[] u = {"d", "h", "m", "s"};
    for (int i = 0; i < 4; i++) {
      if (v[i] > 0) {
        String out = v[i] + u[i];
        if (i < 3 && v[i + 1] > 0) out += " " + v[i + 1] + u[i + 1];
        return out;
      }
    }
    return "0s";
  }

  /** Parses values like {@code 14d}, {@code 48h}, {@code 30m}, {@code 45s}; at most {@link #MAX}. */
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
    Duration d;
    try {
      d = switch (m.group(2)) {
        case "d" -> Duration.ofDays(n);
        case "h" -> Duration.ofHours(n);
        case "m" -> Duration.ofMinutes(n);
        default -> Duration.ofSeconds(n);
      };
    } catch (ArithmeticException e) {
      throw new IllegalArgumentException("duration too large: '" + text + "'", e);
    }
    if (d.compareTo(MAX) > 0) {
      throw new IllegalArgumentException("duration too large: '" + text + "' (at most 3650d)");
    }
    return d;
  }
}
