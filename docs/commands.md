# Commands and permissions

Everything is under `/civics`, alias `/civ`.

- `/civics` on its own opens the main menu.
- A subcommand typed without its argument opens the matching picker menu. For example, `/civics gov dismiss` lists the officers. Bedrock players, who get no name suggestions, can reach everything this way.
- Commands that finish an irreversible action (vote, leave, resign, appoint, dismiss, enact, repeal) still end in a confirm screen.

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

### Admin (`civics.admin`)

| Command | What it does | Console |
|---|---|---|
| `/civics admin` | Admin menu. | no |
| `/civics admin set townhall` | Make the block you look at the Town Hall. | no |
| `/civics admin set lectern` | Make the lectern you look at the law lectern. | no |
| `/civics admin election open` | Open the very first election (confirm). | no |
| `/civics admin alt [player] [on\|off]` | Flag or unflag an alt account (picker without arguments). | no |
| `/civics admin pause` / `resume` | Set or clear the pause flag (confirm). In phase 1 nothing is frozen by it yet, and elections keep running. | no |
| `/civics admin reload` | Re-read `config.yml`, `charter.yml` and `messages_en.yml`. | yes |

Player arguments use the vanilla player selector: the name of an online player, or a selector such as `@p` that matches exactly one player. To pick an offline player, leave the argument out and use the picker menu.
