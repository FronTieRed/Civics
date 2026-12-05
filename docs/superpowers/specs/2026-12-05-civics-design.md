# Civics — implementation plan

## Context

Civics is a new Paper plugin adding an optional, player-run government to a ~10-friend crossplay survival server (Paper 26.3, Java 25, Geyser + Floodgate, mostly PlayStation). It covers citizenship, elections, laws, a diamond-backed currency with taxes and a treasury, and a police → judge → jail system. The working directory holds only an IntelliJ scaffold (`.idea/`, `Civics.iml`), no code and no commits, so this is a greenfield plan. Nothing is built until this plan is approved.

Everything below marked **[unverified]** could not be confirmed against current documentation in this session. Everything else in §3 was checked on 2026-12-05 against the official docs, repositories or Maven metadata.

---

## 1. Gaps, contradictions and questions

### 1.1 Already decided by you (2026-12-05)

| Topic | Decision |
|---|---|
| Jail after holding release | A case that began with an arrest keeps "jail" as a possible verdict after automatic release. Pure citations stay fine-only. (Changes spec §7.) |
| Prisoner offline for weeks | Unserved sentence lapses after a Charter real-time limit (default 14 real days from verdict), logged publicly. (Adds to spec §8.) |
| Bank fee | Everyone pays it, citizens and non-citizens. It is a service charge, not a tax. |
| AFK source | The other plugin already has an API. **Still needed from you:** plugin name (as in its `plugin.yml`), the class and method that answers "is this UUID AFK?", and how to get the jar for compiling. Until then the adapter is **[unverified]**. |

### 1.2 Bedrock items that cannot be done as written (need your approval)

