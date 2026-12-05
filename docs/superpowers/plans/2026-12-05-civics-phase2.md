# Civics Phase 2 (currency, bank, treasury, taxes) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a diamond-backed currency, bank blocks, a treasury, taxes, salaries, grants, debt and a Vault provider to the phase 1 plugin, with money conservation proven by tests.

**Architecture:** A single `Ledger` owns every balance change and is the only code that can mint or burn. Bank actions go through a journaled `BankService` that talks to the player's inventory through a small `InventoryPort`, so crash behaviour is tested without a server. Taxes are a period state machine driven by the same `processDue()` pattern as elections.

**Tech Stack:** as phase 1, plus VaultUnlockedAPI `net.milkbowl.vault:VaultUnlockedAPI:2.20` from `https://repo.codemc.io/repository/creatorfromhell/` (compileOnly + testImplementation; plugin name `Vault`, soft dependency).

**Spec:** `docs/superpowers/specs/2026-12-05-civics-phase2-economy.md` (cited as E§n); overall design `docs/superpowers/specs/2026-12-05-civics-design.md`.

**Precondition:** phase 1 is built (master at `f487b08`) and its tests are green. This plan was reconciled against that code on 2026-12-05; see "Phase 1 as built" below.

**Server:** Purpur 26.3 (build 2661). Civics still compiles against `paper-api` only and must keep working on plain Paper and under MockBukkit.

## Phase 1 as built (what this plan relies on)

- Every service takes `Supplier<Settings>` (wired as `config::settings`) so `/civics admin reload` applies without a restart. **All phase 2 services do the same**; where a task below writes `Settings` in a constructor, read `Supplier<Settings>`.
- `Database`: `tx(SqlFn<T>)`, `run(SqlConsumer)`, `afterCommit(Runnable)`, `onAfterCommitError(Consumer<Throwable>)`. Chat messages and LuckPerms sync already run after commit. **Money rows go inside the transaction; messages go through `Notifier` (already deferred). Inventory changes are never put in `afterCommit`**: Task 7 orders them explicitly.
- `Migrations`: a `String[] V1` and `if (current < 1)`. V2 follows the same shape.
- `Settings` is one flat record (22 components) with `defaults()`; `SettingsLoader.load(ConfigurationSection config, ConfigurationSection charter)`; `CivicsConfig` owns `config.yml`, `charter.yml`, `messages_en.yml` and `groups()`.
- `Notifier { tell, announce, record }`, `StoredNotifier(Database, Clock, OnlineView, Supplier<Collection<UUID>>)`, `RecordType` already has `LEDGER`.
- `CitizenshipService`: `addBlocker(LeaveBlocker)`, `onLeave(Consumer<UUID>)`, `citizens()`, `eligible()`, `isCitizen`, `isAlt`.
- `OfficeService`: `leader()`, `police()`, `judge()`, `officeOf(UUID)`, `holders()`.
- `PauseService(Database, Clock, Notifier)`: `pause`, `resume`, `paused()`; `government.paused_at` holds the pause start.
- `PlayerDirectory`: `seen`, `name`, `lastSeen`, `findByName`, `names(List<String>)`, `all()`.
- `Locations` holds single named positions (`TOWN_HALL`, `LAW_LECTERN`); bank blocks are many, so they get their own table.
- UI: `Screen.{ListScreen, ConfirmScreen, InputScreen, TextScreen}`, `Field.NumberField(String label, int min, int max, int step, int initial)` (**int**, so amount entry is capped at `Integer.MAX_VALUE`), `Button.of` / `Button.disabled`, `Menus.open`.
- `Ctx` is a record `(Supplier<Settings> settings, Clock clock, citizenship, offices, elections, laws, pause, locations, directory, StoredNotifier notifier, Messages messages, Menus menus, Runnable reload)` with helpers `plain`, `tell`, `open`, `act(player, Supplier<Outcome>, Supplier<Screen>)`, `confirm(...)`, `isLeader`, `isAdmin`, `pages`.
- `Ticker(Plugin, Logger, List<Job>)` with `record Job(String name, int everySeconds, Runnable work)`; a failing job backs off instead of killing the others.
- `CivicsCommand.register(Plugin, Ctx)`.
- Docs: mkdocs-material (`mkdocs.yml` at the root, pages in `docs/`, `superpowers/` excluded, published to GitHub Pages by a workflow).
- Build: any skipped test fails the build.

## Global Constraints

- All phase 1 Global Constraints still apply (crossplay parity, single-click chest menus, UUIDs, UTC, messages file, Confirm on irreversible actions, no commits unless asked).
- Amounts are `long` whole units; percentages are `int` basis points (500 = 5.00%).
- Only `Ledger.mint` and `Ledger.burn` may reference `Ledger.WORLD`. Callers allowed: `BankService`, `AdminMoney`.
- No balance below zero, ever; enforced by a `CHECK(balance >= 0)` column constraint and by `Ledger`.
- Every multi-row money change is one `Database.tx`.
- Withdrawal never drops items; it is refused when the inventory cannot hold the diamonds.
- Defaults exactly as E§10: rate 10, bank reach 5 blocks, period 7d anchored `2026-01-05T00:00:00Z`, notice 24h, activity threshold 60 min, idle 5 min, flush 30 s, caps 20 / 500 bp / 1000 bp / 50, self-grant off, currency "Credit"/"Credits".
- New dependency use is limited to VaultUnlockedAPI, already on the approved list. **`purpur-api` is not added**: the one Purpur method used is looked up at runtime.
- No test may be skipped (the build fails on a skip): a test that needs Purpur uses a stand-in class, never `assumeTrue`.
- User-facing documentation is mkdocs-material pages under `docs/`, added to `nav` in `mkdocs.yml`; `mkdocs build --strict` must pass when mkdocs is installed.

## Review Focus

1. **Tax period closes between a crashed withdrawal and the player's next login:** the reserved money must still be there to finish or void. Test in Task 7.
2. **Amount typed as text on Bedrock** (`"12abc"`, `"-5"`, `"9999999999999"`, `" 20 "`, empty): refused with a message and re-asked, except surrounding spaces which are trimmed. Test in Task 11.
3. **Inventory changed between opening the menu and Confirm** (diamonds moved away, inventory filled): re-validated at Confirm, refused cleanly. Test in Task 7.
4. **Vault call from a non-server thread while the main thread is closing a period:** no deadlock, invariant holds. Test in Task 9.
5. **Rate or cap edited in config after money exists** (rate 10 → 5; Charter cap lowered below the current tax): stored rate wins; an over-cap current rate is clamped from the next period and announced. Test in Tasks 1 and 5.

