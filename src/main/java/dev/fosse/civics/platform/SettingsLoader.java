package dev.fosse.civics.platform;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.Settings.AfkMode;
import dev.fosse.civics.core.Settings.Economy;
import dev.fosse.civics.core.time.Durations;
import java.time.DateTimeException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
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
        text(config, "done-word", d.doneWord()),
        bool(config, "modules.economy", d.economyEnabled()),
        economy(config, charter, d.economy()));
  }

  private static Economy economy(ConfigurationSection config, ConfigurationSection charter, Economy d) {
    return new Economy(
        text(config, "currency-singular", d.currencySingular()),
        text(config, "currency-plural", d.currencyPlural()),
        wholeNumber(config, "rate", d.rate(), 1),
        integer(config, "bank-reach", d.bankReach(), 1),
        positive(config, "tax-period", d.taxPeriod()),
        instant(config, "tax-anchor", d.taxAnchor()),
        duration(config, "rate-notice", d.rateNotice()),
        positive(config, "activity-threshold", d.activityThreshold()),
        afkMode(config, "afk-source", d.afkSource()),
        positive(config, "idle-after", d.idleAfter()),
        positive(config, "activity-flush", d.activityFlush()),
        wholeNumber(charter, "max-flat-tax", d.maxFlatTax(), 0),
        basisPoints(charter, "max-wealth-tax", d.maxWealthBp()),
        basisPoints(charter, "max-bank-fee", d.maxBankFeeBp()),
        wholeNumber(charter, "max-salary", d.maxSalary(), 0),
        bool(charter, "leader-self-grant", d.leaderSelfGrant()));
  }

  private static boolean bool(ConfigurationSection s, String key, boolean fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    if (v instanceof Boolean b) return b;
    String t = v.toString().trim();
    if (t.equalsIgnoreCase("true")) return true;
    if (t.equalsIgnoreCase("false")) return false;
    throw bad(key, "must be true or false but was '" + v + "'", null);
  }

  private static long wholeNumber(ConfigurationSection s, String key, long fallback, long min) {
    Object v = s.get(key);
    if (v == null) return fallback;
    long n;
    if (v instanceof Integer || v instanceof Long) {
      n = ((Number) v).longValue();
    } else {
      try {
        n = Long.parseLong(v.toString().trim());
      } catch (NumberFormatException e) {
        throw bad(key, "not a whole number: '" + v + "'", e);
      }
    }
    if (n < min) throw bad(key, "must be at least " + min + " but was " + n, null);
    return n;
  }

  /** A percentage with at most two decimals, 0 to 100, as basis points: "2.5" gives 250. */
  private static int basisPoints(ConfigurationSection s, String key, int fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    BigDecimal pct;
    try {
      pct = new BigDecimal(v.toString().trim());
    } catch (NumberFormatException e) {
      throw bad(key, "not a number: '" + v + "'", e);
    }
    if (pct.signum() < 0 || pct.compareTo(BigDecimal.valueOf(100)) > 0) {
      throw bad(key, "must be between 0 and 100 but was " + v, null);
    }
    BigDecimal bp = pct.movePointRight(2);
    if (bp.stripTrailingZeros().scale() > 0) {
      throw bad(key, "at most two decimals allowed but was " + v, null);
    }
    return bp.intValueExact();
  }

  private static Instant instant(ConfigurationSection s, String key, Instant fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    if (v instanceof java.util.Date date) return date.toInstant(); // YAML reads bare timestamps as dates
    try {
      return Instant.parse(v.toString().trim());
    } catch (DateTimeException e) {
      throw bad(key, "not a UTC timestamp like 2026-01-05T00:00:00Z: '" + v + "'", e);
    }
  }

  private static AfkMode afkMode(ConfigurationSection s, String key, AfkMode fallback) {
    Object v = s.get(key);
    if (v == null) return fallback;
    try {
      return AfkMode.valueOf(v.toString().trim().toUpperCase(java.util.Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw bad(key, "must be auto, purpur or internal but was '" + v + "'", e);
    }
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
