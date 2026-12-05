package dev.fosse.civics.core;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;

/** Server configuration read by every service. Defaults are the spec section 2 table. */
public record Settings(
    String leaderTitle,
    int maxPolice,
    Duration rejoinCooldown,
    Duration judgeInactive,
    Duration leaderAbsent,
    Duration term,
    Duration nominations,
    Duration voting,
    Duration runoff,
    Duration turnoutExtension,
    int minTurnout,
    Duration reopenAfterNoCandidates,
    double recallThreshold,
    Duration recallCooldown,
    int statementMax,
    Duration lawNotice,
    int lawTitleMax,
    int lawTextMax,
    Duration inboxRetention,
    ZoneId displayZone,
    String cancelWord,
    String doneWord,
    boolean economyEnabled,
    Economy economy) {

  /** Where the economy learns that a player is away from keyboard. */
  public enum AfkMode { AUTO, PURPUR, INTERNAL }

  /** Economy settings. Amounts are whole units, percentages are basis points (500 = 5.00%). */
  public record Economy(
      String currencySingular,
      String currencyPlural,
      long rate,
      int bankReach,
      Duration taxPeriod,
      Instant taxAnchor,
      Duration rateNotice,
      Duration activityThreshold,
      AfkMode afkSource,
      Duration idleAfter,
      Duration activityFlush,
      long maxFlatTax,
      int maxWealthBp,
      int maxBankFeeBp,
      long maxSalary,
      boolean leaderSelfGrant) {}


  public static Settings defaults() {
    return new Settings(
        "President",
        2,
        Duration.ofDays(7),
        Duration.ofHours(48),
        Duration.ofDays(10),
        Duration.ofDays(14),
        Duration.ofHours(48),
        Duration.ofHours(72),
        Duration.ofHours(24),
        Duration.ofHours(24),
        3,
        Duration.ofDays(7),
        0.40,
        Duration.ofDays(7),
        200,
        Duration.ofHours(24),
        40,
        1500,
        Duration.ofDays(30),
        ZoneId.of("UTC"),
        "cancel",
        "done",
        true,
        new Economy(
            "Credit",
            "Credits",
            10,
            5,
            Duration.ofDays(7),
            Instant.parse("2026-01-05T00:00:00Z"),
            Duration.ofHours(24),
            Duration.ofMinutes(60),
            AfkMode.AUTO,
            Duration.ofMinutes(5),
            Duration.ofSeconds(30),
            20,
            500,
            1000,
            50,
            false));
  }
}