---

## File Structure

```
src/main/java/dev/fosse/civics/
  core/money/Ledger.java            balances, transfers, mint/burn, audit
  core/money/MoneyType.java         movement types
  core/money/DebtService.java       debt records, repay, credit-with-debt-first
  core/money/PaymentService.java    player-to-player pay
  core/money/PublicLedger.java      what the public sees (aggregation rules)
  core/money/AdminMoney.java        admin mint/burn, rate change
  core/activity/AfkSource.java, IdleAfkSource.java, ActivityTracker.java
  core/tax/TaxRates.java, TaxService.java, PeriodCloser.java
  core/treasury/GrantService.java
  core/bank/InventoryPort.java, BankService.java, JournalEntry.java
  hook/vault/VaultEconomy.java, LegacyVaultEconomy.java, VaultHook.java
  core/activity/AfkSelection.java   which AFK source to use
  platform/PurpurAfkSource.java     Purpur's Player#isAfk, looked up at runtime (no purpur-api dependency)
  platform/BukkitInventoryPort.java, BankBlocks.java, IdleListener.java
  ui/screens/Money.java             bundle of money services carried by Ctx
docs/bank-and-money.md, taxes-and-treasury.md, crossplay-check-phase-2.md (+ mkdocs.yml nav)
  ui/screens/BankScreens.java, TreasuryScreens.java  (+ edits to MainMenu, GovernmentScreens, RecordScreens, AdminScreens)
  ui/chest/AmountPicker.java, ui/form (edit FormRenderer for large numbers)
storage/Migrations.java             add V2
```

---

### Task 0: Baseline

- [ ] **Step 1:** Confirm `git log -1` is `f487b08` or later and the working tree is clean apart from the two phase 2 documents. If phase 1 code changed after `f487b08`, re-read the classes listed in "Phase 1 as built" and correct this plan before Task 1.
- [ ] **Step 2:** Run `./gradlew test` with `JAVA_HOME=C:\Users\front\.jdks\openjdk-25.0.1`; expect `BUILD SUCCESSFUL`, no skips.

### Task 1: Schema V2 and settings

**Files:** Modify `storage/Migrations.java`, `core/Settings.java`, `platform/SettingsLoader.java`, `resources/config.yml`, `resources/charter.yml`. Test: extend `DatabaseTest`, `SettingsLoaderTest`.

**Interfaces — Produces:** `Settings` gains two components appended after `doneWord`: `boolean economyEnabled` (config `modules.economy`, default `true`) and `Economy economy`, with `record Economy(String currencySingular, String currencyPlural, long rate, int bankReach, Duration taxPeriod, Instant taxAnchor, Duration rateNotice, Duration activityThreshold, AfkMode afkSource, Duration idleAfter, Duration activityFlush, long maxFlatTax, int maxWealthBp, int maxBankFeeBp, long maxSalary, boolean leaderSelfGrant)` and `enum AfkMode { AUTO, PURPUR, INTERNAL }` (config `afk-source`, default `auto`). The five `max…`/`leaderSelfGrant` values live in `charter.yml`, the rest in `config.yml`. Update every existing `new Settings(...)` call site and `defaults()`.

Schema V2:

```sql
accounts(id TEXT PRIMARY KEY, balance INTEGER NOT NULL CHECK(balance >= 0));      -- uuid | TREASURY | ESCROW
ledger(id INTEGER PRIMARY KEY AUTOINCREMENT, tx TEXT, at INTEGER, from_id TEXT, to_id TEXT,
       amount INTEGER CHECK(amount > 0), type TEXT, actor TEXT, reason TEXT, period INTEGER);
debts(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, origin TEXT, origin_ref TEXT, remaining INTEGER CHECK(remaining >= 0), created_at INTEGER);
economy_meta(id INTEGER PRIMARY KEY CHECK(id=1), rate INTEGER, anchor_shift_ms INTEGER DEFAULT 0, last_closed_period INTEGER);
tax_rates(effective_period INTEGER PRIMARY KEY, flat INTEGER, wealth_bp INTEGER, fee_bp INTEGER,
          salary_leader INTEGER, salary_judge INTEGER, salary_police INTEGER, set_by TEXT, set_at INTEGER);
activity(uuid TEXT, period INTEGER, seconds INTEGER, PRIMARY KEY(uuid, period));
bank_blocks(world TEXT, x INTEGER, y INTEGER, z INTEGER, PRIMARY KEY(world, x, y, z));
journal(id INTEGER PRIMARY KEY AUTOINCREMENT, uuid TEXT, kind TEXT, diamonds INTEGER, units INTEGER, fee INTEGER,
        before_count INTEGER, state TEXT, at INTEGER);                           -- PENDING | DONE | VOID | DISPUTED
skipped_salaries(period INTEGER, uuid TEXT, office TEXT, amount INTEGER);
```

Seeds: `accounts` rows `TREASURY` and `ESCROW` at 0; `economy_meta(1, NULL, 0, NULL)`; `tax_rates(0, 0,0,0, 0,0,0, NULL, 0)`.

- [ ] **Step 1: Failing tests.**

