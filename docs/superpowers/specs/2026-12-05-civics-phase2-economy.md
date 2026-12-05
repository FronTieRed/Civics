# Civics phase 2: currency, bank, treasury, taxes

Detailed design for phase 2. It refines the approved overall design (`2026-12-05-civics-design.md`, cited as "design §n" and "Gn") and builds on the phase 1 interfaces in `../plans/2026-12-05-civics-phase1.md`. Where this document adds a rule the overall design did not have, it is marked **(new)**; those need your confirmation.

## 0. Amendments since the overall design

- **Server is Purpur 26.3** (build 2661, stable), not plain Paper. Purpur includes every Paper API, so Civics keeps compiling against `paper-api` and runs on both.
- **AFK comes from Purpur**, not from the separate AFK plugin (your decision). This replaces design §3.6 "AFK state comes from the other plugin". Details in §6.4. No jar or API from the other plugin is needed any more.
- **Docs are an mkdocs-material site** (`mkdocs.yml`, pages under `docs/`), as phase 1 already ships. Phase 2 adds pages there; there is no `ADMIN.md`.

## 1. What phase 2 delivers

A diamond-backed currency that every player can use, a treasury the Leader spends from, three taxes, salaries, grants, debt, and a Vault provider so future plugins share the same balances. After phase 2 the server has a working economy with a taxed, salaried government. Laws still rest on honour until phase 3.

Not in phase 2: fines, compensation, arrests, jail (phase 3). Their ledger types are reserved so phase 3 adds no migration to the money tables.

## 2. Money model

### 2.1 Accounts and transfers

- Amounts are whole units stored as `long`. No fractions anywhere.
- Accounts: one per player (created on first use), `TREASURY`, and `ESCROW` (money reserved by a withdrawal in progress, §4.3). `WORLD` is not an account; it is the name of the outside when money is minted or burned.
- Every movement is one row: `from → to, amount, type, actor, reason, time`. A mint has `from = WORLD`; a burn has `to = WORLD`. A balance can never go below zero; a transfer that would do so fails as a whole.
- Several rows that belong together (a withdrawal and its fee, a credit and the debt it repays) share a transaction id and commit together or not at all.

### 2.2 Movement types

| Type | From → to | Public ledger |
|---|---|---|
| `DEPOSIT` | WORLD → player | not shown (not a treasury movement) |
| `WITHDRAW` | player → ESCROW → WORLD | not shown |
| `BANK_FEE` | player → ESCROW → TREASURY | one line per period: payer count + total |
| `PAYMENT` | player → player | not shown |
| `TAX_FLAT` | player → TREASURY | per person |
| `TAX_WEALTH` | player → TREASURY | one line per period: payer count + total |
| `DEBT_REPAY` | player → TREASURY | one line per period: payer count + total **(new)** |
| `SALARY` | TREASURY → player | per person |
| `GRANT` | TREASURY → player | per person, with the Leader's reason |
| `VAULT_IN` | TREASURY → player | per person, with the calling plugin's name |
| `VAULT_OUT` | player → TREASURY | per person, with the calling plugin's name |
| `ADMIN_MINT` | WORLD → account | per account, marked as admin override, with reason |
| `ADMIN_BURN` | account → WORLD | per account, marked as admin override, with reason |
| `FINE`, `COMPENSATION` | reserved for phase 3 | per person |

Why debt repayments are aggregated: debt is visible only to the debtor, Police and the Leader (spec §6), so a public per-person repayment line would reveal it.

### 2.3 Conservation

**Invariant, checked by `Ledger.audit()` and by tests after every operation:**

> sum of all account balances (players + TREASURY + ESCROW) = sum of mints − sum of burns

and, separately, **diamond backing**:

> sum of `DEPOSIT` − sum of completed `WITHDRAW` = rate × (diamonds taken in − diamonds given out)

Mint points: `DEPOSIT`, `ADMIN_MINT`. Burn points: `WITHDRAW` (completion), `ADMIN_BURN`. No other code path may name `WORLD`; a test scans for it.

