# Install

## Requirements

| Software | Needed | Notes |
|---|---|---|
| Purpur or Paper 26.3 | yes | Civics is built against `paper-api 26.3` and runs on Paper and on Purpur, which includes the whole Paper API. On Purpur it uses Purpur's AFK status (see [Activity and AFK](taxes-and-treasury.md#activity-and-afk)). Spigot and Folia are not supported. |
| Java 25 | yes | Paper 26.3 needs it anyway. |
| LuckPerms (Bukkit) | **yes** | Civics will not start without it (`depend: [LuckPerms]`). It creates the groups `civics_leader`, `civics_police` and `civics_judge`. |
| Geyser and Floodgate | optional | Needed for Bedrock players. When Floodgate is installed, Bedrock players get native forms instead of chest menus. Without it, everyone gets chest menus. |
| Vault or VaultUnlocked | optional | Lets other plugins (shops, jobs, rewards) use Civics balances. Civics registers as the economy provider for both the current VaultUnlocked interface and the older Vault one. Without it, the economy works on its own. |

Civics stores its data in SQLite. Paper ships the SQLite driver, so nothing else is needed.

## Steps

1. Stop the server.
2. Put `Civics-<version>.jar` and the LuckPerms Bukkit jar in `plugins/`.
   For Bedrock players, also add Geyser-Spigot and Floodgate-Spigot. For other plugins to share the balances, add VaultUnlocked.
3. Start the server. On the first start Civics creates `plugins/Civics/`, which holds:
    - `config.yml`: general settings;
    - `charter.yml`: the charter limits, which only the owner should change;
    - `messages_en.yml`: every text players see;
    - `civics.db`: the database.
4. Check the console. The last Civics line is `Civics enabled, economy on.`, or `Civics enabled with Bedrock forms (Floodgate), economy on.` with Floodgate installed. With the economy on, these lines come before it:
    - the AFK source and its timeout (see [Activity and AFK](taxes-and-treasury.md#activity-and-afk)): `AFK source in use: Purpur (idle timeout 10 min)` or `AFK source in use: internal (5 min)`, or on Purpur with no idle timeout set `Purpur idle timeout is 0, using internal (5 min)`;
    - `Civics money audit passed: ...` (see [the money audit](taxes-and-treasury.md#the-money-audit));
    - `Civics registered as the Vault economy provider.` when Vault or VaultUnlocked is installed.
5. Run `lp listgroups`. The list should include `civics_leader`, `civics_police` and `civics_judge`.

Then set up the [Town Hall and the law lectern](town-hall-and-lectern.md), open [the first election](first-election.md) and set a [bank block](bank-and-money.md#bank-blocks).

## Upgrading

Stop the server, replace the jar and start it again. The database is migrated automatically.

New message keys show the shipped English text until you add them to your own `messages_en.yml`.

## Backups

Back up `plugins/Civics/civics.db` while the server is stopped. The database runs in WAL mode, so a copy taken while the server runs also needs the `civics.db-wal` file next to it.
