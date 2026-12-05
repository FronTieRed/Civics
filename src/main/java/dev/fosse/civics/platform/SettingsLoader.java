package dev.fosse.civics.platform;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.time.Durations;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.ZoneId;
import org.bukkit.configuration.ConfigurationSection;

/** Builds {@link Settings} from config.yml and charter.yml. Missing keys fall back to defaults. */
public final class SettingsLoader {
  private SettingsLoader() {}

  public static Settings load(ConfigurationSection config, ConfigurationSection charter) {
    Settings d = Settings.defaults();
    return new Settings(
        text(config, "leader-title", d.leaderTitle()),
        integer(charter, "max-police", d.maxPolice(), 0),
        duration(config, "rejoin-cooldown", d.rejoinCooldown()),
        duration(config, "judge-inactive", d.judgeInactive()),
        positive(config, "leader-absent", d.leaderAbsent()),
        positive(charter, "term", d.term()),
        positive(charter, "nominations", d.nominations()),
        positive(charter, "voting", d.voting()),
        positive(charter, "runoff", d.runoff()),
        positive(charter, "turnout-extension", d.turnoutExtension()),
        integer(config, "min-turnout", d.minTurnout(), 0),
        positive(config, "reopen-after-no-candidates", d.reopenAfterNoCandidates()),
        fraction(config, "recall-threshold", d.recallThreshold()),
        positive(config, "recall-cooldown", d.recallCooldown()),
        integer(config, "statement-max", d.statementMax(), 1),
        positive(config, "law-notice", d.lawNotice()),
        integer(config, "law-title-max", d.lawTitleMax(), 1),
        integer(config, "law-text-max", d.lawTextMax(), 1),
        duration(config, "inbox-retention", d.inboxRetention()),
        zone(config, "display-zone", d.displayZone()),
        text(config, "cancel-word", d.cancelWord()),
        text(config, "done-word", d.doneWord()));
  }

  private static String text(ConfigurationSection s, String key, String fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    String t = v.toString();
    if (t.isBlank()) throw bad(key, "must not be blank", null);
    return t;
  }

  private static Duration duration(ConfigurationSection s, String key, Duration fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    try {
      return Durations.parse(v.toString());
    } catch (IllegalArgumentException e) {
      throw bad(key, e.getMessage(), e);
    }
  }

  /** A duration that must be greater than zero: deadlines built from it must move forward. */
  private static Duration positive(ConfigurationSection s, String key, Duration fallback) {
    Duration d = duration(s, key, fallback);
    if (d.isZero()) throw bad(key, "must be greater than zero", null);
    return d;
  }

  private static int integer(ConfigurationSection s, String key, int fallback, int min) {
    Object v = s.get(key);
    if (v == null) return fallback;
    int n;
    if (v instanceof Integer i) {
      n = i;
    } else {
      try {
        n = Integer.parseInt(v.toString().trim());
      } catch (NumberFormatException e) {
        throw bad(key, "not a whole number: '" + v + "'", e);
      }
    }
    if (n < min) throw bad(key, "must be at least " + min + " but was " + n, null);
    return n;
  }

  private static double fraction(ConfigurationSection s, String key, double fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    double n;
    if (v instanceof Number num) {
      n = num.doubleValue();
    } else {
      try {
        n = Double.parseDouble(v.toString().trim());
      } catch (NumberFormatException e) {
        throw bad(key, "not a number: '" + v + "'", e);
      }
    }
    if (!(n >= 0.0 && n <= 1.0)) throw bad(key, "must be between 0 and 1 but was " + n, null);
    return n;
  }

  private static ZoneId zone(ConfigurationSection s, String key, ZoneId fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    try {
      return ZoneId.of(v.toString().trim());
    } catch (DateTimeException e) {
      throw bad(key, "unknown time zone: '" + v + "'", e);
    }
  }

  private static IllegalArgumentException bad(String key, String why, Throwable cause) {
    return new IllegalArgumentException("Invalid setting '" + key + "': " + why, cause);
  }
}
