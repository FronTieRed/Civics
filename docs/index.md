# Civics

Civics adds an optional, player-run government to a small survival server.
It is a server-side Paper plugin. Java and Bedrock players (through Geyser and Floodgate) use the same menus:

- Java players get chest menus and a chat prompt for text.
- Bedrock players get native forms.

Nobody needs a client mod or a resource pack.

## Phase 1: what this version does

| Area | What players can do |
|---|---|
| Citizenship | Become a citizen, or leave. After leaving there is a rejoin cooldown. An admin can flag a player as an alt; alts cannot vote or stand. |
| Elections | The cycle runs on deadlines: nominations, then voting, a runoff on a tie, and a term. Citizens can stand with a statement, withdraw, vote (each vote ends in a confirm screen) and read the results. A recall petition can remove the Leader early. |
| Offices | The elected Leader (the title is configurable, "President" by default) appoints and dismisses Police and a Judge. Every office holder is mirrored into a LuckPerms group. |
| Laws | The Leader enacts and repeals laws. A new law is pending for a notice period, then it is in force. The law book can be read in the menu, with `/civics laws`, and on a lectern in the Town Hall. |
| Inbox and record | Messages for offline players wait in an inbox. Elections, laws and admin actions go into a public record. |
| Admin | Set the Town Hall and the law lectern, open the first election, flag alts, pause and resume, reload the configuration. |

Phase 1 has **no money, no arrests and no jail**. Those come in later phases. Menu entries for them are left out; they are not greyed out.

Every deadline is stored as a real-world time. Deadlines that pass while the server is down are resolved when it starts again, in order.

## Where to go next

1. [Install](install.md) the plugin and LuckPerms.
2. Check the [configuration](configuration.md) and the charter.
3. Set up the [Town Hall and the law lectern](town-hall-and-lectern.md).
4. Open [the first election](first-election.md).
