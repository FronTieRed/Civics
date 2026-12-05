package dev.fosse.civics.core;

import java.time.Duration;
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
    String doneWord) {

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
        "done");
  }
}
