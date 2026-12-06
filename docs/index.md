# Civics

Civics adds an optional, player-run government to a small survival server.
It is a server-side plugin for Paper or Purpur. Java and Bedrock players (through Geyser and Floodgate) use the same menus:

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

## Phase 2: the economy

| Area | What players can do |
|---|---|
| Currency | A currency backed by diamonds ("Credits" by default). Players deposit plain diamonds at a bank block and withdraw them again, paying a bank fee. Balances are private. |
| Payments | Pay anyone who has ever joined, online or offline. |
| Treasury | The Leader sets a flat tax, a wealth tax and the bank fee, pays salaries to the Leader, Judge and Police, and makes grants with a written reason. Every treasury movement is public. |
| Debt | An unpaid flat tax becomes a debt. Money a debtor receives repays it first; a debtor cannot leave citizenship. |
| Activity | Only citizens who were active for long enough in a period are taxed or paid. AFK time does not count; on Purpur, Civics uses Purpur's own AFK status. |
| Other plugins | With VaultUnlocked (2.x), shops and other plugins use the same balances. Classic Vault alone is not enough. |

The economy can be switched off (`modules.economy: false`). Balances then stay in the database untouched and the money menus and commands disappear.

There are still **no arrests and no jail**. Those come in phase 3. Menu entries for them are left out; they are not greyed out.

Every deadline is stored as a real-world time. Deadlines that pass while the server is down are resolved when it starts again, in order. The same holds for tax periods.

## Where to go next

1. [Install](install.md) the plugin and LuckPerms.
2. Check the [configuration](configuration.md) and the charter.
3. Set up the [Town Hall and the law lectern](town-hall-and-lectern.md).
4. Open [the first election](first-election.md).
5. Set a bank block and read [Bank and money](bank-and-money.md) and [Taxes and treasury](taxes-and-treasury.md).
