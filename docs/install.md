# Install

## Requirements

| Software | Needed | Notes |
|---|---|---|
| Paper 26.3 | yes | Civics is a Paper plugin built against `paper-api 26.3`. Spigot and Folia are not supported. |
| Java 25 | yes | Paper 26.3 needs it anyway. |
| LuckPerms (Bukkit) | **yes** | Civics will not start without it (`depend: [LuckPerms]`). It creates the groups `civics_leader`, `civics_police` and `civics_judge`. |
| Geyser and Floodgate | optional | Needed for Bedrock players. When Floodgate is installed, Bedrock players get native forms instead of chest menus. Without it, everyone gets chest menus. |

Civics stores its data in SQLite. Paper ships the SQLite driver, so nothing else is needed.

## Steps

1. Stop the server.
2. Put `Civics-<version>.jar` and the LuckPerms Bukkit jar in `plugins/`.
   For Bedrock players, also add Geyser-Spigot and Floodgate-Spigot.
3. Start the server. On the first start Civics creates `plugins/Civics/`, which holds:
    - `config.yml`: general settings;
    - `charter.yml`: the charter limits, which only the owner should change;
    - `messages_en.yml`: every text players see;
    - `civics.db`: the database.
4. Check the console for `Civics enabled`. With Floodgate installed the line ends in `with Bedrock forms (Floodgate).`
5. Run `lp listgroups`. The list should include `civics_leader`, `civics_police` and `civics_judge`.

Then set up the [Town Hall and the law lectern](town-hall-and-lectern.md) and open [the first election](first-election.md).

## Upgrading

Stop the server, replace the jar and start it again. The database is migrated automatically.

New message keys show the shipped English text until you add them to your own `messages_en.yml`.

## Backups

Back up `plugins/Civics/civics.db` while the server is stopped. The database runs in WAL mode, so a copy taken while the server runs also needs the `civics.db-wal` file next to it.