`audit()` also runs at every startup. A mismatch does not stop the server: it is logged as an error, shown to admins at login, and written to the public record. **(new)**

### 2.4 Exchange rate lock **(new)**

The rate (default 1 diamond = 10 units) is stored in the database when the first deposit happens. If the config file later states a different rate, the stored rate keeps applying and admins are warned; changing it afterwards would break the diamond backing. Changing it needs `/civics admin rate <new>` which is refused while any balance is non-zero.

### 2.5 Debt

- A debt is a record (who, origin, amount remaining, when), not money. It never enters the invariant.
- Origin in phase 2: unpaid flat tax or wealth tax. Phase 3 adds unpaid fines.
- **Every credit to a player with debt repays debt first, oldest first**, in the same transaction: the full credit is booked, then a `DEBT_REPAY` moves the owed part to the treasury. This covers deposits, payments received, salary, grants and Vault deposits.
- A player can repay voluntarily. A debtor cannot leave citizenship.
- Debt is never punished by the plugin. Who sees it: the debtor, Police, the Leader.

## 3. Payments

- Anyone can pay anyone who has ever joined, online or offline. Not themself; at least 1 unit; not more than their balance.
- An offline recipient gets an inbox entry. The payer sees the recipient's balance never.
- Balances are private: a player sees only their own. An admin can read any balance (needed to adjust one); reading is not logged, adjusting is.

## 4. Bank

### 4.1 Bank blocks

- An admin designates any number of blocks as banks (`/civics admin set bank` while looking at it; `/civics admin unset bank`).
- Right-clicking a bank block opens the bank menu. Deposit and withdraw work only within 5 blocks of a bank block, from the menu or by command. Balance, pay and debt work anywhere.
- If a bank block is broken, it stops being a bank; nothing else happens.

### 4.2 What counts as a diamond

Only plain diamonds: the `DIAMOND` item with no custom name, lore or other added data. A renamed diamond is left alone, because a withdrawal could not give the same item back **(new)**. Diamond blocks are not accepted (G21).

### 4.3 Deposit and withdrawal, step by step

The database and a player's saved inventory are two separate files. The steps below make every crash point end in "happened" or "did not happen", never half.

**Deposit of N diamonds**
1. Save the player's data (so the saved inventory equals what is on screen).
2. Commit a journal row: deposit, N, plain-diamond count before.
3. Remove N plain diamonds; save the player's data again.
4. Commit: `DEPOSIT` of N × rate (plus any debt repayment), journal row done.

**Withdrawal of N diamonds**
0. Refuse if the inventory cannot hold N diamonds (counting room in partial stacks and empty slots), or the balance is below N × rate + fee.
1. Save the player's data.
2. Commit together: journal row (withdraw, N, fee, count before) and move N × rate + fee from the player to `ESCROW`.
3. Add N diamonds; save the player's data again.
4. Commit: `ESCROW → WORLD` (N × rate), `ESCROW → TREASURY` (fee), journal row done.

**Recovery**, run at startup for nobody and at each login for that player, before they can act:
- Count plain diamonds in the loaded inventory. Equal to "before": the item change never reached disk, so void it (withdrawals get their escrow back). Equal to "after": finish step 4.
- Any other count: mark the row `DISPUTED`, move nothing, tell admins, write the public record. An admin settles it with `/civics admin journal <id> complete|void`. This should be unreachable; it exists so an impossible state is never guessed at.

Why escrow: between a crash and the player's next login, a tax period can close. Without escrow the withdrawn money could be taxed away before the withdrawal is finished, and the diamonds would already be in the inventory.

A disconnect before the final Confirm changes nothing. The Confirm itself runs all four steps in one server tick.

**Residual risk:** `Player#saveData` [unverified: confirm it exists and writes synchronously] protects against a server crash. A power cut can still lose a write the operating system had not flushed. Recovery handles that case too, as long as the saved file is either the before or the after state.

### 4.4 Bank fee

- Charged to everyone, citizen or not (your decision). Fee = floor(units withdrawn × rate%), on top of the withdrawal. The Confirm screen shows amount, fee and total.
- The fee percentage in force is the one for the tax period in which the withdrawal is confirmed.