```java
@Test void v2AddsMoneyTablesAndSeeds() {
  Database db = TestDb.fresh();
  assertEquals(2, db.tx(c -> count(c, "SELECT MAX(version) FROM schema_version")));
  assertEquals(2, db.tx(c -> count(c, "SELECT COUNT(*) FROM accounts")));
}
@Test void negativeBalanceIsRejectedByTheDatabaseItself() {
  assertThrows(IllegalStateException.class, () -> db.run(c -> exec(c, "UPDATE accounts SET balance = -1 WHERE id='TREASURY'")));
}
@Test void v1DatabaseUpgradesInPlaceKeepingData() { /* apply V1 only, insert a citizen, apply all -> citizen still there, version 2 */ }
@Test void economyDefaultsMatchSpec() {
  var e = SettingsLoader.load(empty, empty).economy();
  assertEquals(10, e.rate()); assertEquals(5, e.bankReach()); assertEquals(Duration.ofDays(7), e.taxPeriod());
  assertEquals(Instant.parse("2026-01-05T00:00:00Z"), e.taxAnchor()); assertEquals(Duration.ofMinutes(60), e.activityThreshold());
  assertEquals(20, e.maxFlatTax()); assertEquals(500, e.maxWealthBp()); assertEquals(1000, e.maxBankFeeBp());
  assertEquals(50, e.maxSalary()); assertFalse(e.leaderSelfGrant()); assertEquals("Credits", e.currencyPlural());
  assertEquals(AfkMode.AUTO, e.afkSource()); assertEquals(Duration.ofMinutes(5), e.idleAfter());
}
@Test void afkSourceParsesCaseInsensitivelyAndRejectsUnknown() { /* "Purpur" -> PURPUR; "essentials" -> IllegalArgumentException naming afk-source */ }
@Test void percentagesParseToBasisPoints() { /* "max-wealth-tax: 2.5" -> 250; "2.555" -> IllegalArgumentException naming the key */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 2: Ledger

**Files:** Create `core/money/{Ledger,MoneyType}.java`. Test: `core/money/LedgerTest.java`.

**Interfaces — Produces:**
- `enum MoneyType { DEPOSIT, WITHDRAW, BANK_FEE, PAYMENT, TAX_FLAT, TAX_WEALTH, DEBT_REPAY, SALARY, GRANT, VAULT_IN, VAULT_OUT, ADMIN_MINT, ADMIN_BURN, FINE, COMPENSATION }`
- `Ledger(Database, Clock)`; constants `TREASURY = "TREASURY"`, `ESCROW = "ESCROW"`, `WORLD = "WORLD"`; `static String account(UUID)`.
- `long balance(String account)` (0 for an unknown account)
- `boolean transfer(String from, String to, long amount, MoneyType type, UUID actor, String reason)`: false and no change if `amount <= 0`, `from.equals(to)`, either side is `WORLD`, or the balance is short.
- `void mint(String to, long amount, MoneyType type, UUID actor, String reason)`: type must be `DEPOSIT` or `ADMIN_MINT`, else `IllegalArgumentException`.
- `boolean burn(String from, long amount, MoneyType type, UUID actor, String reason)`: type must be `WITHDRAW` or `ADMIN_BURN`.
- `void setPeriod(long period)` (stamped on rows; set by `TaxService`).
- `record Audit(long balances, long minted, long burned) { boolean ok() }`; `Audit audit()`.
- `long rate()` / `void lockRate(long)` / `boolean anyBalance()` over `economy_meta`.
- Rows written inside one outer `db.tx` share one `tx` id (a UUID generated per outermost transaction).

- [ ] **Step 1: Failing tests.**

```java
@Test void transferMovesExactlyAndRecordsOneRow() {
  ledger.mint(acct(A), 100, DEPOSIT, A, "d"); assertTrue(ledger.transfer(acct(A), acct(B), 30, PAYMENT, A, "p"));
  assertEquals(70, ledger.balance(acct(A))); assertEquals(30, ledger.balance(acct(B))); assertEquals(2, rows());
  assertTrue(ledger.audit().ok());
}
@Test void shortBalanceFailsWholly() { assertFalse(ledger.transfer(acct(A), acct(B), 1, PAYMENT, A, "p")); assertEquals(0, rows()); }
@Test void zeroNegativeAndSelfRefused() { ... }
@Test void worldOnlyThroughMintAndBurn() {
  assertFalse(ledger.transfer(Ledger.WORLD, acct(A), 5, PAYMENT, A, "x"));
  assertThrows(IllegalArgumentException.class, () -> ledger.mint(acct(A), 5, SALARY, A, "x"));
  assertThrows(IllegalArgumentException.class, () -> ledger.burn(acct(A), 5, TAX_FLAT, A, "x"));
}
@Test void burnCannotExceedBalance() { ... }
@Test void auditCatchesTampering() { db.run(c -> exec(c, "UPDATE accounts SET balance = balance + 1 WHERE id='TREASURY'")); assertFalse(ledger.audit().ok()); }
@Test void failedOuterTransactionUndoesTransfers() { /* transfer inside db.run that throws -> balances unchanged, no rows */ }
@Test void rowsInOneOuterTxShareTxId() { ... }
@Test void rateLocksOnFirstUseAndIgnoresLaterConfig() {            // Review Focus 5
  ledger.lockRate(10); ledger.lockRate(5); assertEquals(10, ledger.rate());
}
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 3: Debt, credits and payments

**Files:** Create `core/money/{DebtService,PaymentService}.java`. Test: `core/money/DebtServiceTest.java`, `PaymentServiceTest.java`.

**Interfaces — Consumes:** `Ledger`, `PlayerDirectory`, `Notifier`, `CitizenshipService.addBlocker`.
**Produces:**
- `DebtService(Database, Clock, Ledger, Notifier)`: `void add(UUID, String origin, String originRef, long amount)`; `long owed(UUID)`; `Map<UUID, Long> debtors()`; `Outcome repay(UUID, long amount)` (capped at owed and at balance); `void cancel(String origin, String originRef)` (for phase 3 pardons); `boolean credit(String from, UUID to, long amount, MoneyType type, UUID actor, String reason)` and `void creditMint(UUID to, long amount, MoneyType type, UUID actor, String reason)`: perform the ledger movement, then in the same `tx` move `min(owed, amount)` to `TREASURY` as `DEBT_REPAY`, oldest debt first. Registers a `LeaveBlocker` (`money.debt-blocks-leaving`).
- **Every credit to a player anywhere in phases 2 and 3 goes through `credit` / `creditMint`, never `Ledger.transfer` directly.**
- `PaymentService(Ledger, DebtService, PlayerDirectory, Notifier)`: `Outcome pay(UUID from, UUID to, long amount)`; keys `money.paid`, `money.received`, `money.pay-self`, `money.pay-unknown`, `money.insufficient`, `money.bad-amount`.

- [ ] **Step 1: Failing tests.**

