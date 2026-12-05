# Civics Phase 1 (citizenship, offices, elections, laws) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Paper 26.3 plugin where friends become citizens, elect a Leader in real time, and the Leader appoints officers and enacts laws, fully usable from Java (chest menus) and Bedrock (native forms).

**Architecture:** One Gradle module. `core` is pure Java (rules and state machines over SQLite, driven by an injected `java.time.Clock`), so everything in it is tested with plain JUnit. `ui` defines each screen once and renders it as a chest inventory or a Cumulus form. `platform` and `hook` are thin Bukkit/LuckPerms/Floodgate adapters.

**Tech Stack:** Java 25, Gradle 9.9.3 (Kotlin DSL), paper-api `26.3.build.273-stable`, Floodgate API `2.2.5-SNAPSHOT` (Cumulus 1.1.2), LuckPerms API `5.5`, SQLite (bundled in Paper; `org.xerial:sqlite-jdbc:3.49.1.0` for tests), MockBukkit `mockbukkit-v26.3:4.130.1`, run-paper `3.1.0`.

**Spec:** `docs/superpowers/specs/2026-12-05-civics-design.md` (sections cited as §n, gap decisions as Gn).

## Global Constraints

- Server-side only: no client mods, resource packs, custom models or textures.
- Every player action has a Java path and a Bedrock path; screens are defined once and rendered both ways with the same options in the same order.
- Chest menus react to any single click identically; never branch on click type, shift, drag, number keys. Nothing exists only in item lore.
- Text input: Cumulus input on Bedrock; chat prompt with words `cancel` / `done` on Java. Never anvils or signs.
- Players are identified by UUID everywhere; names are display only.
- All instants are stored as UTC epoch milliseconds. All deadlines resolve through `processDue()`, also at startup.
- All player-facing text comes from `messages_en.yml`; no literals in code.
- Dependencies: only those in Tech Stack. `plugin.yml`, not `paper-plugin.yml`. `depend: [LuckPerms]`, `softdepend: [floodgate]`.
- Base package `dev.fosse.civics` (my call; rename is mechanical).
- Phase 1 has no money, no arrests, no jail. Menu entries for those are absent, not stubbed.
- Deferred from the design's phase 1 list to phase 2, where they get their first consumer: activity tracker and AFK hook. Phase 1 only needs "last seen".
- Irreversible actions (vote, enact, repeal, leave, resign, appoint, dismiss) end in a Confirm screen.
- JDK 25 is at `C:\Users\front\.jdks\openjdk-25.0.1`; the shell's default `java` is 19. Gradle is not installed: Task 1 bootstraps the wrapper.
- Do not commit unless the user asks; each task ends with a "ready to commit" checkpoint instead.

## Review Focus

1. **Restart long after several deadlines passed** (nominations and voting both ended while offline): `processDue()` must walk every missed transition in order, once. Test in Task 8.
2. **A voter leaves citizenship after the roll was fixed**: their cast vote still counts; turnout is measured against the fixed roll; they cannot vote after leaving. Test in Task 8.
3. **Player text containing `<red>`, `§c` or newlines** in a statement or law: stored verbatim, shown as literal text, never interpreted as formatting. Test in Task 5.
4. **Two known players whose names collide** (truncated gamertags) or a `.`-prefixed name typed in any case: lookup returns all matches, never silently the wrong one. Test in Task 4.
5. **Menu closed or player quits mid-flow** (Esc, B button, disconnect during a chat prompt): no state changes, the prompt is dropped, the next menu opens normally. Test in Task 11.

---

## File Structure

```
settings.gradle.kts, build.gradle.kts, gradle/wrapper/*, .gitignore
src/main/resources/  plugin.yml  config.yml  charter.yml  messages_en.yml
src/main/java/dev/fosse/civics/
  CivicsPlugin.java                 wiring only
  core/Outcome.java                 result of any player action
  core/Settings.java                all config values as records
  core/time/Durations.java          "14d" -> Duration
  core/player/PlayerDirectory.java  UUID <-> last name, last seen
  core/notify/Notifier.java, StoredNotifier.java, OnlineView.java, RecordType.java
  core/citizen/CitizenshipService.java, LeaveBlocker.java
  core/office/OfficeService.java, Office.java, GroupSync.java
  core/election/ElectionService.java, ElectionPhase.java, ElectionView.java
  core/law/LawService.java, Law.java, LawBookPages.java
  core/admin/PauseService.java
  storage/Database.java, Migrations.java
  ui/Screen.java (sealed: ListScreen, ConfirmScreen, InputScreen, TextScreen), Button.java, Field.java
  ui/Menus.java                     picks renderer per player
  ui/chest/ChestRenderer.java, ChestHolder.java, ChatPrompt.java
  ui/form/FormRenderer.java
  ui/screens/MainMenu.java, CitizenshipScreens.java, ElectionScreens.java, LawScreens.java,
             GovernmentScreens.java, RecordScreens.java, InboxScreens.java, AdminScreens.java
  command/CivicsCommand.java
  platform/SettingsLoader.java, Messages.java, BukkitOnlineView.java, Listeners.java,
           TownHall.java, LawLectern.java, Ticker.java
  hook/floodgate/FloodgateHook.java, hook/luckperms/LuckPermsGroupSync.java
src/test/java/dev/fosse/civics/...   mirrors main; FakeClock, TestDb, RecordingNotifier helpers
```

---

### Task 1: Build scaffold

**Files:** Create `settings.gradle.kts`, `build.gradle.kts`, `.gitignore`, `gradle/wrapper/*`, `src/main/resources/plugin.yml`, `src/main/java/dev/fosse/civics/CivicsPlugin.java`, `src/main/java/dev/fosse/civics/core/time/Durations.java`. Test: `src/test/java/dev/fosse/civics/core/time/DurationsTest.java`.

**Interfaces — Produces:** `Durations.parse(String) : java.time.Duration`; `./gradlew test`, `./gradlew build`, `./gradlew runServer`.

- [ ] **Step 1: Bootstrap the wrapper.** Download `https://services.gradle.org/distributions/gradle-9.9.3-bin.zip` into the session scratchpad, unzip, and with `JAVA_HOME` set to the JDK 25 path run `<unzipped>/bin/gradle wrapper --gradle-version 9.9.3` in the project root.
- [ ] **Step 2: Write `build.gradle.kts`.** Plugins: `java`, `xyz.jpenilla.run-paper` 3.1.0. Toolchain 25. Repositories: mavenCentral, `https://repo.papermc.io/repository/maven-public/`, `https://repo.opencollab.dev/main/`. `compileOnly`: paper-api, floodgate api, luckperms api (exact coordinates in Tech Stack). `testImplementation`: the same three, MockBukkit, sqlite-jdbc; `testRuntimeOnly("org.junit.platform:junit-platform-launcher")`. `tasks.test { useJUnitPlatform() }`. `tasks.runServer { minecraftVersion("26.3") }`. `.gitignore`: `.gradle/ build/ run/ out/ *.db*`.
- [ ] **Step 3: Write the failing test.**