## 5. Treasury

- In: flat tax, wealth tax, bank fees, debt repayments, Vault withdrawals, admin mint. Out: salaries, grants, Vault deposits, admin burn. (Phase 3 adds fines in, compensation out.)
- It cannot go below zero. Its balance is public.
- **Grants:** the Leader pays any known player from the treasury with a written reason. Not to themself unless the Charter allows it (G20). A Leader in custody (phase 3) or a vacant office: no grants.

## 6. Taxes and salaries

### 6.1 Settings

The Leader sets, within Charter caps: flat tax per period, wealth tax %, bank fee %, and a salary per period for each office (Leader, Judge, Police). Percentages have two decimals and are stored as basis points. Everything starts at 0.

A change is announced to all citizens and takes effect at the first period that starts at least 24 h later. Until then the old values apply and the pending values are visible to everyone. A second change before that replaces the pending one and restarts the 24 h. Salaries follow the same rule **(new: the spec states the notice rule for rates only)**.

### 6.2 Periods

- Default length 7 days, anchored at Monday 00:00 UTC. Period n covers [anchor + n × length, anchor + (n+1) × length).
- Daylight saving never matters: boundaries are UTC instants.
- A pause holds the current period open. On resume, the anchor shifts by the paused time, so no period is shortened.

### 6.3 Closing a period

One database transaction per period, in this order:

1. **Who is taxed:** citizens at the closing instant, not flagged as alt, with at least 60 active minutes in the period.
2. **Flat tax:** each pays the flat amount. If the balance is short, they pay what they have and the rest becomes debt.
3. **Wealth tax:** floor(remaining balance × rate). Cannot create debt.
4. **Salaries**, in the order Leader, Judge, Police (by appointment date): paid if the holder met the activity threshold; from phase 3 also not in custody. Each is all-or-nothing against the treasury balance at that moment; a skipped salary is logged in the public ledger and never owed later.
5. Each taxed citizen gets one inbox entry listing what they paid; each salaried holder gets one for the salary (or the skip).
6. Aggregated public lines are written; the period is marked closed.

Periods that ended while the server was down are closed in order at startup. Nobody was active in a fully missed period, so it collects nothing and pays no salaries.

If there is no Leader the current rates keep applying (G6).

### 6.4 Activity

- A task runs once per second. Each online player who is not AFK and not paused gains one active second in the current period.
- Counters are held in memory and written every 30 s and on quit. A crash loses at most 30 s of activity.

**Where AFK state comes from.** Config `afk-source: auto | purpur | internal`, default `auto`.

| Source | Used when | How |
|---|---|---|
| Purpur | The server has `Player#isAfk()` **and** the server idle timeout is above 0 | Civics asks Purpur "is this player AFK?" each second. Verified in the Purpur javadoc: `boolean isAfk()`, `Duration getIdleDuration()`, event `org.purpurmc.purpur.event.PlayerAFKEvent`. |
| Internal | Plain Paper, tests, or Purpur with idle timeout 0 | A player is AFK after 5 minutes (configurable) without moving position, turning, chatting, running a command, interacting or clicking in an inventory. |

- Civics finds `isAfk` at startup by looking the method up on the server's `Player` class. It does not compile against `purpur-api`, so no dependency is added, tests keep running on MockBukkit, and a Paper server still works.
- **Purpur only marks players AFK when an idle timeout is set.** With the timeout at 0, nobody is ever AFK, so Civics would count a parked player as active forever. In `auto` mode Civics then uses the internal check and logs why. With `afk-source: purpur` forced and timeout 0, it logs a warning at every start.
- For Purpur to mark players AFK instead of kicking them, `kick-if-idle` must be `false` in `purpur.yml` (under `gameplay-mechanics.player.idle-timeout`). If it is `true`, idle players are kicked; that is also fine for Civics, since an offline player earns no active time.
- The startup log states which source is active and the timeout in minutes, so there is never doubt.
- [unverified] How the timeout is set (`player-idle-timeout` in `server.properties`, in minutes, or `/setidletimeout`) and exactly which inputs reset Purpur's idle timer: the javadoc only says "specific action packets". [unverified] `Server#getIdleTimeout()` as the way to read it. Both are checked at the start of the activity task; the admin docs will state the confirmed setting.
- Consequence worth knowing: on Purpur, "active" is whatever Purpur considers not idle. A prisoner or taxpayer who jiggles the stick stays active, as with any AFK detector.

