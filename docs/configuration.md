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

!!! tip "Testing a whole election quickly"
    Set `nominations: 1m`, `voting: 1m` and `runoff: 1m` in `charter.yml`, then run `/civics admin reload`.
    The new values apply to the next phase that opens. Put the real values back afterwards.

## messages_en.yml

Every line players see. The format is [MiniMessage](https://docs.advntr.dev/minimessage/format.html).

- `<0>`, `<1>`, ... are filled in by Civics: player names, numbers, law titles.
- Text in placeholders is never read as formatting, so a player cannot colour a law title.
- If you remove a key, the shipped English text is shown for it.