```java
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
```

- [ ] **Step 4:** Run `./gradlew test`; expect compile failure (`Durations` missing).
- [ ] **Step 5:** Implement `Durations.parse` (regex `^(\d+)([dhms])$`), an empty `CivicsPlugin extends JavaPlugin`, and `plugin.yml` (`name: Civics`, `main: dev.fosse.civics.CivicsPlugin`, `api-version: '26.3'`, `depend: [LuckPerms]`, `softdepend: [floodgate]`).
- [ ] **Step 6:** Run `./gradlew build`; expect `BUILD SUCCESSFUL` and `build/libs/Civics-*.jar`.
- [ ] **Step 7:** Checkpoint: ready to commit.

### Task 2: Database and migrations

**Files:** Create `storage/Database.java`, `storage/Migrations.java`. Test: `storage/DatabaseTest.java`, helper `TestDb.java`.

**Interfaces — Produces:**
- `Database.open(Path file)`, `Database.inMemory()`, `<T> T tx(SqlFn<T> work)` where `SqlFn<T> { T apply(Connection c) throws SQLException; }`, `void run(SqlConsumer work)`, `close()`. `tx` is reentrant on the same thread (inner call joins the outer transaction), serialises threads with one lock, commits on return, rolls back on any exception and rethrows as `IllegalStateException`.
- `Migrations.apply(Database)`: idempotent; table `schema_version(version INTEGER)`.
- `TestDb.fresh() : Database` (in-memory, migrated).

Schema V1 (all times INTEGER epoch ms, UUIDs TEXT):

```sql
players(uuid PK, last_name, first_seen, last_seen);
citizens(uuid PK, since, alt INTEGER DEFAULT 0);
citizen_history(uuid, joined_at, left_at);            -- left_at NULL while citizen
government(id PK CHECK(id=1), leader, term_ends_at, recall_cooldown_until, paused_at);
offices(uuid PK, office);                             -- POLICE | JUDGE
elections(id PK AUTOINCREMENT, kind, phase, round, opened_at, deadline, extended INTEGER, closed_at, outcome);
election_roll(election_id, voter, PRIMARY KEY(election_id, voter));
candidates(election_id, uuid, statement, withdrawn INTEGER, PRIMARY KEY(election_id, uuid));
votes_cast(election_id, round, voter, PRIMARY KEY(election_id, round, voter));
tallies(election_id, round, choice, count, PRIMARY KEY(election_id, round, choice));
petitions(id PK AUTOINCREMENT, started_at, open INTEGER);
petition_signatures(petition_id, uuid, PRIMARY KEY(petition_id, uuid));
laws(number PK AUTOINCREMENT, title, text, max_fine, max_jail_minutes, enacted_by, enacted_at, effective_at, repealed_at, announced INTEGER);
inbox(id PK AUTOINCREMENT, uuid, created_at, read_at, key, args);
records(id PK AUTOINCREMENT, type, at, actor, key, args);
locations(name PK, world, x, y, z);                   -- TOWN_HALL, LAW_LECTERN
```

`args` columns hold the arguments joined with U+001F.

- [ ] **Step 1: Write failing tests.**

```java
@Test void migrationsAreIdempotent() {
  Database db = Database.inMemory();
  Migrations.apply(db); Migrations.apply(db);
  assertEquals(1, db.tx(c -> count(c, "SELECT COUNT(*) FROM schema_version")));
  assertEquals(1, db.tx(c -> count(c, "SELECT COUNT(*) FROM government")));   // row id=1 seeded
}
@Test void failedTransactionRollsBack() {
  Database db = TestDb.fresh();
  assertThrows(IllegalStateException.class, () -> db.run(c -> {
    exec(c, "INSERT INTO citizens(uuid, since) VALUES('a', 1)");
    throw new SQLException("boom");
  }));
  assertEquals(0, db.tx(c -> count(c, "SELECT COUNT(*) FROM citizens")));
}
@Test void nestedTxJoinsOuter() { /* inner insert, outer throws -> 0 rows */ }
@Test void fileDatabaseUsesWalAndFullSync(@TempDir Path dir) {
  Database db = Database.open(dir.resolve("civics.db"));
  assertEquals("wal", db.tx(c -> str(c, "PRAGMA journal_mode")));
  assertEquals(2, db.tx(c -> count(c, "PRAGMA synchronous")));                // 2 = FULL
}
```

- [ ] **Step 2:** Run `./gradlew test --tests '*DatabaseTest'`; expect failure.
- [ ] **Step 3:** Implement `Database` (one `Connection`, `ReentrantLock`, depth counter; pragmas `journal_mode=WAL`, `synchronous=FULL`, `foreign_keys=ON`, `busy_timeout=5000`) and `Migrations` with the schema above.
- [ ] **Step 4:** Run the tests; expect PASS.
- [ ] **Step 5:** Checkpoint.

### Task 3: Settings

**Files:** Create `core/Settings.java`, `platform/SettingsLoader.java`, `resources/config.yml`, `resources/charter.yml`. Test: `platform/SettingsLoaderTest.java`.

**Interfaces — Produces:** `record Settings(String leaderTitle, int maxPolice, Duration rejoinCooldown, Duration judgeInactive, Duration leaderAbsent, Duration term, Duration nominations, Duration voting, Duration runoff, Duration turnoutExtension, int minTurnout, Duration reopenAfterNoCandidates, double recallThreshold, Duration recallCooldown, int statementMax, Duration lawNotice, int lawTitleMax, int lawTextMax, Duration inboxRetention, ZoneId displayZone, String cancelWord, String doneWord)`; `Settings.defaults()`; `SettingsLoader.load(ConfigurationSection config, ConfigurationSection charter) : Settings`.

`charter.yml` holds `max-police`, `term`, `nominations`, `voting`, `runoff`, `turnout-extension`; everything else is in `config.yml`. Defaults are exactly the §2 table.

- [ ] **Step 1: Failing tests.**