## 7. Vault

- Civics registers as provider for both the current interface (`net.milkbowl.vault2.economy.Economy`) and the legacy one (`net.milkbowl.vault.economy.Economy`), since VaultUnlocked does not bridge them. The legacy one is a thin adapter over the same service.
- Deposit by another plugin: `VAULT_IN`, treasury → player, fails with a clear error when the treasury is short. Withdraw: `VAULT_OUT`, player → treasury. Nothing is minted or burned.
- Amounts with a fractional part are refused. `fractionalDigits` is 0. `format` gives "12 Credits" / "1 Credit".
- Every known player has an account. Legacy name-based calls resolve through the player directory; an unknown or ambiguous name fails.
- Shared and bank accounts answer "not implemented". Multi-currency: one currency.
- Calls may arrive on any thread [unverified]; the database lock makes them safe, and any message to a player is handed to the main thread.
- A prisoner's bank ban (phase 3) will also apply to Vault calls for that player; noted here so the Vault layer goes through the same service checks.

## 8. Admin

- `admin set bank` / `unset bank`.
- `admin balance <player|treasury> <±amount> <reason>`: the only mint or burn besides the bank. A burn cannot exceed the balance. Always in the public ledger, marked as an override.
- `admin balance <player>` with no amount: shows it.
- `admin journal <id> complete|void` for a disputed bank action.
- `admin rate <new>`: only when every balance is zero.
- Pause (from phase 1) now really freezes: activity counting, period closing. Bank, payments and Vault keep working during a pause.

## 9. Menus and commands added

**Main menu** gains "Bank & money" after "Law book". Order becomes: Citizenship · Elections · Law book · Bank & money · Government · Public record · Inbox · Admin.

| Screen | Buttons, in order |
|---|---|
| Bank & money | Balance · Deposit (→ amount → Confirm) · Withdraw (→ amount → Confirm showing fee) · Pay (→ player → amount → Confirm) · My debt (→ Repay → amount → Confirm) |
| Government, added | Taxes (→ flat, wealth %, fee % → Confirm) · Salaries (→ three amounts → Confirm) · Grant (→ player → amount → reason → Confirm) · Debtors |
| Public record, added | Treasury (balance, current and pending rates) · Treasury ledger |
| Admin, added | Set / unset bank · Adjust balance (→ target → amount → reason → Confirm) · Disputed bank actions |

Deposit and Withdraw are shown everywhere and disabled with "go to a bank" away from one, so both editions see the same list.

**Amount entry.** Small ranges (at most 100 steps) are a slider on Bedrock and − / + buttons on Java. Larger ranges are a typed number on Bedrock (form text field, validated, re-asked on a bad value) and on Java a chest with −100 −10 −1 value +1 +10 +100 OK, all single clicks. Deposit and Withdraw also offer an "All" button.

**Commands:** `balance` · `pay <player> <amount>` · `deposit <diamonds>` · `withdraw <diamonds>` · `debt` · `repay <amount>` · `treasury` · `ledger` · `gov tax` · `gov salary` · `gov grant <player> <amount>` · `debtors` (Police and Leader) · the admin commands in §8. A missing argument opens the matching screen, as in phase 1.

## 10. New and changed defaults

| Setting | Default | Charter |
|---|---|---|
| Currency name (singular / plural) | Credit / Credits | |
| Rate | 1 diamond = 10 units | locked after first deposit |
| Bank reach | 5 blocks | |
| Tax period / anchor | 7 days / Monday 00:00 UTC | |
| Rate-change notice | 24 h | |
| Activity threshold | 60 active minutes | |
| AFK source | `auto` (Purpur when available and a timeout is set, else internal) | |
| Internal idle time | 5 minutes | |
| Activity write interval | 30 s | |
| Max flat tax | 20 per period | ★ placeholder |
| Max wealth tax | 5.00% | ★ placeholder |
| Max bank fee | 10.00% | ★ placeholder |
| Max salary per office | 50 per period | ★ placeholder |
| Leader self-grant | off | ★ |

