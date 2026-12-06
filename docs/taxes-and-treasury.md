# Taxes and treasury

The government has a treasury. The Leader fills it with taxes and spends it on salaries and grants, within the limits of the Charter. Everything the treasury does is public.

For the bank, payments and debt, see [Bank and money](bank-and-money.md).

## The treasury

- **In:** flat tax, wealth tax, bank fees, debt repayments, money other plugins take from players (Vault), admin additions.
- **Out:** salaries, grants, money other plugins pay to players (Vault), admin removals.
- It can never go below zero.

The **Treasury** page (**Public record → Treasury**, or `/civics treasury`) shows the balance, the exchange rate, the rates in force now and any change that is waiting to take effect. The **Treasury ledger** (`/civics ledger`) lists the movements, newest first:

| Shown per person | Shown as one line per period (number of payers and total) |
|---|---|
| Flat tax, salaries (and skipped salaries), grants with the Leader's reason, money paid in and out by other plugins with the plugin's name, admin additions and removals with the reason | Wealth tax, bank fees, debt repayments |

Wealth tax, bank fees and debt repayments are added up per period because a line per person would reveal balances and debts, which are private.

## Tax periods

Taxes are collected and salaries paid once per **period**: 7 days by default (`tax-period`), counted from `tax-anchor`, which is a Monday 00:00 UTC by default. Period boundaries are fixed instants in UTC, so daylight saving time never moves them.

When a period ends, Civics closes it within a second. Periods that ended while the server was down are closed in order when it starts again. Nobody can have been active in a period the server missed completely, so such a period collects nothing and pays nothing.

On the very first start with the economy, Civics starts counting from the current period. It never goes back and taxes periods from before the economy existed.

!!! warning "Set `tax-period` and `tax-anchor` once, before the first start with the economy on"
    These two settings decide which numbered period an instant belongs to. Changing either after the economy has started renumbers every period:

    - **Shorter period (or an earlier anchor):** the current period number jumps ahead, and Civics catches up by closing every period in between. They are empty (nobody was active in them), so they collect nothing, but there can be very many; Civics closes at most 100 per second, so a big jump can keep it busy for minutes.
    - **Longer period (or a later anchor):** the current period number falls behind the last closed one. Civics then closes **no** period at all, and logs a warning once, until the number has caught up again, which can take a very long time.

    Changing them back afterwards does not undo either effect. To try a short period, use a throwaway server and database.

### Pause

`/civics admin pause` really freezes the economy clock:

- no active time is counted and no period is closed while Civics is paused;
- on resume, every later period boundary moves by exactly the time the pause lasted, so no period is shortened.

The bank, payments and Vault keep working during a pause. Elections keep running too, as in phase 1.

## Who is taxed

When a period closes, a player is taxed when all of these are true:

1. they are a citizen at the moment the period ends;
2. they are not flagged as an alt;
3. they were **active** for at least `activity-threshold` (60 minutes by default) during that period. See [Activity and AFK](#activity-and-afk).

Someone who joins citizenship in the middle of a period is taxed if they reach the threshold in that period. Someone who leaves before it ends is not taxed for it.

## The three taxes

The Leader sets them in **Government → Taxes**, or `/civics gov tax`. All three start at 0.

| Tax | How much | Notes |
|---|---|---|
| **Flat tax** | A fixed amount per period. | If the balance is short, the citizen pays what they have and the rest becomes a **debt**. |
| **Wealth tax** | A percentage of the balance left after the flat tax, rounded down. | Can never create a debt. |
| **Bank fee** | A percentage of every withdrawal, rounded down, on top of it. | Paid by everyone who withdraws, citizen or not. See [the bank fee](bank-and-money.md#the-bank-fee). |

In the Taxes screen, percentages are entered in hundredths of a percent: `500` means 5.00%, `250` means 2.50%.

Each taxed citizen gets one inbox message per period listing what they paid and what was added to their debt.

## Salaries

The Leader sets a salary per period for each office in **Government → Salaries** (`/civics gov salary`): one for the Leader, one for the Judge and one per Police officer. They start at 0.

When a period closes, after the taxes, salaries are paid in this order: Leader, Judge, then the Police by appointment date.

- A holder is paid only if they met the activity threshold in that period.
- Each salary is paid in full or not at all, against the treasury balance at that moment. If the treasury cannot pay it, the salary is **skipped**: the holder is told, the ledger shows it, and it is never owed later.
- If the holder owes a debt, the salary repays it first.

## Grants

The Leader can pay any player who has ever joined from the treasury, with a written reason: **Government → Grant**, or `/civics gov grant [player] [amount]` (the reason is asked for on the next screen). Every grant ends in a confirm screen and is listed in the ledger with its reason.

- The Leader cannot grant money to themself unless the Charter allows it (`leader-self-grant`).
- While the office of Leader is vacant, nobody can make grants.

## The notice rule

A change to taxes or salaries does not apply at once:

- It is announced to all citizens.
- It takes effect at the first period that starts at least `rate-notice` (24 hours by default) after the change.
- Until then, the old values apply. The new ones are shown on the Treasury page as "From (date): ...".
- A second change before then replaces the waiting one, and the notice starts again.

If there is no Leader, the rates in force simply keep applying.

## Charter caps

The Charter (`charter.yml`, owner only) limits what the Leader can set:

| Key | Default | Limits |
|---|---|---|
| `max-flat-tax` | `20` | the flat tax per period |
| `max-wealth-tax` | `5` | the wealth tax, in percent |
| `max-bank-fee` | `10` | the bank fee, in percent |
| `max-salary` | `50` | each salary per period |
| `leader-self-grant` | `false` | whether the Leader may grant money to themself |

The Leader's screens never offer more than the cap.

If the owner **lowers** a cap below a rate that is already set (in force now or waiting to take effect), the stored rate is limited to the new cap for every period that is not closed yet. This is announced to all citizens when the server starts or `/civics admin reload` runs and finds a new limit, once per affected rate (a limit already announced is not announced again at the next start or reload), for example "The stored wealth exceeds the Charter cap and is limited to 300." (Percentages in this message are in hundredths of a percent: 300 is 3.00%.)

## Activity and AFK

Taxes and salaries depend on **active time**. Once a second, every online player who is not AFK gains one active second in the current period. Paused time does not count.

Active time is kept in memory and written to the database every `activity-flush` (30 seconds by default) and when a player logs out. A crash loses at most that much.

### Where AFK comes from: `afk-source`

| Value | Meaning |
|---|---|
| `auto` (default) | Use Purpur's AFK status when the server is Purpur **and** its idle timeout is above 0. Otherwise use the internal check. |
| `purpur` | Always use Purpur's AFK status. On a server without it, Civics uses the internal check and logs a warning. With the idle timeout at 0 it logs a warning at every start, because Purpur then never marks anyone AFK. |
| `internal` | Always use Civics' own check: a player is AFK after `idle-after` (5 minutes by default) without moving, turning, chatting, running a command, interacting or clicking in an inventory. |

The startup log says which source is in use and its timeout, for example:

```
AFK source in use: Purpur (idle timeout 10 min)
```

or, on Purpur with no timeout set:

```
Purpur idle timeout is 0, using internal (5 min)
```

`/civics admin reload` chooses the source again, so you can switch without a restart.

### Setting up Purpur's idle timeout

Purpur only marks players AFK when the server has an idle timeout. Civics reads it from the server (`Server#getIdleTimeout()`, which exists in the Paper API).

- The timeout is `player-idle-timeout` in `server.properties`. **Unverified, check on your server:** Civics assumes it is in minutes, as vanilla documents it; the number in the startup log should match what you set.
- With `player-idle-timeout=0` nobody is ever AFK on Purpur. In `auto` mode Civics then falls back to its own 5-minute check.
- For Purpur to mark idle players AFK instead of kicking them, set `kick-if-idle: false` in `purpur.yml`, under `gameplay-mechanics.player.idle-timeout`. Purpur's documentation confirms that its AFK messages need `player-idle-timeout` above 0 and `kick-if-idle` set to `false`. **Unverified, check on your server:** the default of `kick-if-idle` and exactly what it does when `true`. If idle players are kicked instead, that is fine for Civics too: an offline player earns no active time.

On Purpur, "active" means whatever Purpur considers not idle. A player who keeps nudging their controller stays active, as with any AFK detector.

## The money audit

At every start, Civics checks the books: all balances together must equal all money ever created (deposits, admin additions) minus all money destroyed (withdrawals, admin removals).

- If they match, the log says `Civics money audit passed: N units in circulation.`
- If they do not, the server keeps running. The error is logged at every start, written to the public record once (again only if the figures change), and every admin is warned each time they log in until it is fixed.

A mismatch means something outside Civics changed the database. Restore `civics.db` from a backup, or correct the difference with an admin adjustment once you know where it came from.

## Admin: the exchange rate

`/civics admin rate <new>` changes how many units one diamond is worth. It is allowed only while every balance is zero, and it is recorded publicly. See [the exchange rate](bank-and-money.md#the-exchange-rate).

Diamond backing therefore holds per rate: all the money in circulation was deposited at the rate in force now, and is worth exactly the diamonds deposited since the last rate change minus those withdrawn since. Deposits and withdrawals from before a rate change were all at the old rate and all balanced out to zero before it.
