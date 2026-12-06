# Configuration

Civics reads three files from `plugins/Civics/`. Each one is written with the shipped defaults on the first start.

| File | What it holds | Who edits it |
|---|---|---|
| `config.yml` | General settings and the LuckPerms group look | admins |
| `charter.yml` | The charter limits | the server owner only |
| `messages_en.yml` | Every text players see (MiniMessage format) | admins |

After editing, run `/civics admin reload` (in game or from the console).

- The reload reads all three files. Changes apply to the next action and to every deadline set after the reload.
- A deadline that is already running keeps the time it was given.
- If any file has an error (bad YAML, an unknown duration, a number out of range), **nothing changes**. The old values stay and the command answers `Reload failed: <reason>`.
- The same check runs at startup. A bad file stops Civics from enabling, and the console names the key.

**Durations** are a number followed by `d` (days), `h` (hours), `m` (minutes) or `s` (seconds), for example `14d`, `48h` or `1m`. All times are real-world time.

## config.yml

| Key | Default | Meaning |
|---|---|---|
| `leader-title` | `President` | What the elected Leader is called in menus and messages. |
| `rejoin-cooldown` | `7d` | How long someone who left citizenship must wait before joining again. |
| `judge-inactive` | `48h` | When a Judge counts as inactive. Read but not used in phase 1: it matters once cases exist (phase 3). |
| `leader-absent` | `10d` | If the Leader is not seen for this long, the office is vacated and a new election opens. An online Leader is never absent: everyone online is marked "seen" every minute. |
| `min-turnout` | `3` | The fewest votes needed to decide an election. It is capped at the number of voters on the roll. Too few votes extend voting once, by `turnout-extension`. |
| `reopen-after-no-candidates` | `7d` | When an election ends without candidates, nominations open again after this long. |
| `recall-threshold` | `0.40` | The share of the other eligible citizens who must sign a recall petition before the recall vote starts. Between 0 and 1. |
| `recall-cooldown` | `7d` | After a failed recall, how long before a new petition may start. |
| `statement-max` | `200` | The longest candidate statement, in characters. |
| `law-notice` | `24h` | How long a new law is pending before it is in force. |
| `law-title-max` | `40` | The longest law title, in characters. |
| `law-text-max` | `1500` | The longest law text, in characters. |
| `inbox-retention` | `30d` | Read inbox entries are deleted this long after they were read. Unread entries are kept. |
| `display-zone` | `UTC` | The time zone used to show dates and times, for example `Europe/Amsterdam`. Storage is always UTC. |
| `cancel-word` | `cancel` | The word that cancels a Java chat prompt. |
| `done-word` | `done` | The word that finishes a multi-line Java chat prompt (law text). |

### Economy

See [Bank and money](bank-and-money.md) and [Taxes and treasury](taxes-and-treasury.md) for what these do.

| Key | Default | Meaning |
|---|---|---|
| `modules.economy` | `true` | Switches the whole economy on or off. **Needs a restart.** When off, nothing of the economy runs and balances stay in the database untouched; the money menus and commands disappear and Civics does not register with Vault. Turning it off with a reload hides the menus and stops tax collection at once, but restart to finish the switch. |
| `currency-singular` | `Credit` | The currency name for 1. |
| `currency-plural` | `Credits` | The currency name for any other amount. |
| `rate` | `10` | Units per diamond. **Locked after the first deposit**: a different value later is ignored with a warning; use `/civics admin rate` instead. At least 1. |
| `bank-reach` | `5` | How many blocks from a bank block still count as "at the bank" for deposit and withdraw. At least 1. |
| `tax-period` | `7d` | Length of a tax period. Set it before the first start with the economy on and never change it afterwards: it renumbers the periods (see [Tax periods](taxes-and-treasury.md#tax-periods)). |
| `tax-anchor` | `2026-01-05T00:00:00Z` | The instant periods are counted from (a Monday 00:00 UTC), in ISO-8601 UTC form. Same rule as `tax-period`. |
| `rate-notice` | `24h` | How long before a tax or salary change takes effect: at the first period that starts at least this long after the change. |
| `activity-threshold` | `60m` | Active time a citizen needs in a period to be taxed, and an office holder to be paid. |
| `afk-source` | `auto` | Where AFK status comes from: `auto`, `purpur` or `internal`. See [Activity and AFK](taxes-and-treasury.md#activity-and-afk). A reload applies it. |
| `idle-after` | `5m` | For the internal AFK check: idle time before a player counts as AFK. |
| `activity-flush` | `30s` | How often active time is written to the database. A crash loses at most this much. Read at start. |

### groups

How the LuckPerms groups look. Civics creates each group **only if it does not exist yet**, with this prefix and weight. After that, change the group in LuckPerms itself (`/lp group civics_leader meta ...`). Editing these keys later does not change a group that already exists.

| Key | Default |
|---|---|
| `groups.leader.prefix` | `"&6[President] "` |
| `groups.leader.weight` | `100` |
| `groups.police.prefix` | `"&9[Police] "` |
| `groups.police.weight` | `80` |
| `groups.judge.prefix` | `"&5[Judge] "` |
| `groups.judge.weight` | `90` |

Group membership follows Civics. Civics adds and removes office holders, and at every start it corrects any membership that drifted. Powers never come from the groups: Civics checks its own records. Give the groups extra permissions or chat formatting if you like.

## charter.yml

The charter holds the limits of the constitution. Only the server owner should change it.

| Key | Default | Meaning |
|---|---|---|
| `max-police` | `2` | The most Police the Leader may appoint. |
| `term` | `14d` | How long a Leader's term runs, counted from taking office. |
| `nominations` | `48h` | How long nominations stay open. |
| `voting` | `72h` | How long voting stays open. |
| `runoff` | `24h` | How long a runoff vote lasts after a tie for first place. |
| `turnout-extension` | `24h` | How much longer voting runs (once) when fewer than `min-turnout` votes were cast. |
| `max-flat-tax` | `20` | The highest flat tax per period the Leader may set. |
| `max-wealth-tax` | `5` | The highest wealth tax, in percent with at most two decimals (`2.5` means 2.50%). |
| `max-bank-fee` | `10` | The highest bank fee, in percent with at most two decimals. |
| `max-salary` | `50` | The highest salary per office per period. |
| `leader-self-grant` | `false` | Whether the Leader may grant treasury money to themself. |

Lowering a money cap below a rate that is already set limits that rate to the new cap for every period not yet closed, and announces it to all citizens at start and after a reload. See [Charter caps](taxes-and-treasury.md#charter-caps).

!!! tip "Testing a whole election quickly"
    Set `nominations: 1m`, `voting: 1m` and `runoff: 1m` in `charter.yml`, then run `/civics admin reload`.
    The new values apply to the next phase that opens. Put the real values back afterwards.

## messages_en.yml

Every line players see. The format is [MiniMessage](https://docs.advntr.dev/minimessage/format.html).

- `<0>`, `<1>`, ... are filled in by Civics: player names, numbers, law titles.
- Text in placeholders is never read as formatting, so a player cannot colour a law title.
- If you remove a key, the shipped English text is shown for it.