The four money caps are still my placeholders; the spec names the limits without numbers.

## 11. Edge cases

| Case | Outcome |
|---|---|
| Crash or disconnect during deposit or withdrawal | §4.3: voided or completed at next login; never half. |
| Inventory full on withdrawal | Refused before anything changes; nothing is dropped. |
| Inventory changes between menu and Confirm | Everything is re-checked at Confirm; the amount is refused if no longer possible. |
| Tax period closes while a withdrawal is unfinished | Escrowed money is outside the player's balance, so it is not taxed and stays reserved. |
| Leader is the only citizen | They pay tax to a treasury only they can spend; salary works; no special case. |
| Citizen joins mid-period | Taxed if they reach the activity threshold in that period. |
| Citizen leaves mid-period | Not taxed for it (not a citizen at closing). Blocked from leaving while in debt. |
| Treasury empty at salary time | Salary skipped and logged; never owed. |
| Another plugin deposits while the treasury is empty | The call fails with a reason; that plugin decides what to do. |
| Player renames their account | Accounts key on UUID; nothing changes. |
| Two Confirms at the same instant (two admins adjust one balance) | Transactions are serialised; each is applied or refused on the balance it finds. |
| Config rate edited after money exists | Ignored with a warning (§2.4). |
| Economy module disabled after use | Balances stay in the database untouched; menus and commands disappear; Vault provider is not registered. |

## 12. Tests

- **Conservation property test:** thousands of random operations across every service (deposit, withdraw, pay, set rates, close period, salary, grant, Vault in and out, admin mint and burn, voluntary repay), asserting `audit()` and "no negative balance" after each.
- **Crash injection:** a fake inventory and a fault that stops the bank flow after each numbered step of §4.3, for both directions; recovery must leave money and diamonds consistent, and a tax close between crash and recovery must not break it.
- **Only-two-mints scan:** only the bank and the admin adjustment reference `WORLD`.
- **Tax period machine:** thresholds, shortfall to debt, debt-first on later income, pending rate timing (23 h vs 25 h before a boundary), replaced pending change, skipped salary, several missed periods, pause shifting the boundary.
- **Vault:** fractional refusal, empty treasury refusal, legacy and current interfaces move the same balance, calls from another thread.
- **AFK source selection:** Purpur method present + timeout set → Purpur; method present + timeout 0 → internal with a log line; method absent → internal; forced `purpur` on a server without it → internal with a warning.
- **On the real Purpur server:** stand still past the idle timeout and confirm active minutes stop; move and confirm they resume.
- **Manual crossplay (Java, Bedrock Windows/mobile, PlayStation):** deposit, withdraw with full inventory, withdraw showing fee, pay an offline player, typed amount on a controller, large-number entry, bank block interaction, Leader setting taxes with sliders.

## 13. Open items

1. **Idle timeout on your Purpur server:** what is it set to, and is `kick-if-idle` false? If the timeout is 0, Civics falls back to its own 5-minute check until you set one. (Replaces the old "AFK plugin details" item, which is no longer needed.)
2. **Charter money caps:** confirm or replace the four placeholders.
3. Confirm the **(new)** rules: aggregated debt repayments (§2.2), audit behaviour (§2.3), rate lock (§2.4), plain diamonds only (§4.2), `DISPUTED` journal state (§4.3), salary notice rule (§6.1).
4. [unverified], to be checked at the start of the task that uses each: how Purpur's idle timeout is configured and read (§6.4); whether `PlayerAFKEvent` fires on the main thread (not needed: Civics polls `isAfk`); `Player#saveData` behaviour; `AsyncEconomy` presence in VaultUnlockedAPI 2.20 (not needed, Civics does not implement it); Vault threading; exact legacy `Economy` method list in the 2.20 jar.