```java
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
@Test void shippedFilesEqualDefaults() { /* load resources/config.yml + charter.yml -> equals defaults() */ }
@Test void overridesAreRead() { /* charter term: 7d, config min-turnout: 2 */ }
@Test void badDurationNamesTheKey() {
  var ex = assertThrows(IllegalArgumentException.class, () -> load("term: soon"));
  assertTrue(ex.getMessage().contains("term"));
}
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 4: Player directory

**Files:** Create `core/player/PlayerDirectory.java`. Test: `core/player/PlayerDirectoryTest.java`, helper `FakeClock.java` (`extends Clock`, `advance(Duration)`, starts `2026-01-05T00:00:00Z`).

**Interfaces — Produces:** `PlayerDirectory(Database, Clock)`; `void seen(UUID, String name)` (upsert, updates name and `last_seen`); `String name(UUID)` (last name, or the UUID's first 8 chars if unknown); `Optional<Instant> lastSeen(UUID)`; `List<UUID> findByName(String)` (case-insensitive exact match, all matches, most recently seen first); `List<UUID> all()`.

- [ ] **Step 1: Failing tests.**

```java
@Test void nameChangeKeepsUuid() {
  dir.seen(A, "Steve"); clock.advance(ofDays(1)); dir.seen(A, "Stefan");
  assertEquals("Stefan", dir.name(A));
  assertEquals(List.of(), dir.findByName("Steve"));
  assertEquals(List.of(A), dir.findByName("STEFAN"));
}
@Test void prefixedBedrockNameIsFound() {
  dir.seen(B, ".Gamer_Tag");
  assertEquals(List.of(B), dir.findByName(".gamer_tag"));
  assertEquals(List.of(), dir.findByName("Gamer_Tag"));
}
@Test void collidingNamesReturnAllNewestFirst() {      // Review Focus 4
  dir.seen(A, ".LongGamertagAbc"); clock.advance(ofHours(1)); dir.seen(B, ".LongGamertagAbc");
  assertEquals(List.of(B, A), dir.findByName(".longgamertagabc"));
}
@Test void unknownUuidGetsShortId() { assertEquals(A.toString().substring(0, 8), dir.name(A)); }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 5: Messages and notifications

**Files:** Create `core/Outcome.java`, `core/notify/{Notifier,StoredNotifier,OnlineView,RecordType}.java`, `platform/Messages.java`, `resources/messages_en.yml`. Test: `platform/MessagesTest.java`, `core/notify/StoredNotifierTest.java`, helper `RecordingNotifier.java`.

**Interfaces — Produces:**
- `record Outcome(boolean ok, String key, List<String> args)`; `Outcome.ok(String key, String... args)`, `Outcome.fail(String key, String... args)`.
- `enum RecordType { LAW, ELECTION, VERDICT, PARDON, ADMIN, LEDGER }` (last three unused until later phases).
- `interface OnlineView { Set<UUID> online(); void send(UUID to, String key, List<String> args); }`
- `interface Notifier { void tell(UUID to, String key, String... args); void announce(String key, String... args); void record(RecordType type, UUID actor, String key, String... args); }`
- `StoredNotifier(Database, Clock, OnlineView, Supplier<Collection<UUID>> citizens)`: `tell` sends if online, else stores in `inbox`; `announce` sends to everyone online and stores for every citizen who is offline; `record` inserts into `records`. Also `List<InboxEntry> unread(UUID)`, `void markRead(UUID)`, `List<RecordEntry> records(RecordType, int limit, int offset)`, `void purge(Duration retention)`.
- `Messages(ConfigurationSection)`: `Component component(String key, List<String> args)`, `String plain(String key, List<String> args)` (legacy `§` text for forms and chest titles). Placeholders are `<0>`, `<1>`…, inserted as **unparsed text**. Unknown key renders as `!key!`.
- [unverified] `net.kyori.adventure.text.minimessage.MiniMessage` is on the paper-api classpath: confirm with a compile before relying on it; if absent, fall back to legacy `&` codes with `LegacyComponentSerializer`.

- [ ] **Step 1: Failing tests.**

```java
@Test void placeholdersAreNotParsedAsFormatting() {            // Review Focus 3
  Messages m = messages("greet: '<green>Hi <0>'");
  assertEquals("Hi <red>Bob§c", PlainTextComponentSerializer.plainText()
      .serialize(m.component("greet", List.of("<red>Bob§c"))));
}
@Test void unknownKeyIsVisible() { assertEquals("!nope!", m.plain("nope", List.of())); }
@Test void everyKeyUsedInCodeExists() { /* scan src/main for "\"[a-z]+(\\.[a-z-]+)+\"" passed to Outcome/Notifier; assert each is in messages_en.yml */ }

@Test void tellStoresWhenOffline() {
  notifier.tell(A, "x.y", "1");
  assertEquals(1, notifier.unread(A).size()); assertTrue(online.sent.isEmpty());
}
@Test void announceReachesOnlineAndStoresForOfflineCitizens() {
  online.set(A); citizens = List.of(A, B);
  notifier.announce("law.enacted", "3");
  assertEquals(List.of(A), online.sentTo()); assertEquals(1, notifier.unread(B).size());
  assertEquals(0, notifier.unread(A).size());
}
@Test void purgeDropsOnlyOldReadEntries() { /* read + 31 d -> gone; unread + 31 d -> kept */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 6: Citizenship

**Files:** Create `core/citizen/{CitizenshipService,LeaveBlocker}.java`. Test: `core/citizen/CitizenshipServiceTest.java`.

**Interfaces — Consumes:** `Database`, `Clock`, `Settings.rejoinCooldown`, `Notifier`.
**Produces:** `interface LeaveBlocker { Optional<Outcome> blocks(UUID citizen); }`; `CitizenshipService(Database, Clock, Settings, Notifier)`; `void addBlocker(LeaveBlocker)`; `void onLeave(Consumer<UUID>)`; `Outcome join(UUID)`; `Outcome leave(UUID)`; `boolean isCitizen(UUID)`; `boolean isAlt(UUID)`; `Outcome setAlt(UUID admin, UUID target, boolean alt)` (records `RecordType.ADMIN`); `List<UUID> citizens()`; `List<UUID> eligible()` (citizens minus alts); `boolean wasCitizenAt(UUID, Instant)`.

Message keys: `citizen.joined`, `citizen.already`, `citizen.cooldown` (arg: time left), `citizen.left`, `citizen.not`, `admin.alt-set`.

- [ ] **Step 1: Failing tests.**

```java
@Test void joinThenLeaveThenCooldown() {
  assertTrue(svc.join(A).ok()); assertFalse(svc.join(A).ok());
  assertTrue(svc.leave(A).ok()); assertFalse(svc.isCitizen(A));
  assertEquals("citizen.cooldown", svc.join(A).key());
  clock.advance(ofDays(7)); assertTrue(svc.join(A).ok());
}
@Test void blockerStopsLeaving() {
  svc.join(A); svc.addBlocker(u -> Optional.of(Outcome.fail("x.blocked")));
  assertEquals("x.blocked", svc.leave(A).key()); assertTrue(svc.isCitizen(A));
}
@Test void leaveListenersRun() { /* onLeave consumer receives A */ }
@Test void altsAreCitizensButNotEligible() {
  svc.join(A); svc.join(B); svc.setAlt(ADMIN, B, true);
  assertEquals(List.of(A), svc.eligible()); assertTrue(svc.isCitizen(B));
}
@Test void historyAnswersWasCitizenAt() {
  svc.join(A); Instant t1 = clock.instant(); clock.advance(ofDays(1)); svc.leave(A);
  assertTrue(svc.wasCitizenAt(A, t1)); assertFalse(svc.wasCitizenAt(A, clock.instant()));
}
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 7: Offices and LuckPerms groups