```java
@Test void creditRepaysOldestDebtFirst() {
  debts.add(A, "TAX_FLAT", "p1", 30); clock.advance(ofDays(7)); debts.add(A, "TAX_FLAT", "p2", 30);
  debts.creditMint(A, 40, DEPOSIT, A, "d");
  assertEquals(0, ledger.balance(acct(A))); assertEquals(40, ledger.balance(TREASURY)); assertEquals(20, debts.owed(A));
  assertEquals(0, remaining("p1")); assertEquals(20, remaining("p2")); assertTrue(ledger.audit().ok());
}
@Test void creditBeyondDebtLeavesTheRest() { /* owed 30, credit 100 -> balance 70, owed 0 */ }
@Test void voluntaryRepayIsCapped() { /* owed 30, balance 10, repay 50 -> pays 10 */ }
@Test void debtorCannotLeaveCitizenship() { assertEquals("money.debt-blocks-leaving", citizenship.leave(A).key()); }
@Test void payOfflineRecipientStoresInboxAndRepaysTheirDebt() { ... }
@Test void payRefusals() { /* self, unknown uuid, 0, more than balance: each key, no ledger rows */ }
@Test void payerNeverLearnsRecipientBalance() { /* Outcome args contain only amount and recipient name */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 4: Activity tracking and the Purpur AFK source

**Files:** Create `core/activity/{AfkSource,IdleAfkSource,ActivityTracker,AfkSelection}.java`, `platform/{IdleListener,PurpurAfkSource}.java`. Test: `core/activity/{ActivityTrackerTest,IdleAfkSourceTest,AfkSelectionTest}.java`, `platform/PurpurAfkSourceTest.java`.

**Interfaces — Produces:**
- `interface AfkSource { boolean isAfk(UUID player); String describe(); }`
- `IdleAfkSource(Clock, Supplier<Duration> idleAfter)`: `void touch(UUID)`, `void forget(UUID)`; AFK when the last touch is older than `idleAfter` (a player never touched counts as active from first sight). `describe()` = `"internal (<n> min)"`.
- `PurpurAfkSource`: `static Optional<MethodHandle> findIsAfk(Class<?> playerType)` (a public no-argument `isAfk` returning `boolean`, found with `MethodHandles.publicLookup().findVirtual`; empty on `NoSuchMethodException` / `IllegalAccessException`); constructor `PurpurAfkSource(MethodHandle isAfk, Function<UUID, ?> onlinePlayer, IntSupplier idleTimeoutMinutes)`; `isAfk` invokes the handle on the online player object, returns `true` for an offline player, and on any `Throwable` from the handle logs once and returns `false`. `describe()` = `"Purpur (idle timeout <n> min)"`. Wired with `org.bukkit.entity.Player.class`, `server::getPlayer`, `server::getIdleTimeout`.
  - **Before coding:** confirm in the paper-api javadoc that `Server#getIdleTimeout()` exists and returns minutes, and on the Purpur docs configuration page how the timeout is set and that Purpur marks AFK (rather than only kicking) when `kick-if-idle` is false. If `getIdleTimeout` does not exist, pass `() -> -1` (unknown) and treat unknown as "set". Record what was found in the task checkpoint.
- `AfkSelection.choose(AfkMode mode, Optional<AfkSource> purpur, int idleTimeoutMinutes, AfkSource internal, Consumer<String> log) : AfkSource`:

  | mode | Purpur present | timeout | result | log |
  |---|---|---|---|---|
  | AUTO | yes | ≠ 0 | Purpur | info: source in use |
  | AUTO | yes | 0 | internal | info: Purpur idle timeout is 0, using internal |
  | AUTO | no | any | internal | info |
  | PURPUR | yes | ≠ 0 | Purpur | info |
  | PURPUR | yes | 0 | Purpur | **warning**: nobody will ever be AFK until a timeout is set |
  | PURPUR | no | any | internal | **warning**: this server has no Purpur AFK |
  | INTERNAL | any | any | internal | info |

  The choice is made at enable and again on `/civics admin reload`.
- `ActivityTracker(Database, Clock, AfkSource, BooleanSupplier paused, LongSupplier currentPeriod)`: `void tick(Collection<UUID> online)` (adds one second each to non-AFK players unless paused); `long seconds(UUID, long period)`; `void flush()`; `void flush(UUID)`. Other counters (holding, sentence) are added in phase 3 through `void addListener(BiConsumer<UUID, Integer> onActiveSecond)`.
- `IdleListener`: calls `touch` on position or rotation change in `PlayerMoveEvent`, chat, command, interact, inventory click; `forget` on quit.

- [ ] **Step 1: Failing tests.**

```java
@Test void countsOnlyOnlineNonAfkUnpaused() {
  afk.set(B, true); tracker.tick(List.of(A, B)); paused = true; tracker.tick(List.of(A));
  assertEquals(1, tracker.seconds(A, 0)); assertEquals(0, tracker.seconds(B, 0));
}
@Test void secondsAreSplitByPeriod() { /* 3 ticks in period 0, period becomes 1, 2 ticks -> 3 and 2 */ }
@Test void flushPersistsAndAReloadedTrackerSeesIt() { ... }
@Test void unflushedSecondsAreLostOnCrashButFlushedAreNot() { /* 30 ticks, flush, 5 ticks, new tracker -> 30 */ }
@Test void idleAfterFiveMinutesAndBackOnTouch() { ... }
@Test void listenersGetOneCallPerActiveSecond() { ... }

// PurpurAfkSourceTest: no Purpur on the test classpath, so stand-in classes prove the lookup
public static class PurpurLike { public boolean afk; public boolean isAfk() { return afk; } }
public static class PaperLike {}
public static class WrongType { public String isAfk() { return "no"; } }
@Test void findsIsAfkOnAPurpurLikePlayer() { assertTrue(PurpurAfkSource.findIsAfk(PurpurLike.class).isPresent()); }
@Test void absentOnPaperLikeAndOnWrongReturnType() {
  assertTrue(PurpurAfkSource.findIsAfk(PaperLike.class).isEmpty()); assertTrue(PurpurAfkSource.findIsAfk(WrongType.class).isEmpty());
}
@Test void mockBukkitPlayerHasNoIsAfk() { assertTrue(PurpurAfkSource.findIsAfk(org.bukkit.entity.Player.class).isEmpty()); }
@Test void readsTheLiveValueEachCall() {
  PurpurLike p = new PurpurLike(); var src = new PurpurAfkSource(handle, id -> p, () -> 5);
  assertFalse(src.isAfk(A)); p.afk = true; assertTrue(src.isAfk(A));
}
@Test void offlinePlayerCountsAsAfk() { assertTrue(new PurpurAfkSource(handle, id -> null, () -> 5).isAfk(A)); }
@Test void throwingHandleMeansActiveAndLogsOnce() { ... }

// AfkSelectionTest: one test per row of the table above, asserting the returned source and the log level
@ParameterizedTest void selectionTable(AfkMode mode, boolean purpur, int timeout, String expectedSource, boolean warns) { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 5: Tax rates and periods

**Files:** Create `core/tax/{TaxRates,TaxService}.java`. Test: `core/tax/TaxServiceTest.java`.

**Interfaces — Consumes:** `OfficeService.leader`, `Notifier`, `Settings.economy()`, `economy_meta.anchor_shift_ms`.
**Produces:**
- `record TaxRates(long flat, int wealthBp, int feeBp, long salaryLeader, long salaryJudge, long salaryPolice)`; `long salary(Office)`.
- `TaxService(Database, Clock, Settings, OfficeService, Notifier)`: `long currentPeriod()`; `Instant periodStart(long)`; `Instant periodEnd(long)`; `TaxRates ratesFor(long period)` (row with the greatest `effective_period <= period`, then clamped to the Charter caps); `Optional<Pending> pending()` with `record Pending(TaxRates rates, long effectivePeriod, Instant effectiveAt)`; `Outcome set(UUID leader, TaxRates rates)`; `void shiftAnchor(Duration pausedFor)`.
- `set`: refuses non-Leader (`office.not-leader`), any value above its cap (`tax.over-cap`, args: field, cap) or negative; computes `effectivePeriod` = first period whose start is `>= now + rateNotice`; replaces any existing pending row; announces `tax.change-announced`; records nothing in the ledger.

- [ ] **Step 1: Failing tests.**

```java
@Test void periodMathIsUtcAndAnchored() {
  clock.set("2026-01-07T12:00:00Z"); assertEquals(0, tax.currentPeriod());
  assertEquals(Instant.parse("2026-01-12T00:00:00Z"), tax.periodEnd(0));
  clock.set("2026-03-30T00:00:00Z"); assertEquals(12, tax.currentPeriod());       // across a DST change, unaffected
}
@Test void changeMoreThan24hBeforeBoundaryAppliesNextPeriod() {
  clock.set("2026-01-10T23:00:00Z"); tax.set(L, rates(5)); assertEquals(1, tax.pending().get().effectivePeriod());
}
@Test void changeLessThan24hBeforeBoundarySkipsAPeriod() {
  clock.set("2026-01-11T01:00:00Z"); tax.set(L, rates(5)); assertEquals(2, tax.pending().get().effectivePeriod());
  assertEquals(0, tax.ratesFor(1).flat());
}
@Test void secondChangeReplacesPending() { ... }
@Test void capsEnforcedPerField() { /* flat 21 -> tax.over-cap; wealth 501 bp; fee 1001 bp; salary 51 */ }
@Test void loweredCharterCapClampsStoredRate() {                     // Review Focus 5
  /* stored flat 20, Settings maxFlatTax 10 -> ratesFor(n).flat() == 10 */
}
@Test void pauseShiftMovesBoundaries() { tax.shiftAnchor(ofHours(6)); assertEquals(Instant.parse("2026-01-12T06:00:00Z"), tax.periodEnd(0)); }
@Test void noLeaderNoChangeButRatesPersist() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 6: Closing a period, grants

