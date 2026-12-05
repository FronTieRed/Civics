# The first election

A fresh server has no Leader and no election. An admin starts the very first cycle. After that the cycle runs by itself: each term ends in a new election.

## Before you start

1. Set up the [Town Hall](town-hall-and-lectern.md), so players have a place to open the menu.
2. Ask everyone who wants to vote to **become a citizen first**:
    - open the menu with `/civics` (or at the Town Hall);
    - choose **Citizenship → Become citizen**;
    - or type `/civics citizen join`.

!!! warning "The voter roll is fixed when nominations open"
    Only citizens at the moment nominations open can vote in that election. Anyone who joins later votes in the next one.

3. Flag known alt accounts (`/civics admin alt <player> on`, or **Admin → Flag alt**). Alts are not on the roll and cannot stand.

## Open it

Run `/civics admin election open` in game, or use **Admin → Open first election**. Confirm with **Yes**.

- This works only while no election exists. Once the first cycle runs, the command answers "An election cycle is already running."
- The console cannot open it; this is an in-game action that ends in a confirm screen.
- The opening is written to the public record (`/civics records admin`).

## What happens next

| Phase | Lasts (charter default) | What players do |
|---|---|---|
| Nominations | `nominations` (48 h) | Citizens stand with a short statement (**Elections → Stand**, or `/civics election stand`) and may withdraw. |
| Voting | `voting` (72 h) | Citizens on the roll vote once (**Elections → Vote**). Every vote ends in a confirm screen, and votes are secret and final. |
| Runoff (on a tie for first place) | `runoff` (24 h) | A new vote between the tied candidates. A tied runoff is settled by a random draw, which is recorded. |
| Term | `term` (14 d) | The winner is Leader and gets the `civics_leader` LuckPerms group. When the term ends, nominations open again. |

Special cases:

- **Only one candidate:** the vote is yes/no. If the candidate is not confirmed, nominations reopen after `reopen-after-no-candidates`.
- **Nobody stands, or nobody votes:** nominations reopen after `reopen-after-no-candidates` (7 days).
- **Low turnout:** if fewer than `min-turnout` votes were cast (capped at the size of the roll), voting is extended once by `turnout-extension`.
- **Leader leaves, resigns, is recalled or is absent for `leader-absent`:** the office is vacant and a new election opens.

Every step is announced in chat. Players who are offline find it in their inbox: they get a hint at login, and `/civics inbox` shows it. Results also go into the public record (`/civics records elections`).

## Downtime

Deadlines are real-world times. If the server is down when a deadline passes, Civics resolves it at the next start, before anyone can act. The result is announced then, and stored in the inbox of citizens who are offline.

## A quick test run

To see a whole cycle in a few minutes:

1. Set `nominations: 1m`, `voting: 1m` and `runoff: 1m` in `charter.yml`.
2. Run `/civics admin reload`.
3. Run `/civics admin election open`, stand, and vote.
4. Watch the result. `/lp user <name> info` then lists `civics_leader` for the winner.
5. Put the real values back and reload again.

The new durations apply to the next phase that opens. A phase that is already running keeps its deadline.
