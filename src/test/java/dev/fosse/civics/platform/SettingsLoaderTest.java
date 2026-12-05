package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.fosse.civics.core.Settings;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import dev.fosse.civics.core.Settings.AfkMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class SettingsLoaderTest {
  private static YamlConfiguration yaml(String text) {
    YamlConfiguration y = new YamlConfiguration();
    try {
      y.loadFromString(text);
    } catch (InvalidConfigurationException e) {
      throw new IllegalStateException(e);
    }
    return y;
  }

  private static YamlConfiguration resource(String name) throws Exception {
    try (InputStream in = SettingsLoaderTest.class.getClassLoader().getResourceAsStream(name)) {
      assertNotNull(in, name + " must be on the classpath");
      try (Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
        return YamlConfiguration.loadConfiguration(r);
      }
    }
  }

  private static Settings load(String config, String charter) {
    return SettingsLoader.load(yaml(config), yaml(charter));
  }

  @Test void emptyFilesGiveSpecDefaults() {
    Settings s = SettingsLoader.load(new YamlConfiguration(), new YamlConfiguration());
    assertEquals(Settings.defaults(), s);
    assertEquals("President", s.leaderTitle());   assertEquals(2, s.maxPolice());
    assertEquals(Duration.ofDays(14), s.term());  assertEquals(Duration.ofHours(48), s.nominations());
    assertEquals(Duration.ofHours(72), s.voting()); assertEquals(Duration.ofHours(24), s.runoff());
    assertEquals(3, s.minTurnout());              assertEquals(0.40, s.recallThreshold());
    assertEquals(Duration.ofDays(7), s.rejoinCooldown()); assertEquals(Duration.ofHours(24), s.lawNotice());
    assertEquals(Duration.ofDays(10), s.leaderAbsent());  assertEquals(1500, s.lawTextMax());
  }

  @Test void otherDefaultsMatchSpec() {
    Settings s = Settings.defaults();
    assertEquals(Duration.ofHours(48), s.judgeInactive());
    assertEquals(Duration.ofHours(24), s.turnoutExtension());
    assertEquals(Duration.ofDays(7), s.reopenAfterNoCandidates());
    assertEquals(Duration.ofDays(7), s.recallCooldown());
    assertEquals(200, s.statementMax());
    assertEquals(40, s.lawTitleMax());
    assertEquals(Duration.ofDays(30), s.inboxRetention());
    assertEquals(ZoneId.of("UTC"), s.displayZone());
    assertEquals("cancel", s.cancelWord());
    assertEquals("done", s.doneWord());
  }

  @Test void economyDefaultsMatchSpec() {
    Settings s = SettingsLoader.load(new YamlConfiguration(), new YamlConfiguration());
    assertTrue(s.economyEnabled());
    var e = s.economy();
    assertEquals(10, e.rate()); assertEquals(5, e.bankReach()); assertEquals(Duration.ofDays(7), e.taxPeriod());
    assertEquals(Instant.parse("2026-01-05T00:00:00Z"), e.taxAnchor());
    assertEquals(Duration.ofHours(24), e.rateNotice());
    assertEquals(Duration.ofMinutes(60), e.activityThreshold());
    assertEquals(20, e.maxFlatTax()); assertEquals(500, e.maxWealthBp()); assertEquals(1000, e.maxBankFeeBp());
    assertEquals(50, e.maxSalary()); assertFalse(e.leaderSelfGrant());
    assertEquals("Credit", e.currencySingular()); assertEquals("Credits", e.currencyPlural());
    assertEquals(AfkMode.AUTO, e.afkSource()); assertEquals(Duration.ofMinutes(5), e.idleAfter());
    assertEquals(Duration.ofSeconds(30), e.activityFlush());
  }

  @Test void economyOverridesAreRead() {
    Settings s = load("""
        modules:
          economy: false
        currency-singular: Coin
        currency-plural: Coins
        rate: 4
        bank-reach: 8
        tax-period: 14d
        tax-anchor: 2026-02-02T12:00:00Z
        rate-notice: 12h
        activity-threshold: 30m
        afk-source: internal
        idle-after: 2m
        activity-flush: 10s
        """, """
        max-flat-tax: 7
        max-wealth-tax: 2.5
        max-bank-fee: 15
        max-salary: 9
        leader-self-grant: true
        """);
    var e = s.economy();
    assertFalse(s.economyEnabled());
    assertEquals("Coin", e.currencySingular()); assertEquals("Coins", e.currencyPlural());
    assertEquals(4, e.rate()); assertEquals(8, e.bankReach()); assertEquals(Duration.ofDays(14), e.taxPeriod());
    assertEquals(Instant.parse("2026-02-02T12:00:00Z"), e.taxAnchor());
    assertEquals(Duration.ofHours(12), e.rateNotice()); assertEquals(Duration.ofMinutes(30), e.activityThreshold());
    assertEquals(AfkMode.INTERNAL, e.afkSource()); assertEquals(Duration.ofMinutes(2), e.idleAfter());
    assertEquals(Duration.ofSeconds(10), e.activityFlush());
    assertEquals(7, e.maxFlatTax()); assertEquals(250, e.maxWealthBp()); assertEquals(1500, e.maxBankFeeBp());
    assertEquals(9, e.maxSalary()); assertTrue(e.leaderSelfGrant());
  }

  @Test void economyCharterKeysComeFromCharterOnly() {
    assertEquals(Settings.defaults(), load("max-flat-tax: 1\nmax-salary: 1\nleader-self-grant: true", ""));
    assertEquals(Settings.defaults(), load("", "rate: 3\nbank-reach: 1\ncurrency-plural: X"));
  }

  @Test void afkSourceParsesCaseInsensitivelyAndRejectsUnknown() {
    assertEquals(AfkMode.PURPUR, load("afk-source: Purpur", "").economy().afkSource());
    var ex = assertThrows(IllegalArgumentException.class, () -> load("afk-source: essentials", ""));
    assertTrue(ex.getMessage().contains("afk-source"));
  }

  @Test void percentagesParseToBasisPoints() {
    assertEquals(250, load("", "max-wealth-tax: 2.5").economy().maxWealthBp());
    assertEquals(1, load("", "max-bank-fee: 0.01").economy().maxBankFeeBp());
    assertEquals(10000, load("", "max-wealth-tax: 100").economy().maxWealthBp());
    var a = assertThrows(IllegalArgumentException.class, () -> load("", "max-wealth-tax: 2.555"));
    assertTrue(a.getMessage().contains("max-wealth-tax"));
    var b = assertThrows(IllegalArgumentException.class, () -> load("", "max-bank-fee: 100.5"));
    assertTrue(b.getMessage().contains("max-bank-fee"));
    var c = assertThrows(IllegalArgumentException.class, () -> load("", "max-bank-fee: -1"));
    assertTrue(c.getMessage().contains("max-bank-fee"));
  }

  @Test void badEconomyValuesNameTheKey() {
    for (String bad : java.util.List.of("rate: 0", "rate: x", "bank-reach: 0", "tax-period: 0d",
        "activity-threshold: 0m", "idle-after: 0m", "activity-flush: 0s", "tax-anchor: monday",
        "currency-plural: ''")) {
      String key = bad.substring(0, bad.indexOf(':'));
      var ex = assertThrows(IllegalArgumentException.class, () -> load(bad, ""), bad);
      assertTrue(ex.getMessage().contains("'" + key + "'"), ex.getMessage());
    }
    for (String bad : java.util.List.of("max-flat-tax: -1", "max-salary: -1", "max-flat-tax: x",
        "leader-self-grant: maybe")) {
      String key = bad.substring(0, bad.indexOf(':'));
      var ex = assertThrows(IllegalArgumentException.class, () -> load("", bad), bad);
      assertTrue(ex.getMessage().contains("'" + key + "'"), ex.getMessage());
    }
  }

  @Test void shippedFilesEqualDefaults() throws Exception {
    Settings s = SettingsLoader.load(resource("config.yml"), resource("charter.yml"));
    assertEquals(Settings.defaults(), s);
  }

  @Test void shippedConfigHasLuckPermsGroups() throws Exception {
    YamlConfiguration c = resource("config.yml");
    assertEquals("&6[President] ", c.getString("groups.leader.prefix"));
    assertEquals(100, c.getInt("groups.leader.weight"));
    assertEquals("&9[Police] ", c.getString("groups.police.prefix"));
    assertEquals(80, c.getInt("groups.police.weight"));
    assertEquals("&5[Judge] ", c.getString("groups.judge.prefix"));
    assertEquals(90, c.getInt("groups.judge.weight"));
  }

  @Test void overridesAreRead() {
    Settings s = load("""
        leader-title: Chancellor
        rejoin-cooldown: 3d
        judge-inactive: 12h
        leader-absent: 5d
        min-turnout: 2
        reopen-after-no-candidates: 2d
        recall-threshold: 0.5
        recall-cooldown: 1d
        statement-max: 100
        law-notice: 6h
        law-title-max: 20
        law-text-max: 800
        inbox-retention: 10d
        display-zone: Europe/Amsterdam
        cancel-word: stop
        done-word: finish
        """, """
        max-police: 4
        term: 7d
        nominations: 24h
        voting: 36h
        runoff: 12h
        turnout-extension: 6h
        """);
    assertEquals("Chancellor", s.leaderTitle());
    assertEquals(Duration.ofDays(3), s.rejoinCooldown());
    assertEquals(Duration.ofHours(12), s.judgeInactive());
    assertEquals(Duration.ofDays(5), s.leaderAbsent());
    assertEquals(2, (int) s.minTurnout());
    assertEquals(Duration.ofDays(2), s.reopenAfterNoCandidates());
    assertEquals(0.5, s.recallThreshold());
    assertEquals(Duration.ofDays(1), s.recallCooldown());
    assertEquals(100, (int) s.statementMax());
    assertEquals(Duration.ofHours(6), s.lawNotice());
    assertEquals(20, (int) s.lawTitleMax());
    assertEquals(800, (int) s.lawTextMax());
    assertEquals(Duration.ofDays(10), s.inboxRetention());
    assertEquals(ZoneId.of("Europe/Amsterdam"), s.displayZone());
    assertEquals("stop", s.cancelWord());
    assertEquals("finish", s.doneWord());
    assertEquals(4, (int) s.maxPolice());
    assertEquals(Duration.ofDays(7), s.term());
    assertEquals(Duration.ofHours(24), s.nominations());
    assertEquals(Duration.ofHours(36), s.voting());
    assertEquals(Duration.ofHours(12), s.runoff());
    assertEquals(Duration.ofHours(6), s.turnoutExtension());
  }

  @Test void charterKeysComeFromCharterOnly() {
    Settings s = load("term: 1d\nmax-police: 9", "");
    assertEquals(Settings.defaults(), s);
  }

  @Test void badDurationNamesTheKey() {
    var ex = assertThrows(IllegalArgumentException.class, () -> load("", "term: soon"));
    assertTrue(ex.getMessage().contains("term"));
    var ex2 = assertThrows(IllegalArgumentException.class, () -> load("law-notice: 5 days", ""));
    assertTrue(ex2.getMessage().contains("law-notice"));
  }

  @Test void badZoneNamesTheKey() {
    var ex = assertThrows(IllegalArgumentException.class, () -> load("display-zone: Mars/Olympus", ""));
    assertTrue(ex.getMessage().contains("display-zone"));
  }

  @Test void badNumbersNameTheKey() {
    var a = assertThrows(IllegalArgumentException.class, () -> load("min-turnout: -1", ""));
    assertTrue(a.getMessage().contains("min-turnout"));
    var b = assertThrows(IllegalArgumentException.class, () -> load("", "max-police: -2"));
    assertTrue(b.getMessage().contains("max-police"));
    var c = assertThrows(IllegalArgumentException.class, () -> load("statement-max: lots", ""));
    assertTrue(c.getMessage().contains("statement-max"));
    var d = assertThrows(IllegalArgumentException.class, () -> load("recall-threshold: 1.5", ""));
    assertTrue(d.getMessage().contains("recall-threshold"));
  }

  @Test void blankWordsRejected() {
    var ex = assertThrows(IllegalArgumentException.class, () -> load("cancel-word: ''", ""));
    assertTrue(ex.getMessage().contains("cancel-word"));
  }

  private static final java.util.List<String> POSITIVE_CHARTER =
      java.util.List.of("term", "nominations", "voting", "runoff", "turnout-extension");
  private static final java.util.List<String> POSITIVE_CONFIG = java.util.List.of(
      "reopen-after-no-candidates", "recall-cooldown", "leader-absent", "law-notice");
  private static final java.util.List<String> ZERO_OK_CONFIG =
      java.util.List.of("rejoin-cooldown", "inbox-retention");

  private static Settings loadKey(String key, String value) {
    String line = key + ": " + value;
    return POSITIVE_CHARTER.contains(key) ? load("", line) : load(line, "");
  }

  @Test void zeroDurationsRejectedWhereAStepMustAdvance() {
    for (String key : concat(POSITIVE_CHARTER, POSITIVE_CONFIG)) {
      for (String zero : java.util.List.of("0d", "0h", "0m", "0s")) {
        var ex = assertThrows(IllegalArgumentException.class, () -> loadKey(key, zero), key + "=" + zero);
        assertTrue(ex.getMessage().startsWith("Invalid setting '" + key + "': "), ex.getMessage());
      }
    }
  }

  @Test void zeroAllowedForCooldownAndRetention() {
    Settings s = load("rejoin-cooldown: 0d\ninbox-retention: 0s", "");
    assertEquals(Duration.ZERO, s.rejoinCooldown());
    assertEquals(Duration.ZERO, s.inboxRetention());
  }

  @Test void overflowingDurationsRejectedForEveryKey() {
    java.util.List<String> all = new java.util.ArrayList<>(concat(POSITIVE_CHARTER, POSITIVE_CONFIG));
    all.addAll(ZERO_OK_CONFIG);
    all.add("judge-inactive");
    for (String key : all) {
      for (String big : java.util.List.of("3651d", "9223372036854775807d", "99999999999999999999s")) {
        var ex = assertThrows(IllegalArgumentException.class, () -> loadKey(key, big), key + "=" + big);
        assertTrue(ex.getMessage().startsWith("Invalid setting '" + key + "': "), ex.getMessage());
      }
      loadKey(key, "3650d");
    }
  }

  private static java.util.List<String> concat(java.util.List<String> a, java.util.List<String> b) {
    java.util.List<String> out = new java.util.ArrayList<>(a);
    out.addAll(b);
    return out;
  }
}