**Files:** Create `core/tax/PeriodCloser.java`, `core/treasury/GrantService.java`. Test: `core/tax/PeriodCloserTest.java`, `core/treasury/GrantServiceTest.java`.

**Interfaces — Consumes:** `TaxService`, `Ledger`, `DebtService`, `ActivityTracker.seconds/flush`, `CitizenshipService.eligible`, `OfficeService.holders`, `PauseService.paused`, `Notifier`.
**Produces:**
- `PeriodCloser(...)`: `void processDue()`: while `last_closed_period + 1 < currentPeriod()` and not paused, close the next period in one `tx` following E§6.3 steps 1 to 6; sets `ledger.setPeriod`. Extension point for phase 3: `void addSalaryVeto(Predicate<UUID> inCustody)`.
- `GrantService(Ledger, DebtService, OfficeService, PlayerDirectory, Settings, Notifier)`: `Outcome grant(UUID leader, UUID to, long amount, String reason)`; keys `grant.done`, `grant.self-forbidden`, `grant.treasury-short`, `grant.reason-required`, `office.not-leader`.
- Message keys: `tax.collected` (inbox, args: flat, wealth, debt added), `tax.salary-paid`, `tax.salary-skipped`.

- [ ] **Step 1: Failing tests** (helper `active(uuid, minutes)` writes `activity`).

