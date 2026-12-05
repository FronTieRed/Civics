# Commands and permissions

Everything is under `/civics`, alias `/civ`.

- `/civics` on its own opens the main menu.
- A subcommand typed without its argument opens the matching picker menu. For example, `/civics gov dismiss` lists the officers. Bedrock players, who get no name suggestions, can reach everything this way.
- Commands that finish an irreversible action (vote, leave, resign, appoint, dismiss, enact, repeal, and every money movement) still end in a confirm screen.
- The money commands exist only while the economy is on (`modules.economy`). With it off they are not registered at all.

## Permissions

| Permission | Default | Grants |
|---|---|---|
| `civics.use` | everyone | Reserved. Phase 1 does not check it: every player can use the menus and the non-admin commands. |
| `civics.admin` | op | The `/civics admin ...` commands and the Admin menu. |

Office powers (Leader, Police, Judge) do **not** come from permissions. Civics checks its own records. The LuckPerms groups `civics_leader`, `civics_police` and `civics_judge` only mirror who holds which office.

## Command tree

"Console" means the command also works from the server console, which gets text instead of a menu.

### Everyone

| Command | What it does | Console |
|---|---|---|
| `/civics` | Open the main menu. | no |
| `/civics help` | List the commands (the admin line only for admins). | yes |
| `/civics status` | Your citizenship, the Leader, the election phase and your unread inbox count. | yes |
| `/civics citizen` | Citizenship menu. | no |
| `/civics citizen join` | Become a citizen. | no |
| `/civics citizen leave` | Leave citizenship (confirm). | no |
| `/civics election` | Elections menu. | no |
| `/civics election status` | The current election. | yes |
| `/civics election stand` | Stand as candidate: asks for your statement. | no |
| `/civics election withdraw` | Withdraw your candidacy (confirm). | no |
| `/civics election vote` | Open the ballot. | no |
| `/civics election results` | The latest results. | yes |
| `/civics election recall` | Elections menu (recall options). | no |
| `/civics election recall start` | Start a recall petition and sign it (confirm). | no |
| `/civics election recall sign` | Sign the open recall petition (confirm). | no |
| `/civics laws` | The law book. | yes |
| `/civics law [number]` | One law, or the law menu without a number. | with a number |
| `/civics records` | Public record menu. | no |
| `/civics records laws\|elections\|admin` | One part of the public record. | yes |
| `/civics inbox` | Your inbox. | no |

### Money

| Command | What it does | Console |
|---|---|---|
| `/civics balance` | Your balance. | no |
| `/civics pay [player] [amount]` | Pay someone (confirm). Without a player, a list of everyone who has ever joined, offline players included. | no |
| `/civics deposit [diamonds]` | Deposit plain diamonds (confirm). Only near a bank. | no |
| `/civics withdraw [diamonds]` | Withdraw diamonds, plus the bank fee (confirm). Only near a bank, and only with room in your inventory. | no |
| `/civics debt` | Your debt. | no |
| `/civics repay [amount]` | Repay some of your debt from your balance (confirm). | no |
| `/civics treasury` | Treasury balance, exchange rate, the rates now and any pending change. | yes |
| `/civics ledger` | The public treasury ledger. | yes |
| `/civics debtors` | Who owes what. Police and the Leader only. | no |

### Leader

These commands show to everyone, but only the Leader can use them. Anyone else is told why.

| Command | What it does |
|---|---|
| `/civics gov` | Government menu. |
| `/civics gov appoint police\|judge [player]` | Appoint an officer (picker without a player; confirm). |
| `/civics gov dismiss [player]` | Dismiss an officer (picker without a player; confirm). |
| `/civics gov law enact` | Enact a law: title, text, then confirm. |
| `/civics gov law repeal [number]` | Repeal a law (picker without a number; confirm). |
| `/civics gov resign` | Resign as Leader (confirm). |
| `/civics gov tax` | Set the flat tax, wealth tax and bank fee (confirm). Economy only. |
| `/civics gov salary` | Set the Leader, Judge and Police salaries (confirm). Economy only. |
| `/civics gov grant [player] [amount]` | Grant treasury money with a written reason (picker without a player; the reason is asked next; confirm). Economy only. |

### Admin (`civics.admin`)

| Command | What it does | Console |
|---|---|---|
| `/civics admin` | Admin menu. | no |
| `/civics admin set townhall` | Make the block you look at the Town Hall. | no |
| `/civics admin set lectern` | Make the lectern you look at the law lectern. | no |
| `/civics admin election open` | Open the very first election (confirm). | no |
| `/civics admin alt [player] [on\|off]` | Flag or unflag an alt account (picker without arguments). | no |
| `/civics admin pause` / `resume` | Pause or resume (confirm). A pause stops active time from being counted and tax periods from closing; on resume, period boundaries move by the paused time. Elections, the bank, payments and Vault keep working. | no |
| `/civics admin reload` | Re-read `config.yml`, `charter.yml` and `messages_en.yml`, choose the AFK source again and announce any Charter cap that limits a stored rate. | yes |
| `/civics admin set bank` | Make the block you look at a bank. Economy only. | no |
| `/civics admin unset bank` | Stop the block you look at being a bank. Economy only. | no |
| `/civics admin balance` | Adjust-balance menu: the Treasury and every known player. Economy only. | no |
| `/civics admin balance <player\|treasury>` | Show a balance (not logged). Economy only. | yes |
| `/civics admin balance <player\|treasury> <±amount> <reason>` | Add (positive) or remove (negative) money (confirm). Recorded publicly as an admin override. Without a reason, the adjustment screen opens. Economy only. | no |
| `/civics admin journal [id] [complete\|void]` | Settle a disputed bank action (list without an id; confirm). Economy only. | no |
| `/civics admin rate [new]` | Show the exchange rate, or change it (confirm). Only while every balance is zero. Economy only. | show only |

Player arguments use the vanilla player selector: the name of an online player, or a selector such as `@p` that matches exactly one player. To pick an offline player, leave the argument out and use the picker menu.