1. **Dynamic command suggestions.** Geyser sends Bedrock only the static command tree. Custom suggestion providers (law numbers, case IDs, offline names) never run for Bedrock; Geyser lists this as unfixable. Nearest equivalent: subcommand names appear as Bedrock enums, online-player arguments use `ArgumentTypes.player()` (Bedrock's native target picker), and **any command run with missing arguments opens the matching picker menu** on both editions.
2. **Virtual books.** Geyser opens `Player#openBook` from the item in the player's main hand, so a virtual book is unreliable on Bedrock. Long read-only text (law text, case file, ledger) is shown as a book on Java and as a form with the same text on Bedrock. The physical law book on the Town Hall lectern works for both.
3. **Offhand restore.** Bedrock natively allows only some items in the offhand. What the client shows for other items is [unverified]. Plan: restore to the offhand on both editions and test on a real client; if it misbehaves, Bedrock restore puts that one item in the main inventory (or the locker, §4.3) and tells the player.

### 1.3 Gaps with my proposed resolution (confirm or correct)

**Elections**
- G1. Term length runs from taking office. Nomination and voting windows come on top; the incumbent stays in office until the result (cycle ≈ 19 days).
- G2. Required turnout = min(configured 3, number of eligible voters). After the single extension (new default 24 h) the result stands if at least one vote was cast; zero votes is treated as "no candidates".
- G3. Confirmation vote: "No" majority or a tie means no winner; handled like "no candidates".
- G4. Runoff is between the tied leaders only, same voter roll. A runoff tie is settled by `SecureRandom`, logged in the public record.
- G5. Recall: threshold = ceil(40% of eligible citizens), minimum 1; alts and the Leader do not count or sign. Petition signatures are public (a petition is not a ballot); the recall vote itself is secret. A failed recall blocks new petitions for 7 days (new default).
- G6. Vacancy mid-term (resignation, recall, absence, leaving citizenship): nominations open at once. Meanwhile laws stay in force, taxes and salaries continue at current rates, arrests and cases continue; nobody can enact, repeal, appoint, grant or pardon.
- G7. A candidate cannot leave citizenship until the result; they may withdraw during nominations only. A candidate arrested mid-election stays on the ballot and, if elected, takes office with powers suspended.
- G8. Running totals are hidden until voting closes.

**Offices**
- G9. A Leader elected while Police or Judge vacates the old office automatically. An office holder who leaves citizenship is removed from office (confirmation warns them).
- G10. An inactive Judge is not dismissed; the fallback chain is evaluated per case each time someone tries to rule.
- G11. Office powers are checked against Civics state, never LuckPerms permissions. Groups carry the prefix only.

**Money**
- G12. **Private balances vs public ledger.** A public line "wealth tax, Alice, 34" reveals Alice's balance, and a bank-fee line reveals her withdrawal. Proposal: wealth tax and bank fees are published as one aggregated line per period (payer count + total); each payer sees their own line in their inbox. Flat tax, fines, salaries, grants, compensation and admin adjustments are published per person.
- G13. Vault withdrawals by other plugins go to the treasury (mirror of "deposits come from the treasury"); otherwise they would burn money.
- G14. Vault amounts with a fractional part are rejected (whole units only). Vault bank/shared accounts report "not implemented".
- G15. Bank fee = floor(rate × units withdrawn), charged on top; withdrawal needs balance ≥ amount + fee. Withdrawals are multiples of the diamond rate.
- G16. Period-end order: flat tax, then wealth tax on what remains (floor), then salaries.
- G17. Salaries are paid at period end to holders in office, not in custody, who met the activity threshold. Each salary is all-or-nothing; skipped ones are logged, never owed later.
- G18. "Later income" that repays debt = every credit to the player (deposit, payment received, salary, grant, compensation, Vault deposit). A player can also repay voluntarily.
- G19. Compensation is set by the Judge up to a Charter maximum (new default 50). If the treasury is short it pays what it has; the rest is skipped and logged.
- G20. The Leader cannot grant treasury money to themself (Charter switch, default off).
- G21. Only diamond items are accepted, not diamond blocks.
- G22. Wealth tax can be dodged by withdrawing before period end. Inherent to a diamond-backed currency; the bank fee is the counterweight. No plugin rule.

**Justice**
- G23. Holding uses the same custody mechanics as jail (inventory stored, Prisoner group, confinement); otherwise a detainee pearls out.
- G24. Caps per case: fine ≤ min(sum of cited laws' max fines, Charter max); jail ≤ min(sum of cited laws' max jail, Charter max).
- G25. The officer records when the act happened (presets: just now / within the hour / pick date and hour). The charge is refused if that is before the law's effective time.
- G26. "Same act" is mechanical: after a verdict, a new charge against the same person under the same law with an act time at or before the earlier case's filing time is refused.
- G27. A law repealed during an open case drops that charge; a case with no charges left closes as "dismissed" (public).
- G28. The arrest cooldown counts the target's active minutes.
- G29. The defendant statement is written once and is final.
- G30. Pardon is only possible after a verdict. It ends the remaining sentence and cancels unpaid debt from that case's fine; fines already paid are not refunded.
- G31. XP, ender chest and potion effects are not touched by jailing. Items picked up while jailed are kept: on release they go to free slots, else to the locker.
- G32. Prisoners keep inventory on death (nothing drops), so no jail-acquired item is lost.
- G33. **Pause.** Tax periods, holding timers, sentence timers and the sentence-expiry clock freeze; elections keep running. People in custody stay there; the admin is shown who is held and can force-release.
- G34. Cells are points inside the jail region. If all cells are taken, cells are shared.

**Interaction**
- G35. **Hover.** In a Java chest menu an item's name is itself a tooltip. Reading "never depend on hover tooltips" as: the item name is the button label, nothing exists only in lore, each option has a distinct icon, and every click answers in chat. If you meant stricter, say so.
- G36. Java long text uses a multi-message chat prompt ("done" / "cancel" words). As a convenience, "use the book I'm holding" reads the player's own book and quill. Civics never gives or takes a book, so no item can be duplicated or lost.
- G37. The law book is a separate admin-designated lectern at the Town Hall; the book cannot be taken. Beyond 100 pages it ends with "continued in /civics laws".
- G38. Times are stored in UTC and shown in a configurable display zone (default UTC). Tax periods are anchored in UTC, so daylight saving only changes what is displayed.

---

## 2. Default values (all configurable; ★ = Charter limit, owner only)

| Area | Setting | Default |
|---|---|---|
| Citizenship | Rejoin cooldown | 7 days |
| Offices | Leader title | "President" |
| | Max Police ★ | 2 |
| | Judges | 1 |
| | Judge inactive after | 48 real hours |
| | Leader absent → vacated | 10 real days |
| Elections | Term ★ | 14 days |
| | Nominations ★ | 48 h |
| | Voting ★ | 72 h |
| | Runoff ★ | 24 h |
| | Turnout extension (new) ★ | 24 h, once |
| | Minimum turnout | 3 voters |
| | Reopen after no candidates | 7 days |
| | Recall threshold | 40% |
| | Recall cooldown after failure (new) | 7 days |
| | Statement length | 200 characters |
| Laws | Notice period | 24 h |
| | Title / text length | 40 / 1,500 characters |
| Currency | Name | "Credit" / "Credits" |
| | Rate | 1 diamond = 10 units |
| Taxes | Period | weekly, starts Monday 00:00 UTC |
| | Flat tax / wealth tax / bank fee | 0 / 0% / 0% |
| | Max flat tax ★ | 20 per period |
| | Max wealth tax ★ | 5% |
| | Max bank fee ★ | 10% |
| | Rate-change notice | 24 h, then next period |
| | Activity threshold | 60 active minutes per period |
| | Max salary per office ★ | 50 per period |
| | Leader self-grant ★ | off |
| Justice | Arrest range | 5 blocks |
| | Holding limit | 20 active minutes or 24 real hours |
| | Max fine ★ | 200 |
| | Max sentence ★ | 60 active minutes |
| | Sentence expiry (new) ★ | 14 real days |
| | Max compensation (new) ★ | 50 |
| | Re-arrest cooldown | 60 active minutes |
| | Reason / statement / ruling length | 120 / 500 / 300 characters |
| Jail | Fallback confinement radius (jail broken) | 8 blocks |
| | Jail re-validation | every 60 s and at each arrest |
| Activity | Internal idle fallback | 5 minutes without input |
| | Timer persistence | every 30 s and on quit |
| Misc | Inbox retention | 30 days after read |
| | Display time zone | UTC |
| | Chat prompt words | "cancel", "done" |

The Charter money caps (20, 5%, 10%, 200, 50, 50) are my placeholders: the spec names the limits but gives no numbers.

---

## 3. Architecture, storage, dependencies

### 3.1 Dependencies (verified versions)

| Dependency | Coordinate / version | Repository | Use |
|---|---|---|---|
| Paper API | `io.papermc.paper:paper-api:26.3.build.273-stable` | repo.papermc.io/repository/maven-public | compileOnly |
| Floodgate API | `org.geysermc.floodgate:api:2.2.5-SNAPSHOT` (brings Cumulus 1.1.2) | repo.opencollab.dev/main | compileOnly, soft |
| LuckPerms API | `net.luckperms:api:5.5` | Maven Central | compileOnly, required |
| WorldGuard | `com.sk89q.worldguard:worldguard-bukkit:7.0.21` | maven.enginehub.org/repo | compileOnly, soft (phase 3) |
| WorldEdit | `com.sk89q.worldedit:worldedit-bukkit:7.4.6` | maven.enginehub.org/repo | compileOnly, soft (phase 3) |
| VaultUnlocked API | `net.milkbowl.vault:VaultUnlockedAPI:2.20` | repo.codemc.io/repository/creatorfromhell | compileOnly, soft (phase 2) |
| SQLite JDBC | bundled with Paper (`sqlite-jdbc 3.49.1.0`) | — | runtime; `testImplementation` for tests |
| MockBukkit | `org.mockbukkit.mockbukkit:mockbukkit-v26.3:4.130.1` (JUnit 6.1.3) | Maven Central | tests |
| AFK plugin | your own jar | local | compileOnly, soft **[unverified]** |

Build: Gradle 9.9.3 (Kotlin DSL), Java toolchain 25, `xyz.jpenilla.run-paper` 3.1.0 for a local test server. No shading, so no shadow plugin. No paperweight (API only). Nothing is added beyond the dependencies you listed; MockBukkit and run-paper are build-time only.

Descriptor: plain `plugin.yml` (`api-version: '26.3'`), not `paper-plugin.yml`, which Paper still labels experimental. `depend: [LuckPerms]`, `softdepend: [floodgate, Vault, WorldGuard, WorldEdit, <AFK plugin>]`. Commands are registered through Brigadier (`LifecycleEvents.COMMANDS`), which works from `plugin.yml`.

### 3.2 Layout (single Gradle module, base package to confirm)

```
core/        pure Java, no Bukkit imports: domain rules, state machines, ledger, clock
storage/     SQLite schema, migrations, repositories
ui/          menu model + two renderers (chest, Cumulus form) + text input
command/     Brigadier tree
platform/    Bukkit listeners, scheduler, bank/Town Hall blocks, lectern book
hook/        luckperms/, floodgate/, worldguard/, vault/, afk/  (one class loaded per present plugin)
resources/   plugin.yml, config.yml, charter.yml, messages_en.yml
```

Why this shape:
- `core` has no server types, so every state machine and the ledger are tested with plain JUnit and a fake clock. This is what makes "money conservation" and "deadline during downtime" testable at all.
- Each `hook` keeps another plugin's classes behind one interface, so a missing soft dependency never causes a class-loading error.
- Modules `citizenship`, `economy`, `justice` have config switches. Phase 1 ships with the later two absent; a later phase adds tables and menu entries.

### 3.3 Storage: SQLite, one file, in the plugin folder

- Money needs atomic multi-row transactions (payer, payee, ledger line, debt). Flat files cannot give that; SQLite can, and Paper already ships the driver.
- `journal_mode=WAL`, `synchronous=FULL`: a committed transaction survives a crash or power cut.
- One connection behind one lock. State changes run on the main thread; a rare commit costs a few milliseconds, acceptable for 10 players and far simpler than async money. Vault calls arriving from other threads take the same lock.
- MySQL is pointless for one server. Versioned migrations (`schema_version` table).
- Item stacks are stored with `ItemStack.serializeItemsAsBytes`, which upgrades data on load after a Minecraft update.

Main tables: `players` (UUID, last name, first/last seen), `citizens` (+ history, alt flag), `offices`, `elections`, `candidates`, `votes_cast`, `tallies`, `petitions`, `laws`, `accounts`, `ledger`, `debts`, `tax_settings`, `tax_periods`, `cases`, `charges`, `custody`, `stored_inventories`, `locker`, `journal`, `inbox`, `records`, `activity`, `locations`.

Ballot secrecy: casting a vote writes "voter X has voted" and increments a per-candidate counter in the same transaction. No row links a voter to a choice.

### 3.4 Money model

- Amounts are `long` whole units. Accounts: one per player, `TREASURY`, and `WORLD` (the diamond side).
- Every movement is one transaction of balanced ledger lines. Debt is a separate liability record, not money.
- **Invariant:** sum(player balances) + treasury = rate × (diamonds deposited − diamonds withdrawn) + net admin adjustments.
- **Mint points (2):** bank deposit; admin adjustment up. **Burn points (2):** bank withdrawal; admin adjustment down. Nothing else touches `WORLD`.
- Vault: Civics registers both `net.milkbowl.vault2.economy.Economy` and the legacy `net.milkbowl.vault.economy.Economy` (VaultUnlocked does not bridge them). Deposit = treasury → player, fails if the treasury is short. Withdraw = player → treasury.

### 3.5 Crash safety between the database and the world

The database and the player's inventory file are saved separately, so each bank or jail action is journaled:

1. Commit a journal row: action, amount, and the player's diamond count (or inventory hash) before.
2. Change the inventory in the same tick, then `player.saveData()`.
3. Commit the money or storage change and mark the journal row done.

At startup and at login, an unfinished row is settled by looking at the saved inventory: if it still matches "before", the action is voided; if it matches "after", the action is completed. Either way nothing is duplicated or lost. A disconnect mid-menu changes nothing, because no state changes before the final confirm, and the confirm runs in one tick.

### 3.6 Activity

One task per second adds a second to each online, non-AFK player's counters (tax-period activity, holding, sentence, re-arrest cooldown), unless paused. AFK state comes from the other plugin through `hook/afk`; if absent, an internal idle check is used. Counters persist every 30 s and on quit, so a crash costs a prisoner at most 30 s of served time.

Needed from the AFK plugin: one main-thread-safe call, "is UUID AFK now?". Nothing else.

### 3.7 Other integration notes

- **LuckPerms:** groups `civics_leader`, `civics_police`, `civics_judge`, `civics_prisoner` are created if missing (prefix + weight from config; Prisoner weighs most, so its prefix shows). Civics adds and removes only `InheritanceNode`s for these groups via `modifyUser`, which also works offline. LuckPerms events arrive off the main thread; Civics hops back. At startup, membership is reconciled to Civics state.
- **Floodgate:** forms are sent through the Floodgate API, whose response handlers run on the main thread on Paper (Civics still hops defensively). Linked accounts join with the Java UUID, so "one human, one citizen" holds without extra work. Unlinked Bedrock UUIDs derive from the XUID and survive gamertag changes.
- **WorldGuard:** no event fires when a region is deleted or redefined, so Civics validates the jail at startup, on every arrest and jailing, and every 60 s. Confinement is enforced by Civics' own listeners; Civics never edits WorldGuard regions or flags. The admin guide recommends flags (`exit`, `enderpearl`, `chorus-fruit-teleport`, `pvp`, `build`).
- **Names:** every record keys on UUID. `players.last_name` updates at join; displays use the latest name. Offline lookup by name is case-insensitive and accepts the `.` prefix; if two players share a truncated name, a picker asks which one.

---

## 4. State machines

Deadlines are stored as UTC instants. A scheduler tick and server startup both run "process everything due, in order", so a deadline passed during downtime resolves at startup exactly as if the server had been up.

### 4.1 Election

```
NONE ──admin opens──▶ NOMINATIONS ──window ends──▶ (count candidates)
   0 candidates ─▶ IDLE_NO_CANDIDATES ──7 d──▶ NOMINATIONS
   1 candidate  ─▶ VOTING(confirm yes/no)
   2+           ─▶ VOTING(choice)
VOTING ──ends──▶ turnout met? ── no, not yet extended ─▶ VOTING_EXTENDED ──ends──▶ count
                               └ yes ─▶ count
count: 0 votes ─▶ IDLE_NO_CANDIDATES
       clear winner / confirmed ─▶ RESULT ─▶ TERM
       confirm fails or ties ─▶ IDLE_NO_CANDIDATES
       tie ─▶ RUNOFF ──ends──▶ winner, or random draw ─▶ RESULT ─▶ TERM
TERM ──term ends──▶ NOMINATIONS
TERM ──resign / absent 10 d / leaves citizenship──▶ NOMINATIONS (office vacant)
TERM ──petition reaches threshold──▶ RECALL_VOTE ── yes ─▶ NOMINATIONS (vacant)
                                                  └ no  ─▶ TERM (7 d petition cooldown)
```

The voter roll is fixed when nominations open (citizens at that instant, minus alts). The incumbent stays Leader through every state until RESULT. A vote is one transaction with a unique (election, round, voter) key: it is either fully cast or not cast.

### 4.2 Case

```
(arrest)   ─▶ OPEN_HELD ──holding limit──▶ OPEN_RELEASED (jail still possible)
(citation) ─▶ OPEN_CITATION (fine only)
any OPEN_* ──ruling──▶ ACQUITTED | FINED | JAILED | FINED_AND_JAILED ─▶ CLOSED
any OPEN_* ──admin cancel──▶ CANCELLED          ──all cited laws repealed──▶ DISMISSED
verdict ──Leader pardon──▶ PARDONED
```

- Who may rule (evaluated at the moment of ruling): the Judge, if one exists, is not the defendant or the charging officer, is not in custody, and was seen within 48 h; otherwise the Leader under the same tests; otherwise an admin.
- Concurrency: each case row carries a version. Ruling, cancelling and pardoning are compare-and-set inside one transaction. The second official gets "already decided by X" and nothing changes.
- A jail verdict on a defendant who is free or offline takes effect at once if online, else at next login.

### 4.3 Custody and sentence

```
FREE ──arrest──▶ HOLDING ──verdict: jail──▶ SERVING ──remaining = 0──▶ RELEASING ─▶ FREE
                    │ └─ limit / acquit / fine / cancel ─▶ RELEASING
FREE ──jail verdict (released or offline defendant)──▶ SERVING
SERVING ──pardon / force-release / 14 real days──▶ RELEASING
```

- Entering custody: validate jail → commit stored inventory → clear inventory and save → teleport → add Prisoner group. Journaled as in §3.5.
- RELEASING: teleport to the release point, restore every item to its original slot, remove the group. Items that cannot be placed go to the **locker**, a per-player overflow store collected from the main menu. If the player is offline, release completes at next login.
- Holding time (active seconds) is subtracted from the sentence.
- Remaining time is shown on a boss bar and repeated on the action bar, and is in the menu and `/civics sentence`.
- Confinement: movement out of the region, teleports of any cause (pearl, chorus fruit, portal, plugin), vehicles, mounting, gliding and knockback are cancelled or reverted; non-Civics commands are blocked; respawn and login are placed in the cell. Each escape attempt is logged.
- Jail broken while occupied: timers keep running, confinement falls back to a radius around each prisoner's cell point, admins are alerted, new arrests are refused.

### 4.4 Tax period

```
OPEN(n) ──period end──▶ CLOSING: flat tax → wealth tax → salaries ─▶ CLOSED(n) ─▶ OPEN(n+1)
```

- Closing is one transaction per period, so it is all-or-nothing and safe to resume after a crash. Several periods missed during downtime are closed in order; nobody was active in them, so nobody is taxed.
- Only citizens (not alts) with enough active minutes are taxed. A shortfall becomes debt.
- A rate change is stored as pending and applies from the first period that starts at least 24 h after the announcement.
- Pause holds the period open; the end shifts by the pause length.

---

## 5. Menu map

One definition per screen, three screen kinds, two renderers:

| Kind | Java | Bedrock |
|---|---|---|
| **List** (title, text, buttons) | Chest; one item per button, single click | `SimpleForm`, buttons in the same order |
| **Confirm** (text, yes/no) | Chest with two items | `ModalForm` |
| **Input** (text / number / choice / toggle fields) | Chat prompt for text; chest pickers for number (− / + items), choice and toggle | `CustomForm` with input, slider, dropdown, toggle |
| **Text** (long read-only) | Virtual written book, then back to the menu | Form body with a Back button |

Long lists page with Previous / Next buttons. Player pickers list names; nobody types a name. Every screen has Back. Closing a menu (Esc / B button) cancels cleanly.

| Screen | Options, in order | Reached by |
|---|---|---|
| **Main** | Citizenship · Elections · Law book · Bank & money · Justice · Government · Public record · Inbox · Locker · Admin | `/civics`, Town Hall block |
| Citizenship | Become citizen / Leave (confirm) · My status | Main |
| Elections | Current status · Stand (statement input) · Withdraw · Vote (candidate list → confirm) · Results · Sign recall petition (confirm) · Start recall petition | Main |
| Law book | Law list → law text (Text) | Main, lectern |
| Bank | Balance · Deposit (amount → confirm) · Withdraw (amount → confirm, shows fee) · Pay (player → amount → confirm) · My debt / Repay | Bank block, Main (deposit and withdraw only at a bank block) |
| Justice | My cases → case file · Add my statement · My sentence · Police: Arrest (nearby player → laws → when → reason → confirm) · Cite (player → laws → when → reason → confirm) · Debtors · Judge: Open cases → Rule (verdict → fine → jail → compensation → reason → confirm) · Arrest counts | Main |
| Government (Leader) | Appoint / Dismiss Police · Appoint / Dismiss Judge · Enact law (title, text, max fine, max jail → confirm) · Repeal (confirm) · Taxes (flat, wealth, fee → confirm) · Salaries · Grant (player → amount → reason → confirm) · Pardon (case → confirm) · Resign (confirm) | Main |
| Public record | Laws · Election results · Treasury ledger · Verdicts · Pardons · Admin overrides | Main |
| Inbox | Unread list → message · Mark all read | Main, shown at login |
| Locker | Collect items (refused when inventory is full) | Main |
| Admin | Set bank / Town Hall / law lectern · Jail setup (region, cells, holding, release, validate) · Open first election · Force-release · Cancel case · Flag alt · Adjust balance (confirm) · Pause / Resume | Main |

Options a player cannot use are still shown, greyed with the reason, so both editions always see the same list in the same order. Vote, verdict, enact, repeal, withdraw, arrest, pardon, leave, resign and adjust all end in a Confirm screen.

---

## 6. Commands and permissions

Root `/civics` (alias `/civ`). With no arguments it opens the main menu; any subcommand with missing arguments opens its picker.

| Command | Who |
|---|---|
| `/civics` · `help` · `status` | everyone |
| `citizen join` · `citizen leave` | everyone / citizens |
| `election status` · `stand` · `withdraw` · `vote` · `results` · `recall start` · `recall sign` | citizens (status and results: everyone) |
| `laws` · `law <number>` | everyone |
| `balance` · `pay <player> <amount>` · `deposit <diamonds>` · `withdraw <diamonds>` · `debt` · `repay <amount>` | everyone (deposit and withdraw need a bank block within reach) |
| `treasury` · `ledger` · `records <type>` | everyone |
| `arrest <player>` · `cite <player>` · `debtors` | Police |
| `case <id>` · `statement` · `sentence` · `cases` | defendant / Judge / Leader as the spec allows |
| `rule <case>` | acting judge |
| `gov appoint police\|judge <player>` · `gov dismiss <player>` · `gov law enact` · `gov law repeal <number>` · `gov tax` · `gov salary` · `gov grant <player> <amount>` · `gov pardon <case>` · `gov resign` | Leader |
| `inbox` · `locker` | everyone |
| `admin set bank\|townhall\|lectern` · `admin jail …` · `admin election open` · `admin release <player>` · `admin case cancel <id>` · `admin alt <player> on\|off` · `admin balance <player> <±amount> <reason>` · `admin pause\|resume` · `admin reload` | `civics.admin` |

Permissions: `civics.use` (default: everyone), `civics.admin` (default: op), `civics.admin.judge` (last link of the judge fallback chain, default: op). Office powers come from Civics state, not permission nodes. Player arguments use `ArgumentTypes.player()`; offline players are resolved from stored names.

---

## 7. Phases (cumulative; each is installable and playable without the later ones)

**Phase 1 — Citizenship, offices, elections, laws**
Build setup, storage and migrations, messages file, menu framework with both renderers and text input, player directory, activity tracker with AFK hook, inbox, public record, announcements, LuckPerms groups, citizenship, full election machine with recall, laws with notice period, lectern law book, admin (locations, first election, alt flag, pause).
Playable: friends become citizens, elect a President, who appoints officers and enacts laws. No money, no enforcement.

**Phase 2 — Currency, bank, treasury, taxes**
Ledger and invariant, bank blocks, journaled deposit and withdrawal, payments, Vault providers, treasury, taxes, salaries, grants, debt, admin balance adjustment.
Playable: a working economy with a taxed, salaried government. Laws still rest on honour.

**Phase 3 — Justice and jail**
Jail setup and validation (WorldGuard), custody with journaled inventory storage, locker, confinement, arrests, citations, case files, rulings, fines into the treasury, compensation, pardons, anti-harassment rules, sentence expiry.

---

## 8. Test plan

### 8.1 Automated (JUnit; `core` with a fake clock and in-memory SQLite, MockBukkit for listeners)

- **Money conservation:** property test running thousands of random operations (deposit, withdraw, pay, tax close, salary, fine, compensation, grant, Vault deposit and withdraw, admin adjust, debt repayment) and asserting the §3.4 invariant plus "no negative balance" after each one. A separate test asserts that only the four mint and burn points ever touch `WORLD`.
- **Crash injection:** abort a deposit, withdrawal and inventory store after each journal step, run recovery, assert no duplication and no loss.
- **Election machine:** each outcome (win, tie → runoff → draw, single candidate confirm and reject, no candidates, turnout extension, recall pass and fail, vacancy), double vote refused, voter-roll cutoff, deadlines resolved after simulated downtime.
- **Case machine:** every transition, fallback chain for each missing, inactive or involved Judge, concurrent rulings (one wins), caps, act-before-law refusal, repeated-charge refusal, re-arrest cooldown.
- **Custody:** holding limit by active time and by real time, holding credited to the sentence, pause, expiry at 14 days, release while offline, exact slot-for-slot inventory round trip including armour and offhand.
- **Tax period:** activity threshold, shortfall to debt, debt taken from later income, pending rate change timing, skipped salaries, several periods missed during downtime.
- **Edge cases from the spec:** fewer than 3 citizens, Leader as only citizen, last Police dismissed during a holding, office holder jailed / leaving / inactive, name change, jail region deleted while occupied.

### 8.2 Manual crossplay matrix

Run every row on **Java**, **Bedrock on Windows or mobile**, and **PlayStation**:

join and leave citizenship · stand with statement · vote and confirm · read a law in the menu · read the lectern book · deposit · withdraw with a full inventory (must refuse) · pay an offline player · enact a law with long text · arrest · write a defendant statement · rule on a case · serve a sentence and see the timer · each escape route (walk, pearl, chorus fruit, portal, boat, elytra, pushed, command, death, relog) · release and item return · inbox at login · every command by typing, including a `.`-prefixed name.

Must be checked on a real Bedrock client:
- boss bar and action bar visible together; titles
- lectern book readable; cannot be taken
- form limits: longest button label, body text, input length, number of buttons before scrolling breaks **[unverified]**
- form opened while a chest or another form is open
- cross-world teleport into jail (Geyser issue #6927: movement speed bug after a cross-world teleport)
- ender pearl timing (Geyser issue #6646)
- inventory restore, especially offhand and armour slots
- on-screen keyboard and form scrolling on PlayStation **[unverified]**

---

## 9. Risks, unverified items, not in scope

### Risks
- **PlayStation connectivity** is outside Civics: Bedrock 26.60 moved to NetherNet and Geyser issue #6853 (LAN-game listing) is open. If friends cannot join, nothing here helps.
- **Geyser bugs** #6927 and #6646 touch jailing; mitigation is the manual checks above, and placing the jail in the main world if #6927 bites.
- **Paper bundling SQLite** is an implementation detail, not API. If it is ever removed, add it through `plugin.yml` `libraries:` (one line).
- **Floodgate and Geyser APIs exist only as SNAPSHOT versions**; a Floodgate 3 merge into Geyser is in preview. The Floodgate hook is one class, so a swap is contained.
- **Main-thread database commits** cost a few milliseconds each. Fine at this scale; revisit only if the server grows.
- **Scope:** three phases is a large build. Phase 1 carries all the shared framework and is the biggest.
- **Database access breaks ballot secrecy in theory** (comparing backups around a vote). There is no in-game path, which is what the spec asks.

### Unverified
- AFK plugin name, API class and method (needed from you).
- Cumulus form limits (text lengths, button count) and PlayStation form behaviour.
- Bedrock display of a non-whitelisted offhand item.
- Whether WorldGuard's `exit` flag stops plugin teleports (irrelevant: Civics enforces confinement itself).
- Vault threading rules (Civics assumes any thread).
- Whether vanilla's player-selector parser accepts a quoted `".Name"`; unquoted `.Name` is valid Brigadier.
- Class names not checked this session: `io.papermc.paper.event.player.AsyncChatEvent` (chat prompt), `PlayerTakeLecternBookEvent` (lectern), `PlayerDeathEvent#setKeepInventory`, MiniMessage being bundled in Paper for the messages file, `Player#saveData`.
- Exact `paper-api` build that MockBukkit 4.130.1 targets.
- That Paper build 273 ships exactly `sqlite-jdbc 3.49.1.0` (read from the `main` branch build file, not the jar).

Each is re-checked at the start of the phase that uses it, before code depends on it.

### Not in scope
Shops, land claims, NPCs, companies, political parties, loans, interest, appeals, web UI. Also left out: diamond-block deposits, multiple currencies, Vault shared or bank accounts, MySQL, Folia support, PlaceholderAPI placeholders, tab-list changes (owned by your other plugin), Java Dialog screens (Paper has them and Geyser translates them, but the spec asks for chest menus and native forms), automatic offence detection, multiple Judges, a caretaker Leader.

---

## Verification (how this plan is checked once built)

1. `gradlew test`: all §8.1 suites green, including the conservation property test.
2. `gradlew runServer` (run-paper, Paper 26.3) with LuckPerms, WorldGuard, WorldEdit, VaultUnlocked, Geyser and Floodgate installed; walk the §8.2 matrix per phase on Java and one Bedrock client.
3. PlayStation pass of the same matrix on the real server before each phase is declared done.
4. Kill the server process mid-deposit, mid-withdrawal and mid-arrest; restart; confirm balances, diamonds and items match the ledger.