```java
@Test void flatThenWealthThenSalaryInOrder() {
  setRates(flat 10, wealth 1000bp, leaderSalary 15); fund(A, 110); active(A, 60); active(L, 60); fund(L, 0);
  closeNext();
  assertEquals(90, bal(A));                 // 110 - 10 = 100; 10% of 100 = 10
  assertEquals(15, bal(L)); assertEquals(5, bal(TREASURY)); assertTrue(ledger.audit().ok());
}
@Test void inactiveCitizenIsNotTaxed() { active(A, 59); closeNext(); assertEquals(110, bal(A)); assertEquals(0, debts.owed(A)); }
@Test void altAndNonCitizenAreNotTaxed() { ... }
@Test void flatShortfallBecomesDebtWealthNever() { fund(A, 4); closeNext(); assertEquals(0, bal(A)); assertEquals(6, debts.owed(A)); }
@Test void wealthTaxFloors() { /* balance 19 after flat, 1000bp -> 1 */ }
@Test void salarySkippedWhenTreasuryShortAndNeverOwed() {
  /* treasury 10, leader salary 15 -> skipped row, inbox tax.salary-skipped; next period with funds pays 15, not 30 */
}
@Test void salaryOrderLeaderJudgePolice() { /* treasury 20, salaries 15/15/15 -> leader paid, judge skipped, police skipped */ }
@Test void inactiveOfficeHolderGetsNoSalary() { ... }
@Test void salaryToDebtorRepaysDebtFirst() { ... }
@Test void severalMissedPeriodsCloseInOrderAndCollectNothing() { clock.advance(ofDays(28)); closer.processDue(); assertEquals(3, lastClosed()); assertEquals(0, bal(TREASURY)); }
@Test void closingIsIdempotent() { closer.processDue(); closer.processDue(); /* one set of rows */ }
@Test void pausedMeansNoClosing() { ... }
@Test void citizenWhoLeftBeforeCloseIsNotTaxed() { ... }
@Test void eachPayerGetsOneInboxEntry() { ... }

@Test void grantMovesTreasuryToPlayerWithReason() { ... }
@Test void leaderCannotGrantSelfByDefaultButCanWhenCharterAllows() { ... }
@Test void grantFailsWhollyWhenTreasuryShort() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 7: Bank service with crash recovery

**Files:** Create `core/bank/{InventoryPort,JournalEntry,BankService}.java`. Test: `core/bank/BankServiceTest.java`, `BankCrashTest.java`, helper `FakeInventory.java`.

**Interfaces — Consumes:** `Ledger`, `DebtService.creditMint`, `TaxService.ratesFor(currentPeriod()).feeBp()`, `Notifier`.
**Produces:**

```java
interface InventoryPort {
  int plainDiamonds();            // DIAMOND items with no item meta
  int roomForDiamonds();          // space in partial plain-diamond stacks + 64 per empty storage slot
  void removeDiamonds(int n);     // throws IllegalStateException if fewer present
  void addDiamonds(int n);        // throws IllegalStateException if no room
  void save();                    // persist the player's data now
}
record JournalEntry(long id, UUID player, String kind, int diamonds, long units, long fee, int beforeCount, String state, Instant at) {}
record Quote(int diamonds, long units, long fee, long total) {}
```

- `BankService(Database, Clock, Ledger, DebtService, TaxService, Notifier)`:
  - `Quote quoteWithdraw(int diamonds)`; `Outcome deposit(UUID, InventoryPort, int diamonds)`; `Outcome withdraw(UUID, InventoryPort, int diamonds)`
  - `void recover(UUID, InventoryPort)` (E§4.3 recovery, for every `PENDING` row of that player, oldest first)
  - `List<JournalEntry> disputed()`; `Outcome resolve(UUID admin, long journalId, boolean complete)` (records `RecordType.ADMIN`)
  - `boolean hasPending(UUID)`: deposit and withdraw are refused with `bank.recovery-pending` while true.
- Steps are exactly E§4.3. Fee = `units * feeBp / 10000` (integer division). First successful deposit calls `ledger.lockRate(settings.economy().rate())`.
- Keys: `bank.deposited`, `bank.withdrawn`, `bank.no-diamonds`, `bank.inventory-full`, `bank.insufficient`, `bank.bad-amount`, `bank.recovered-completed`, `bank.recovered-voided`, `bank.disputed`.
- `FakeInventory` implements the port with an int count, a capacity, a "saved" snapshot (`save()` copies live → saved; `crash()` copies saved → live), and `failAfter(int calls)` which throws a `SimulatedCrash` from the n-th port call onward.

- [ ] **Step 1: Failing tests.**

```java
@Test void depositTurnsDiamondsIntoUnitsAtRate() {
  inv.set(5); assertTrue(bank.deposit(A, inv, 3).ok());
  assertEquals(2, inv.plainDiamonds()); assertEquals(30, bal(A)); assertTrue(ledger.audit().ok());
}
@Test void withdrawChargesFeeOnTop() {
  fund(A, 100); setFeeBp(1000); assertEquals(new Quote(5, 50, 5, 55), bank.quoteWithdraw(5));
  assertTrue(bank.withdraw(A, inv, 5).ok());
  assertEquals(5, inv.plainDiamonds()); assertEquals(45, bal(A)); assertEquals(5, bal(TREASURY)); assertEquals(0, bal(ESCROW));
}
@Test void withdrawRefusedWhenInventoryFullAndNothingChanges() {
  fund(A, 100); inv.capacity(0); assertEquals("bank.inventory-full", bank.withdraw(A, inv, 1).key());
  assertEquals(100, bal(A)); assertEquals(0, journalRows());
}
@Test void withdrawRefusedWhenBalanceCoversAmountButNotFee() { ... }
@Test void depositMoreThanHeldRefused() { ... }                       // Review Focus 3: state re-read at call time
@Test void depositByDebtorRepaysDebt() { ... }
@Test void diamondBackingHolds() { /* random deposits/withdrawals: sum(DEPOSIT) - sum(WITHDRAW) == rate * (in - out) */ }

// BankCrashTest: for kind in {deposit, withdraw}, for n in 1..(port calls in a full run):
@ParameterizedTest void crashAtEveryPortCallThenRecoverIsAllOrNothing(String kind, int n) {
  /* arrange funds/diamonds; inv.failAfter(n); run op expecting SimulatedCrash; inv.crash();
     bank.recover(A, inv);
     assert ledger.audit().ok(); assert bal(ESCROW) == 0;
     assert (diamonds, balance) is either the exact before pair or the exact after pair */
}
@Test void taxCloseBetweenCrashAndRecoveryCannotBreakAWithdrawal() {  // Review Focus 1
  /* crash after diamonds saved; set wealth tax 100%; close period; recover -> completes: balance reduced only by tax on the non-escrowed part, ESCROW 0, audit ok */
}
@Test void unexpectedCountBecomesDisputedAndMovesNothing() { /* tamper saved count; recover -> DISPUTED, admins told, record written; resolve(void) returns escrow */ }
@Test void pendingRowBlocksNewBankActions() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 8: Admin money and the public ledger

**Files:** Create `core/money/{AdminMoney,PublicLedger}.java`. Test: `core/money/AdminMoneyTest.java`, `PublicLedgerTest.java`.

**Interfaces — Produces:**
- `AdminMoney(Ledger, DebtService, Notifier)`: `Outcome adjust(UUID admin, String account, long delta, String reason)` (positive → `ADMIN_MINT` via plain `ledger.mint`, never debt-first; negative → `ADMIN_BURN`, refused if above balance; reason required; records `RecordType.ADMIN`); `Outcome changeRate(UUID admin, long newRate)` (refused with `admin.rate-locked` while `ledger.anyBalance()`).
- `PublicLedger(Database, PlayerDirectory)`: `List<Line> lines(int limit, int offset)` newest first, `record Line(Instant at, String type, String who, long amount, String reason, boolean adminOverride)`. Rules per E§2.2: per-person rows for `TAX_FLAT, SALARY, GRANT, VAULT_IN, VAULT_OUT, ADMIN_MINT, ADMIN_BURN, FINE, COMPENSATION`; one aggregated row per (period, type) for `TAX_WEALTH, BANK_FEE, DEBT_REPAY` with `who = "<n> payers"`; `DEPOSIT, WITHDRAW, PAYMENT` never appear; skipped salaries appear with amount 0 and reason `skipped`.
- `long treasuryBalance()`.

- [ ] **Step 1: Failing tests.**