**Files:** Create `core/office/{Office,OfficeService,GroupSync}.java`, `hook/luckperms/LuckPermsGroupSync.java`. Test: `core/office/OfficeServiceTest.java`.

**Interfaces — Consumes:** `CitizenshipService`, `PlayerDirectory.lastSeen`, `Settings.maxPolice`, `Settings.judgeInactive`.
**Produces:**
- `enum Office { LEADER, POLICE, JUDGE }`; group names `civics_leader`, `civics_police`, `civics_judge`.
- `interface GroupSync { void set(UUID player, Office office, boolean member); void reconcile(Map<UUID, Office> holders); }`
- `OfficeService(Database, Clock, Settings, CitizenshipService, Notifier, GroupSync)`: `Optional<UUID> leader()`; `List<UUID> police()`; `Optional<UUID> judge()`; `Optional<Office> officeOf(UUID)`; `Outcome appoint(UUID leader, UUID target, Office)`; `Outcome dismiss(UUID leader, UUID target)`; `void installLeader(UUID winner, Instant termEnds)` (vacates the winner's other office, G9); `void vacateLeader()`; `Map<UUID, Office> holders()`. Registers itself as an `onLeave` listener: a leaving Police/Judge is removed. (A leaving Leader is handled by Task 9.)
- Refusals (keys): `office.not-leader`, `office.not-citizen`, `office.is-alt`, `office.already-holds` (one office per person), `office.police-full`, `office.judge-taken`, `office.self` (Leader cannot appoint themself).
- `LuckPermsGroupSync`: creates the three groups if missing via `GroupManager#createAndLoadGroup`, sets `PrefixNode`/`WeightNode` from config when the group was just created, and toggles `InheritanceNode.builder(group).build()` with `UserManager#modifyUser`. Not unit-tested; verified in Task 14.

- [ ] **Step 1: Failing tests** (with a `FakeGroupSync` recording calls).

```java
@Test void leaderAppointsUpToMaxPolice() {
  citizens(L, P1, P2, P3); offices.installLeader(L, later);
  assertTrue(offices.appoint(L, P1, POLICE).ok()); assertTrue(offices.appoint(L, P2, POLICE).ok());
  assertEquals("office.police-full", offices.appoint(L, P3, POLICE).key());
  assertEquals(List.of("set P1 POLICE true", "set P2 POLICE true"), sync.calls().subList(1, 3));
}
@Test void onePersonOneOffice() { /* P1 police -> appoint as JUDGE fails office.already-holds */ }
@Test void onlyLeaderAppoints() { assertEquals("office.not-leader", offices.appoint(P1, P2, POLICE).key()); }
@Test void altAndNonCitizenRefused() { ... }
@Test void newLeaderDropsOldOffice() {
  offices.appoint(L, P1, JUDGE); offices.installLeader(P1, later);
  assertEquals(Optional.empty(), offices.judge()); assertEquals(Optional.of(P1), offices.leader());
}
@Test void leavingCitizenshipRemovesOffice() { offices.appoint(L, P1, POLICE); citizenship.leave(P1); assertEquals(List.of(), offices.police()); }
@Test void appointeesSurviveLeaderChange() { /* P1 police; vacateLeader(); installLeader(X) -> P1 still police */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 8: Election cycle

**Files:** Create `core/election/{ElectionPhase,ElectionView,ElectionService}.java`. Test: `core/election/ElectionCycleTest.java`.

**Interfaces — Consumes:** `CitizenshipService.eligible/isCitizen`, `OfficeService.installLeader/leader`, `Notifier`, `Settings`.
**Produces:**
- `enum ElectionPhase { NONE, NOMINATIONS, VOTING, VOTING_EXTENDED, RUNOFF, RECALL_VOTE, IDLE_NO_CANDIDATES, TERM }`
- `record ElectionView(ElectionPhase phase, Instant deadline, List<Candidate> candidates, boolean confirmation, int rollSize, int votesCast)`; `record Candidate(UUID uuid, String statement)`. Never exposes per-candidate counts before the round closes.
- `ElectionService(Database, Clock, Settings, CitizenshipService, OfficeService, PlayerDirectory, Notifier, RandomGenerator)` (`PlayerDirectory` is used by Task 9 for the absence rule):
  - `Outcome openFirst(UUID admin)` (only from `NONE`; records `ADMIN`)
  - `Outcome stand(UUID, String statement)`; `Outcome withdraw(UUID)`
  - `Outcome vote(UUID voter, String choice)`: `choice` is a candidate UUID string, or `"YES"` / `"NO"`
  - `boolean hasVoted(UUID)`; `ElectionView view()`; `List<Result> results(int limit)` with `record Result(long id, Instant closedAt, String outcome, Map<String,Integer> totals)`
  - `void processDue()`: loops until no transition is due at `clock.instant()`
  - Registers a `LeaveBlocker` (`election.candidate-cannot-leave`, G7).

Rules (each is one test below): voter roll = `eligible()` at the instant nominations open; standing needs citizen, not alt, statement ≤ `statementMax`; withdraw only in `NOMINATIONS`; vote requires being on the roll, still a citizen, and not having voted this round; a vote inserts into `votes_cast` and increments `tallies` in one `tx`; required turnout = `min(minTurnout, rollSize)`; ties among leaders go to `RUNOFF` with only those candidates; runoff tie → `random.nextInt(n)`; results are recorded as `RecordType.ELECTION` with totals only; every phase change is announced.

- [ ] **Step 1: Failing tests** (helper `run(Duration)` = advance clock + `processDue()`).

```java
@Test void fullCycleElectsMostVoted() {
  citizens(A, B, C, D); svc.openFirst(ADMIN);
  svc.stand(A, "a"); svc.stand(B, "b"); run(ofHours(48));
  assertEquals(VOTING, svc.view().phase());
  svc.vote(A, id(A)); svc.vote(C, id(A)); svc.vote(D, id(B)); run(ofHours(72));
  assertEquals(Optional.of(A), offices.leader()); assertEquals(TERM, svc.view().phase());
  assertEquals(Map.of(id(A), 2, id(B), 1), svc.results(1).get(0).totals());
}
@Test void voteIsFinalAndSingle() { assertTrue(svc.vote(C, id(A)).ok()); assertEquals("election.already-voted", svc.vote(C, id(B)).key()); }
@Test void lateJoinerIsNotOnRoll() { /* E joins after openFirst -> vote fails election.not-on-roll */ }
@Test void noCandidatesIdlesThenReopensAfter7Days() {
  svc.openFirst(ADMIN); run(ofHours(48)); assertEquals(IDLE_NO_CANDIDATES, svc.view().phase());
  run(ofDays(7)); assertEquals(NOMINATIONS, svc.view().phase());
}
@Test void singleCandidateNeedsYesMajority() { /* YES 2 / NO 1 -> leader; YES 1 / NO 1 -> IDLE_NO_CANDIDATES */ }
@Test void lowTurnoutExtendsOnceThenStands() {
  /* roll 4, 1 vote at close -> VOTING_EXTENDED, deadline +24h; still 1 vote -> winner installed */
}
@Test void zeroVotesAfterExtensionIsNoCandidates() { ... }
@Test void turnoutRequirementShrinksWithSmallRoll() { /* roll 2, both vote -> no extension */ }
@Test void tieGoesToRunoffBetweenLeadersOnly() { /* A2 B2 C1 -> RUNOFF, candidates == [A,B], 24h */ }
@Test void runoffTieIsDrawnAndRecorded() { /* seeded RandomGenerator -> deterministic winner; record text contains "draw" key */ }
@Test void termEndOpensNominationsAndIncumbentStays() {
  elect(A); run(ofDays(14)); assertEquals(NOMINATIONS, svc.view().phase()); assertEquals(Optional.of(A), offices.leader());
}
@Test void leaderOnlyCitizenCanElectThemself() { /* 1 citizen stands, votes YES -> leader */ }
@Test void candidateCannotLeaveCitizenship() { assertEquals("election.candidate-cannot-leave", citizenship.leave(A).key()); }
@Test void withdrawOnlyDuringNominations() { ... }
@Test void viewHidesRunningTotals() { /* ElectionView has no totals; results() empty until close */ }
@Test void restartAfterLongDowntimeWalksAllTransitions() {       // Review Focus 1
  citizens(A, B, C); svc.openFirst(ADMIN); svc.stand(A, "a"); svc.stand(B, "b");
  clock.advance(ofDays(30));
  new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, rng).processDue();
  // nominations closed -> voting closed with 0 votes -> extended -> 0 votes -> idle -> reopened (7 d) -> ...
  assertNotEquals(VOTING, view().phase()); assertEquals(Optional.empty(), offices.leader());
  assertEquals(announcements().stream().distinct().count(), announcements().size());   // nothing announced twice
}
@Test void voterWhoLeftAfterRollKeepsVoteButCannotVoteLater() {  // Review Focus 2
  /* C votes then leaves: vote counts, rollSize unchanged. D leaves before voting: vote fails citizen.not */
}
```

- [ ] **Step 2:** Run `./gradlew test --tests '*ElectionCycleTest'`; expect failure.
- [ ] **Step 3:** Implement. `processDue()` reads the open election row, and while `deadline <= now` applies exactly one transition inside one `tx` (so a crash between transitions resumes cleanly), using the stored deadline, not `now`, as the base for the next deadline.
- [ ] **Step 4:** Run; expect PASS.
- [ ] **Step 5:** Checkpoint.

### Task 9: Mid-term changes (resignation, recall, absence)

**Files:** Modify `core/election/ElectionService.java`. Test: `core/election/MidTermTest.java`.

**Interfaces — Produces (added to `ElectionService`):** `Outcome resign(UUID)`; `Outcome startPetition(UUID)`; `Outcome signPetition(UUID)`; `PetitionView petition()` with `record PetitionView(boolean open, List<UUID> signers, int needed)`; `processDue()` additionally vacates a Leader whose `lastSeen` is older than `leaderAbsent`. Registers an `onLeave` listener: a leaving Leader vacates the office.

Rules: threshold = `max(1, ceil(recallThreshold × eligible excluding the Leader))`; Leader and alts cannot sign; reaching the threshold opens `RECALL_VOTE` (YES/NO, `voting` window, same turnout rule, roll fixed at that instant); YES majority → `vacateLeader()` and `NOMINATIONS` at once; otherwise back to `TERM` with the original term end and `recall_cooldown_until = now + recallCooldown`; every vacancy opens `NOMINATIONS` immediately; petitions are refused outside `TERM`.

- [ ] **Step 1: Failing tests.**

```java
@Test void resignationOpensNominationsAndKeepsAppointees() {
  elect(A); offices.appoint(A, B, POLICE); assertTrue(svc.resign(A).ok());
  assertEquals(Optional.empty(), offices.leader()); assertEquals(NOMINATIONS, svc.view().phase());
  assertEquals(List.of(B), offices.police());
}
@Test void petitionThresholdIsCeil40PercentExcludingLeader() {
  citizens(A, B, C, D, E, F); elect(A);                      // 5 others -> ceil(2.0) = 2
  svc.startPetition(B); assertEquals(2, svc.petition().needed()); assertEquals(TERM, svc.view().phase());
  svc.signPetition(C); assertEquals(RECALL_VOTE, svc.view().phase());
}
@Test void leaderAndAltsCannotSign() { ... }
@Test void recallYesVacatesAndReopens() { ... }
@Test void recallNoRestoresTermAndBlocksPetitionsFor7Days() {
  /* phase TERM, term end unchanged; startPetition -> election.recall-cooldown; +7 d -> ok */
}
@Test void twoCitizensNeedOneSignature() { citizens(A, B); elect(A); svc.startPetition(B); assertEquals(RECALL_VOTE, svc.view().phase()); }
@Test void absentLeaderIsVacatedAfter10Days() {
  elect(A); directory.seen(A, "A"); run(ofDays(10).plusSeconds(1));
  assertEquals(Optional.empty(), offices.leader()); assertEquals(NOMINATIONS, svc.view().phase());
}
@Test void leaderLeavingCitizenshipVacates() { ... }
@Test void recallVoteIsSecretButSignaturesArePublic() { /* petition().signers() lists B, C; no API returns who voted YES */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 10: Laws and the law book

**Files:** Create `core/law/{Law,LawService,LawBookPages}.java`. Test: `core/law/LawServiceTest.java`, `core/law/LawBookPagesTest.java`.

**Interfaces — Consumes:** `OfficeService.leader`, `Notifier`, `Settings.lawNotice/lawTitleMax/lawTextMax`.
**Produces:**
- `record Law(int number, String title, String text, long maxFine, int maxJailMinutes, UUID enactedBy, Instant enactedAt, Instant effectiveAt, Instant repealedAt)` with `Status status(Instant now)` → `PENDING | ACTIVE | REPEALED`.
- `LawService(Database, Clock, Settings, OfficeService, Notifier)`: `Outcome enact(UUID leader, String title, String text, long maxFine, int maxJailMinutes)`; `Outcome repeal(UUID leader, int number)`; `List<Law> all()`; `List<Law> active()`; `Optional<Law> get(int)`; `void processDue()` (announces `law.in-effect` once when a pending law becomes active); `long version()` (increments on every enact/repeal/activation; the lectern uses it to know when to rewrite).
- `LawBookPages.render(List<Law> laws, Instant now, Function<String,String> text) : List<String>`: page 1 is an index; each law starts on a new page; text is split at word boundaries into pages of at most 240 characters (a Java book page shows about 14 lines × 19 characters; 1024 is the storage limit, not what fits on screen); at most 100 pages, the last one being the `lawbook.continued` message when truncated.
- Phase 1 has no Charter money caps, so `maxFine ≥ 0` and `maxJailMinutes ≥ 0` are the only range checks; phases 2 and 3 add the caps.

- [ ] **Step 1: Failing tests.**

```java
@Test void enactedLawIsPendingForNoticePeriodThenActive() {
  elect(L); assertTrue(laws.enact(L, "No griefing", "Do not grief.", 50, 10).ok());
  assertEquals(PENDING, laws.get(1).get().status(clock.instant())); assertEquals(List.of(), laws.active());
  run(ofHours(24)); assertEquals(1, laws.active().size());
  assertEquals(List.of("law.enacted", "law.in-effect"), notifier.announcedKeys());
}
@Test void activationAnnouncedOnceAcrossRestarts() { ... }
@Test void repealIsImmediateAndNumbersAreNeverReused() { /* repeal 1, enact again -> number 2 */ }
@Test void onlyLeaderEnactsOrRepeals() { assertEquals("office.not-leader", laws.enact(P, "t", "x", 0, 0).key()); }
@Test void limitsEnforced() { /* title 41 chars -> law.title-too-long; text 1501 -> law.text-too-long; negative fine -> law.bad-number */ }
@Test void noLeaderNoLaws() { assertFalse(laws.enact(A, "t", "x", 0, 0).ok()); }

@Test void pagesSplitAtWordsAndStayWithin240() {
  List<String> pages = LawBookPages.render(List.of(law(1, "T", "word ".repeat(300))), now, k -> k);
  assertTrue(pages.stream().allMatch(p -> p.length() <= 240));
  assertFalse(pages.get(1).endsWith("wor"));
}
@Test void hundredPageCapEndsWithContinuedNotice() { /* 150 laws -> size 100, last == "lawbook.continued" */ }
@Test void repealedLawsAreOmittedPendingAreMarked() { ... }
@Test void emptyBookHasOnePage() { assertEquals(1, LawBookPages.render(List.of(), now, k -> k).size()); }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 11: Menu framework (one definition, two renderers)

**Files:** Create `ui/{Screen,Button,Field,Menus}.java`, `ui/chest/{ChestRenderer,ChestHolder,ChatPrompt}.java`, `ui/form/FormRenderer.java`, `hook/floodgate/FloodgateHook.java`. Test: `ui/chest/ChestRendererTest.java`, `ui/chest/ChatPromptTest.java`, `ui/form/FormRendererTest.java`.

**Interfaces — Produces:**

```java
sealed interface Screen permits ListScreen, ConfirmScreen, InputScreen, TextScreen {}
record Button(String label, Material icon, boolean enabled, String disabledReason, Runnable action) {}
record ListScreen(String title, String body, List<Button> buttons, Runnable back) implements Screen {}       // back may be null (main menu)
record ConfirmScreen(String title, String body, String yes, String no, Runnable onYes, Runnable onNo) implements Screen {}
sealed interface Field permits TextField, NumberField, ChoiceField, ToggleField {}
record TextField(String label, String placeholder, int maxLength, boolean multiline) implements Field {}
record NumberField(String label, int min, int max, int step, int initial) implements Field {}
record ChoiceField(String label, List<String> options, int initial) implements Field {}
record ToggleField(String label, boolean initial) implements Field {}
record InputScreen(String title, List<Field> fields, Consumer<List<Object>> onSubmit, Runnable onCancel) implements Screen {}  // String, Integer, Integer(index), Boolean
record TextScreen(String title, List<String> pages, Runnable back) implements Screen {}

interface Renderer { void show(Player player, Screen screen); }
final class Menus { Menus(Renderer chest, Renderer form, Predicate<UUID> isBedrock); void open(Player, Screen); }
```

- All strings in a `Screen` are already-translated plain text; screens are built by Task 12 from `Messages.plain`.
- `ChestRenderer`: ListScreen → chest sized to fit (rows of 9, max 45 buttons per page, bottom row = Previous · Back · Next); a disabled button uses `Material.GRAY_DYE` and clicking it sends the reason in chat; body text is sent to chat when the menu opens (so it is never tooltip-only). ConfirmScreen → 3 rows, yes at slot 11 (`LIME_CONCRETE`), no at slot 15 (`RED_CONCRETE`). InputScreen → fields asked one after another: TextField via `ChatPrompt`; NumberField via a chest with `−step`, value, `+step`, OK; ChoiceField via a list chest; ToggleField via a two-button chest. TextScreen → `player.openBook(Book.book(title, author, pages))`, then `back` is offered through a one-line chat hint plus `/civics` (a book cannot carry a button).
- `ChestHolder implements InventoryHolder` maps slot → `Runnable`. The click listener cancels **every** click in a Civics inventory and runs the slot action regardless of `ClickType`; drags are cancelled.
- `ChatPrompt`: `void ask(Player, TextField, Consumer<String> onText, Runnable onCancel)`; the next chat message from that player is consumed (not broadcast); `cancelWord` cancels; for `multiline`, messages accumulate until `doneWord`; over-length input is refused with the limit and re-asked; the prompt is dropped on quit. Handlers run on the main thread. [unverified] event class `io.papermc.paper.event.player.AsyncChatEvent`: confirm in the javadoc first.
- `FormRenderer`: ListScreen → `SimpleForm` (title, content = body, one button per `Button` in order, disabled ones labelled `"<label> (✖ <reason>)"` and answering with the reason, plus a final Back button when `back != null`). ConfirmScreen → `ModalForm`. InputScreen → one `CustomForm` (input / slider / dropdown / toggle in order); a text over `maxLength` re-opens the form with a `label` stating the limit. TextScreen → `SimpleForm` with pages joined by blank lines and one Back button. Closing a form runs `onCancel` / nothing. Every handler hops to the main thread with `Bukkit.getScheduler().runTask`.
- `FloodgateHook`: `static Predicate<UUID> detector()` returns `FloodgateApi.getInstance()::isFloodgatePlayer` when the `floodgate` plugin is enabled, else `u -> false`; `send(UUID, FormBuilder)`. It is the only class that imports Floodgate types.
- To keep `FormRenderer` testable without a server, it builds forms through `Form build(Screen)` (pure) and sends them through an injected `BiConsumer<UUID, Form>`.

- [ ] **Step 1: Failing tests.**

```java
// ChestRendererTest (MockBukkit)
@Test void buttonsAppearInOrderAndAnyClickTypeRunsTheAction() {
  List<String> hit = new ArrayList<>();
  chest.show(player, new ListScreen("T", "body", List.of(btn("One", hit), btn("Two", hit)), null));
  Inventory top = player.getOpenInventory().getTopInventory();
  assertEquals("One", plain(top.getItem(0))); assertEquals("Two", plain(top.getItem(1)));
  for (ClickType t : List.of(LEFT, RIGHT, SHIFT_LEFT, NUMBER_KEY)) click(player, 1, t);
  assertEquals(List.of("Two", "Two", "Two", "Two"), hit);
}
@Test void clicksNeverMoveItems() { /* click event is cancelled; player inventory unchanged */ }
@Test void disabledButtonExplainsInChat() { /* click -> action not run, message == reason */ }
@Test void sixtyButtonsPaginate() { /* page 1 has 45 + Next; Next shows remaining 15 + Previous */ }
@Test void bodyTextIsSentToChat() { assertEquals("body", player.nextMessage()); }
@Test void closingRunsNothing() {                                     // Review Focus 5
  chest.show(player, confirm(hit)); player.closeInventory(); assertTrue(hit.isEmpty());
}
// ChatPromptTest
@Test void nextMessageIsConsumedNotBroadcast() { ... }
@Test void cancelWordCancels() { ... }
@Test void multilineAccumulatesUntilDone() { /* "a","b","done" -> "a\nb" */ }
@Test void overLengthIsRefusedAndReasked() { ... }
@Test void quitDropsPrompt() { /* quit, rejoin, chat -> broadcast normally, onText never called */ }   // Review Focus 5
// FormRendererTest (no server)
@Test void simpleFormMirrorsButtonsThenBack() {
  SimpleForm f = (SimpleForm) forms.build(new ListScreen("T", "body", List.of(b("One"), b("Two")), () -> {}));
  assertEquals(List.of("One", "Two", "Back"), f.buttons().stream().map(ButtonComponent::text).toList());
  assertEquals("body", f.content());
}
@Test void customFormMirrorsFieldOrder() { /* Text, Number, Choice, Toggle -> Input, Slider, Dropdown, Toggle */ }
@Test void sameScreenSameOrderOnBothRenderers() { /* labels from chest slots == labels from form buttons */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass). If MockBukkit lacks an API the chest tests need, extract the slot layout into a pure `ChestLayout.of(ListScreen, page)` and test that instead; note it in the checkpoint.
- [ ] **Step 5:** Checkpoint.

### Task 12: Phase 1 screens

**Files:** Create `ui/screens/{MainMenu,CitizenshipScreens,ElectionScreens,LawScreens,GovernmentScreens,RecordScreens,InboxScreens,AdminScreens}.java`, and a `ui/screens/Ctx.java` record bundling the services, `Messages`, `Menus`, `PlayerDirectory`. Test: `ui/screens/ScreensTest.java`.

**Interfaces — Consumes:** every service above. **Produces:** `MainMenu.screen(Ctx, Player) : ListScreen` and one static factory per screen below; each action calls a service, sends the `Outcome` message, and re-opens the parent screen.

| Screen | Buttons, in order |
|---|---|
| Main | Citizenship · Elections · Law book · Government · Public record · Inbox (n) · Admin |
| Citizenship | Become a citizen *or* Leave citizenship (→ Confirm) · My status |
| Elections | Status · Stand (→ Input statement → Confirm) · Withdraw (→ Confirm) · Vote (→ candidate list *or* Yes/No → Confirm) · Results · Start recall petition (→ Confirm) · Sign recall petition (→ Confirm) |
| Law book | one button per law `#n title [pending]` → TextScreen |
| Government | Appoint Police (→ citizen picker → Confirm) · Appoint Judge (same) · Dismiss (→ holder picker → Confirm) · Enact law (→ Input title, text, max fine, max jail → Confirm) · Repeal law (→ law picker → Confirm) · Resign (→ Confirm) |
| Public record | Laws · Election results · Admin overrides (each → paged TextScreen) |
| Inbox | TextScreen of unread entries; opening marks them read |
| Admin | Set Town Hall (block looked at) · Set law lectern (block looked at) · Open first election (→ Confirm) · Flag alt (→ player picker → toggle → Confirm) · Pause / Resume (→ Confirm) |

Government is enabled only for the Leader, Admin only with `civics.admin`; others see the button disabled with a reason (same list for everyone, per spec). Player pickers list `PlayerDirectory` names; nobody types a name.

- [ ] **Step 1: Failing tests.**

```java
@Test void mainMenuOrderIsFixed() {
  assertEquals(List.of("Citizenship", "Elections", "Law book", "Government", "Public record", "Inbox (0)", "Admin"), labels(MainMenu.screen(ctx, player)));
}
@Test void governmentDisabledForNonLeaderWithReason() { /* enabled == false, disabledReason non-blank */ }
@Test void voteFlowEndsInConfirmAndCastsOnce() {
  /* open Vote -> click candidate -> ConfirmScreen shown; onYes -> hasVoted; onNo -> not voted */
}
@Test void votedPlayerSeesVoteDisabled() { ... }
@Test void standFlowPassesStatementThrough() { /* InputScreen.onSubmit(List.of("hello")) -> Confirm -> yes -> candidate with "hello" */ }
@Test void enactFlowCollectsFourFieldsInOrder() { /* TextField title(40), TextField text(1500, multiline), NumberField, NumberField */ }
@Test void everyIrreversibleActionPassesThroughConfirm() {
  /* for leave, vote, enact, repeal, resign, appoint, dismiss: the screen opened by the button chain is a ConfirmScreen before any service state changes */
}
@Test void inboxOpeningMarksRead() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass). Add every new label and message to `messages_en.yml`; `MessagesTest.everyKeyUsedInCodeExists` must stay green.
- [ ] **Step 5:** Checkpoint.

### Task 13: Commands

**Files:** Create `command/CivicsCommand.java`. Test: `command/CivicsCommandTest.java`.

**Interfaces — Produces:** `CivicsCommand.build(Ctx) : LiteralCommandNode<CommandSourceStack>`, registered in `CivicsPlugin.onEnable` through `LifecycleEvents.COMMANDS` with alias `civ`.

Tree (phase 1): `civics` → main menu; `help`; `status`; `citizen join|leave`; `election status|stand|withdraw|vote|results`; `election recall start|sign`; `laws`; `law <number:int>`; `gov appoint police|judge <player>`; `gov dismiss <player>`; `gov law enact`; `gov law repeal <number:int>`; `gov resign`; `records laws|elections|admin`; `inbox`; `admin set townhall|lectern`; `admin election open`; `admin alt <player> on|off`; `admin pause|resume`; `admin reload`.

Rules: a subcommand with a missing argument opens that action's picker screen (the Bedrock equivalent of suggestions, §1.2); a command that completes an irreversible action still opens its Confirm screen; `<player>` is `ArgumentTypes.player()`; `admin …` requires `civics.admin`; console senders get text output for read-only commands and `command.players-only` otherwise.

- [ ] **Step 1: Failing tests** (dispatch through a `CommandDispatcher` built from `build(ctx)` with a stub `CommandSourceStack`).

```java
@Test void bareCommandOpensMainMenu() { dispatch(player, "civics"); assertTrue(opened(player) instanceof ListScreen); }
@Test void missingArgumentOpensPicker() { dispatch(leader, "civics gov law repeal"); assertEquals("Repeal law", ((ListScreen) opened(leader)).title()); }
@Test void irreversibleCommandStillConfirms() { dispatch(leader, "civics gov law repeal 1"); assertTrue(opened(leader) instanceof ConfirmScreen); assertEquals(1, laws.active().size()); }
@Test void adminBranchNeedsPermission() { assertThrows(CommandSyntaxException.class, () -> dispatch(player, "civics admin pause")); }
@Test void treeContainsEveryLiteral() { /* walk node children; assert the set equals the tree above, so Bedrock sees them as enums */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 14: Platform wiring and live verification

**Files:** Create `core/admin/PauseService.java`, `platform/{BukkitOnlineView,Listeners,TownHall,LawLectern,Ticker}.java`; modify `CivicsPlugin.java`. Test: `core/admin/PauseServiceTest.java`, `platform/LawLecternTest.java`; create `docs/ADMIN.md`.

**Interfaces — Produces:**
- `PauseService(Database, Clock, Notifier)`: `Outcome pause(UUID admin)`, `Outcome resume(UUID admin)`, `boolean paused()`; both record `RecordType.ADMIN`. In phase 1 nothing is frozen yet (elections keep running, G33); the flag and its record exist so later phases only read it.
- `Ticker`: every 20 ticks calls `elections.processDue()` and `laws.processDue()`; once at enable too (startup resolution). Hourly: `notifier.purge(inboxRetention)`.
- `Listeners`: join → `directory.seen`, and if `unread > 0` a one-line hint to open `/civics inbox`; quit → `directory.seen`; right-click on the `TOWN_HALL` block → main menu (event cancelled).
- `LawLectern`: when `laws.version()` changes, writes a written book built from `LawBookPages` into the lectern at `LAW_LECTERN`; cancels taking the book. [unverified] `org.bukkit.event.player.PlayerTakeLecternBookEvent`: confirm before use. If the block is no longer a lectern, log once and skip.
- `CivicsPlugin.onEnable`: load settings and messages, open `plugins/Civics/civics.db`, migrate, construct services, `groupSync.reconcile(offices.holders())`, register listeners and the command, start `Ticker`. `onDisable`: close the database.

- [ ] **Step 1: Failing tests.**

```java
@Test void pauseAndResumeAreRecorded() { pause.pause(ADMIN); assertTrue(pause.paused()); pause.resume(ADMIN); assertEquals(2, notifier.records(RecordType.ADMIN, 10, 0).size()); }
@Test void doublePauseRefused() { ... }
@Test void lecternBookIsRewrittenOnlyWhenVersionChanges() { /* MockBukkit lectern block; enact -> book pages == LawBookPages.render(...); second tick -> same ItemStack instance untouched */ }
@Test void missingLecternIsSkippedWithoutError() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass); then `./gradlew build`.
- [ ] **Step 5: Live Java check.** `./gradlew runServer` with LuckPerms in `run/plugins`. Confirm in order: plugin enables with no errors; `/civics` opens the chest menu; become citizen; `/civics admin election open`; stand; set `nominations: 1m` and `voting: 1m` in `charter.yml`, `/civics admin reload`, vote, and watch the result announce; `/lp user <name> info` shows `civics_leader`; enact a law and read it on the lectern; stop the server during a voting window, start it after the deadline, and confirm the result appears at startup.
- [ ] **Step 6: Live Bedrock check** (needs Geyser + Floodgate in `run/plugins` and a Bedrock client; the user runs this one, on Windows/mobile and on PlayStation): every row of the design's §8.2 matrix that phase 1 covers, plus the "must be checked on a real Bedrock client" list items for forms and the lectern. Record results in `docs/ADMIN.md` under "Crossplay check, phase 1".
- [ ] **Step 7:** Write `docs/ADMIN.md`: install, the two config files, first-election bootstrap, Town Hall and lectern setup.
- [ ] **Step 8:** Checkpoint: phase 1 complete.

---

## Not in this plan

Phase 2 (currency, bank, treasury, taxes, Vault, activity tracker, AFK hook) and phase 3 (justice, jail, WorldGuard, locker) each get their own plan once phase 1 is playable. The AFK plugin's name and API are needed before phase 2 starts.
