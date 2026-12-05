# Crossplay check, phase 1

This page is a checklist. Run it by hand on a real server with Geyser and Floodgate in `plugins/` and with real clients, then tick the boxes and note what you saw. Automated tests cannot cover it: they do not run a Bedrock client.

Run each row on three clients:

- **Java**;
- **Bedrock** on Windows or mobile;
- **PlayStation**.

Leave a box empty until you have seen the row work on that client.

**Setup:** Paper 26.3, LuckPerms, Geyser-Spigot and Floodgate-Spigot, Civics.

- The console shows `Civics enabled with Bedrock forms (Floodgate)`, followed by `, economy on.` or `, economy off.`
- A Town Hall and a law lectern are set.
- For quick elections, set `nominations: 1m`, `voting: 1m` and `runoff: 1m` in `charter.yml`, then run `/civics admin reload`.

## Design matrix rows covered by phase 1

| Row | Java | Bedrock (Windows / mobile) | PlayStation | Notes |
|---|---|---|---|---|
| Join citizenship (menu and `/civics citizen join`) | [ ] | [ ] | [ ] | |
| Leave citizenship (ends in a confirm screen) | [ ] | [ ] | [ ] | |
| Stand with a statement (Java: chat prompt, `cancel` works; Bedrock: form input) | [ ] | [ ] | [ ] | |
| Vote and confirm (a single candidate gives a Yes/No ballot) | [ ] | [ ] | [ ] | |
| Read a law in the menu (Java: book; Bedrock: form with Back) | [ ] | [ ] | [ ] | |
| Read the lectern book | [ ] | [ ] | [ ] | |
| Break the law lectern in survival: only the lectern drops, no book; placing it back gives a fresh book on it | [ ] | [ ] | [ ] | |
| Enact a law with long text (Java: several chat lines, then `done`; Bedrock: one input field) | [ ] | [ ] | [ ] | |
| Inbox at login: the hint line appears, and `/civics inbox` shows the messages | [ ] | [ ] | [ ] | |
| Every command by typing, including a `.`-prefixed (Bedrock) player name, for example `/civics gov appoint police .Name` | [ ] | [ ] | [ ] | |
| Right-click / tap the Town Hall block opens the main menu | [ ] | [ ] | [ ] | |
| Commands without arguments open the picker (for example `/civics gov dismiss`) | [ ] | [ ] | [ ] | |

Rows of the design matrix that belong to later phases are not part of phase 1. The bank and pay rows are on [Crossplay check, phase 2](crossplay-check-phase-2.md); arrest, cases, sentences, escape routes and release come with phase 3.

## Must be checked on a real Bedrock client

These come from the design's "must be checked on a real Bedrock client" list, limited to what phase 1 has: forms and the lectern.

| Check | Bedrock (Windows / mobile) | PlayStation | What you saw |
|---|---|---|---|
| Lectern book is readable | [ ] | [ ] | |
| Lectern book cannot be taken (the take button does nothing; the book stays) | [ ] | [ ] | |
| Form limits: the longest button label is shown in full (try a long law title, up to 40 characters) | [ ] | [ ] | |
| Form limits: a long body text scrolls and is readable (a law of 1,500 characters) | [ ] | [ ] | |
| Form limits: the input length (statement up to 200 characters, law text up to 1,500) | [ ] | [ ] | |
| Form limits: how many buttons fit before scrolling breaks (a picker with many citizens) | [ ] | [ ] | |
| A form opened while a chest or another form is open (for example, a command typed while a menu is open) | [ ] | [ ] | |
| On-screen keyboard works in form inputs | n/a | [ ] | |
| Form scrolling with the controller | n/a | [ ] | |

## Result

| Client | Tested by | Date | Version (Geyser / Floodgate / client) | Outcome |
|---|---|---|---|---|
| Java | | | | |
| Bedrock (Windows / mobile) | | | | |
| PlayStation | | | | |

Report anything that fails with the row name, the client, and what happened.