```java
@Test void mintAndBurnAreMarkedAndRecorded() { ... }
@Test void burnAboveBalanceRefused() { ... }
@Test void reasonRequired() { ... }
@Test void treasuryCanBeAdjusted() { ... }
@Test void rateChangeOnlyWhenAllBalancesZero() { ... }
@Test void privateMovementsNeverAppear() { /* deposit, withdraw, pay -> lines() empty */ }
@Test void wealthTaxFeesAndDebtRepaymentsAreAggregatedPerPeriod() {
  /* 3 payers of wealth tax in period 4 -> one Line, who "3 payers", amount = sum; no payer name anywhere in lines() */
}
@Test void flatTaxSalaryGrantArePerPerson() { ... }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 9: Vault providers

**Files:** Create `hook/vault/{VaultEconomy,LegacyVaultEconomy,VaultHook}.java`; modify `build.gradle.kts` (repository + dependency), `plugin.yml` (`softdepend` add `Vault`). Test: `hook/vault/VaultEconomyTest.java`.

**Interfaces — Consumes:** `Ledger`, `DebtService.credit`, `PlayerDirectory`, `Settings.economy()`.
**Produces:** `VaultEconomy implements net.milkbowl.vault2.economy.Economy`; `LegacyVaultEconomy implements net.milkbowl.vault.economy.Economy` delegating to it; `VaultHook.register(Plugin, VaultEconomy)` registering both with `ServicePriority.Highest` when the `Vault` plugin is enabled.

- [ ] **Step 0:** Open the 2.20 API jar from the Gradle cache and list the abstract methods of both interfaces; implement exactly those. (The agent report listed them from source; the jar is the authority.)
- Behaviour: `getName()` = `"Civics"`; `fractionalDigits` = 0; `format` = `"<n> Credit|Credits"`; `hasAccount` true for any UUID in `PlayerDirectory`; `createAccount` true; `deposit` = `debts.credit(TREASURY, uuid, n, VAULT_IN, null, pluginName)`; `withdraw` = `ledger.transfer(account, TREASURY, n, VAULT_OUT, null, pluginName)`; a `BigDecimal` with a non-zero fractional part, zero or negative → `FAILURE` with a message; shortfall on either side → `FAILURE`; shared-account and multi-currency methods → false / `NOT_IMPLEMENTED` / single default currency; world arguments ignored. Legacy name-based methods resolve with `PlayerDirectory.findByName`; zero or several matches → `FAILURE`.

- [ ] **Step 1: Failing tests.**

```java
@Test void depositComesFromTreasuryAndFailsWhenEmpty() {
  assertFalse(vault.deposit("Shop", A, bd(5)).transactionSuccess());
  adminFundTreasury(20); assertTrue(vault.deposit("Shop", A, bd(5)).transactionSuccess());
  assertEquals(15, bal(TREASURY)); assertEquals(5, bal(A)); assertTrue(ledger.audit().ok());
}
@Test void withdrawGoesToTreasury() { ... }
@Test void fractionalZeroAndNegativeRefused() { for (String s : List.of("1.5", "0", "-1")) assertFalse(vault.deposit("X", A, new BigDecimal(s)).transactionSuccess()); assertTrue(vault.deposit("X", A, new BigDecimal("2.00")).transactionSuccess()); }
@Test void legacyAndCurrentShareBalances() { ... }
@Test void legacyAmbiguousNameFails() { ... }
@Test void formatUsesSingularAndPlural() { assertEquals("1 Credit", vault.format("X", bd(1))); assertEquals("12 Credits", vault.format("X", bd(12))); }
@Test void concurrentVaultCallsDuringPeriodCloseKeepInvariant() {    // Review Focus 4
  /* 4 threads x 500 deposit/withdraw calls while main thread runs closer.processDue() in a loop; join within 10 s; audit ok; no negative balance */
}
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 10: Conservation property test

**Files:** Test only: `ConservationPropertyTest.java`.

- [ ] **Step 1:** Write a seeded test (seeds 1..50, 2,000 operations each) choosing uniformly among: deposit, withdraw, pay, repay, set rates (random within caps), advance clock by a random 0 to 3 days then `closer.processDue()`, grant, Vault deposit, Vault withdraw, admin adjust ±, citizen join/leave, mark active minutes, appoint/dismiss. After **every** operation assert `ledger.audit().ok()`, every balance `>= 0`, `bal(ESCROW) == 0`, every debt `>= 0`, and the diamond backing equation of E§2.3. On failure print the seed and the operation index.
- [ ] **Step 2:** Write `OnlyTwoMintsTest`: read every file under `src/main`, assert `Ledger.WORLD`, `.mint(`, `.burn(`, `creditMint(` occur only in `Ledger.java`, `DebtService.java`, `BankService.java`, `AdminMoney.java`.
- [ ] **Step 3:** Run `./gradlew test`; expect PASS. A failure here is a real bug in Tasks 2 to 9: fix it there, not in the test.
- [ ] **Step 4:** Checkpoint.

### Task 11: Amount entry, screens

**Files:** Create `ui/chest/AmountPicker.java`, `ui/AmountParser.java`, `ui/screens/{BankScreens,TreasuryScreens,Money}.java`; modify `ui/screens/Ctx.java`, `ui/form/FormRenderer.java`, `ui/chest/ChestRenderer.java`, `ui/screens/{MainMenu,GovernmentScreens,RecordScreens,AdminScreens}.java`, `messages_en.yml`. Test: `ui/AmountEntryTest.java`, extend `ScreensTest`.

**Interfaces — Produces:**
- `record Money(Ledger ledger, DebtService debts, PaymentService payments, BankService bank, TaxService tax, GrantService grants, AdminMoney admin, PublicLedger publicLedger, Predicate<Player> nearBank, Function<Player, InventoryPort> inventory)`. `Ctx` gains one component, `Money money`, appended after `reload`; it is `null` when `economyEnabled` is false, and every phase 2 button, screen and command checks `ctx.money() != null` first. (One nullable bundle keeps the phase 1 `Ctx` call sites to a single added argument.)
- Amount fields stay `NumberField` (int). A field's `max` is `(int) Math.min(Integer.MAX_VALUE, realMax)`.
- `NumberField` rendering rule: if `(max - min) / step <= 100` keep phase 1 behaviour (slider / −+ chest). Otherwise Bedrock gets a text input parsed by `AmountParser.parse(String, long min, long max) : OptionalLong` (trim; digits only; within range), re-opening the form with an error label on failure; Java gets `AmountPicker`: one chest with −100 · −10 · −1 · value · +1 · +10 · +100 · OK · All (when the field has a `max` meaning "everything") · Cancel, clamped to the range, single clicks only.
- Screens and button order exactly as E§9. Deposit and Withdraw are disabled with `bank.go-to-bank` unless `BankBlocks.near(player)`; all bank buttons are disabled with `bank.recovery-pending` while `bank.hasPending`.
- Withdraw Confirm body shows diamonds, units, fee and total from `quoteWithdraw`.

- [ ] **Step 1: Failing tests.**

```java
@Test void parserAcceptsOnlyCleanWholeNumbersInRange() {             // Review Focus 2
  assertEquals(OptionalLong.of(20), AmountParser.parse(" 20 ", 1, 100));
  for (String s : List.of("", "12abc", "-5", "0", "101", "9999999999999999999", "1.5", "１２"))
    assertTrue(AmountParser.parse(s, 1, 100).isEmpty(), s);
}
@Test void largeRangeUsesTextOnBedrockAndPickerOnJava() { ... }
@Test void pickerClampsAndAllJumpsToMax() { ... }
@Test void mainMenuOrderWithEconomy() { assertEquals(List.of("Citizenship", "Elections", "Law book", "Bank & money", "Government", "Public record", "Inbox (0)", "Admin"), labels(main)); }
@Test void mainMenuWithoutEconomyModuleIsPhase1Order() { ... }
@Test void depositDisabledAwayFromBankWithReason() { ... }
@Test void withdrawConfirmShowsFeeAndTotal() { ... }
@Test void taxScreenFieldsAreCappedByCharter() { /* NumberField max == maxFlatTax etc. */ }
@Test void inventoryChangedBeforeConfirmIsRefused() {                 // Review Focus 3
  /* open deposit 5, remove diamonds from inventory, onYes -> bank.no-diamonds, balance unchanged */
}
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass).
- [ ] **Step 5:** Checkpoint.

### Task 12: Bukkit bank, commands, wiring, docs

**Files:** Create `platform/{BukkitInventoryPort,BankBlocks}.java`, `docs/bank-and-money.md`, `docs/taxes-and-treasury.md`, `docs/crossplay-check-phase-2.md`; modify `platform/Listeners.java`, `command/CivicsCommand.java`, `core/admin/PauseService.java`, `CivicsPlugin.java`, `src/main/resources/plugin.yml`, `mkdocs.yml`, `docs/{index,install,configuration,commands}.md`. Test: `platform/BukkitInventoryPortTest.java`, `platform/BankBlocksTest.java`, extend `CivicsCommandTest`, `PauseServiceTest`.

**Interfaces — Produces:**
- `BukkitInventoryPort(Player)`: plain diamond = `type == DIAMOND && !item.hasItemMeta()`; storage slots only (not armour, not offhand); `save()` = `player.saveData()` [unverified: confirm it exists and is synchronous before relying on it].
- `BankBlocks(Database)`: `add(Block)`, `remove(Block)`, `boolean isBank(Block)`, `boolean near(Player)` (same world, within `bankReach` blocks of any bank block). Right-click on a bank block opens the bank screen; breaking one removes it.
- `Listeners`: on join, after `directory.seen`, call `bank.recover(uuid, port)` before anything else; tell the player the outcome.
- `CivicsPlugin` adds `Ticker.Job`s to the existing list: `new Job("activity", 1, () -> activity.tick(onlineIds))`, `new Job("activity flush", 30, activity::flush)`, `new Job("tax close", 1, closer::processDue)`; quit → `activity.flush(uuid)`; `onDisable` → `activity.flush()` before the database closes. At enable: `ledger.audit()`, and on mismatch log, record and warn admins at login.
- AFK wiring at enable and on reload: `AfkSelection.choose(settings.economy().afkSource(), PurpurAfkSource.findIsAfk(Player.class).map(h -> new PurpurAfkSource(h, server::getPlayer, server::getIdleTimeout)), server.getIdleTimeout(), idleSource, log)`; `ActivityTracker` reads the chosen source through a `Supplier<AfkSource>` so a reload can swap it. `IdleListener` is registered always (cheap), so switching to internal needs no restart.
- `PauseService` gains `void onResume(Consumer<Duration> pausedFor)`; `resume` computes `now - paused_at` and calls the listeners inside its transaction. `CivicsPlugin` registers `tax::shiftAnchor`. (`PauseService` does not depend on `TaxService`.)
- `plugin.yml`: `softdepend: [floodgate, Vault]`.
- Commands per E§9; `pay <player> <amount>` uses `ArgumentTypes.player()` for online targets and falls back to the offline picker screen when the argument is missing. With the economy module off, the money literals are not registered at all.

- [ ] **Step 1: Failing tests.**

```java
@Test void renamedDiamondsAreNotCounted() { /* 3 plain + 2 named -> plainDiamonds() == 3; removeDiamonds(3) leaves the named ones */ }
@Test void roomCountsPartialStacksAndEmptySlots() { /* one stack of 60 plain + 1 empty slot, rest full -> 68 */ }
@Test void armourAndOffhandSlotsAreNeverUsed() { ... }
@Test void addThenRemoveRoundTripsExactly() { ... }
@Test void nearIsPerWorldAndWithinReach() { ... }
@Test void brokenBankBlockStopsBeingABank() { ... }
@Test void resumeTellsListenersThePausedDuration() { /* pause, advance 6 h, resume -> listener got Duration.ofHours(6) */ }
@Test void bankCommandsAwayFromBankAreRefused() { ... }
@Test void moneyCommandsAbsentWhenEconomyModuleOff() { /* tree has no "balance", "pay", "deposit" literals */ }
```

- [ ] **Step 2–4:** Run (fail), implement, run (pass); `./gradlew build`.
- [ ] **Step 5: Docs (mkdocs-material).** New pages: `bank-and-money.md` (bank blocks, deposit/withdraw, fee, pay, debt, what a recovery or disputed bank action means and how an admin settles it), `taxes-and-treasury.md` (periods, the three taxes, salaries, grants, notice rule, Charter caps, the audit warning, **AFK: the `afk-source` setting, the Purpur idle timeout and `kick-if-idle`, as confirmed in Task 4**), `crossplay-check-phase-2.md` (the E§12 manual list as a task list). Update `configuration.md` (every new key), `commands.md`, `install.md` (VaultUnlocked optional; runs on Purpur and Paper), `index.md` and `mkdocs.yml` `site_description` (say "Paper or Purpur"), and add the three pages to `nav`. Run `mkdocs build --strict` if mkdocs is installed; otherwise say it was not run.
- [ ] **Step 6: Live check on the real Purpur server** (user, or the implementer if given a test server; `runServer` starts plain Paper and cannot exercise Purpur AFK): the startup log names the AFK source and timeout; stand idle past the timeout and confirm active minutes stop, then resume; set a bank; deposit; withdraw with a full inventory (refused); withdraw with a fee; pay an offline player; set a tax with a 2-minute test period and watch it collect; kill the server process right after confirming a withdrawal, restart, log in, and confirm the recovery message and matching balance.
- [ ] **Step 7: Live Bedrock check** (user; Windows/mobile and PlayStation): the list in `crossplay-check-phase-2.md`.
- [ ] **Step 8:** Checkpoint: phase 2 complete.

---

## Not in this plan

Fines, compensation, custody-based salary veto and the prisoner bank ban arrive with phase 3; the hooks they need (`MoneyType.FINE/COMPENSATION`, `DebtService.cancel`, `PeriodCloser.addSalaryVeto`) are created here and unused.
