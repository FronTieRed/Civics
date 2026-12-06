# Crossplay check, phase 2

This page is a checklist for the bank and the treasury. Run it by hand on a real server with Geyser and Floodgate and with real clients, then tick the boxes and note what you saw. Automated tests cannot cover it: they do not run a Bedrock client.

Run each row on three clients:

- **Java**;
- **Bedrock** on Windows or mobile;
- **PlayStation**.

Leave a box empty until you have seen the row work on that client.

**Setup:** Purpur (or Paper) 26.3, LuckPerms, Geyser-Spigot and Floodgate-Spigot, Civics. VaultUnlocked is not needed for this check, and neither is classic Vault.

- The console shows `Civics enabled with Bedrock forms (Floodgate), economy on.`
- A bank block is set (`/civics admin set bank` while looking at it).
- Each test player holds some plain diamonds. Give one of them a renamed diamond as well.
- For a quick tax period, use a **throwaway server and database** only. Set `tax-period: 2m` (and, if you like, `tax-anchor`) in `config.yml` **before the first start with the economy on**, and never change it back on that database. Changing the period on a server that already uses the economy renumbers the periods; see the warning on [Taxes and treasury](taxes-and-treasury.md#tax-periods).

## Server start

These rows need the server console only, not a client.

| Row | Done | Notes |
|---|---|---|
| Starts without Vault installed: the console shows `Civics enabled ..., economy on.` and no Vault line | [ ] | |
| Starts with classic Vault 1.7 only: Civics enables and logs `Vault provider not registered: VaultUnlocked 2.x required` | [ ] | |
| Starts with VaultUnlocked: the console shows `Civics registered as the Vault economy provider.` | [ ] | |

## Bank and payments

| Row | Java | Bedrock (Windows / mobile) | PlayStation | Notes |
|---|---|---|---|---|
| Right-click / tap the bank block opens Bank & money (the block is not used) | [ ] | [ ] | [ ] | |
| Away from a bank, Deposit and Withdraw are shown greyed out with "Go to a bank"; `/civics deposit 1` is refused | [ ] | [ ] | [ ] | |
| Deposit some diamonds: amount, confirm screen, balance goes up, the renamed diamond stays | [ ] | [ ] | [ ] | |
| Deposit with the "All" button | [ ] | [ ] | [ ] | |
| Withdraw with a full inventory is refused before anything changes, and nothing is dropped | [ ] | [ ] | [ ] | |
| Withdraw with a bank fee set: the confirm screen shows amount, fee and total; the balance drops by the total | [ ] | [ ] | [ ] | |
| Pay an offline player (`/civics pay`, pick them from the list): they find it in their inbox at next login | [ ] | [ ] | [ ] | |
| `/civics pay <player> <amount>` to an online player, including a `.`-prefixed Bedrock name | [ ] | [ ] | [ ] | |
| My debt shows the debt after an unpaid flat tax; Repay works when there is money | [ ] | [ ] | [ ] | |

## Amount entry

| Row | Java | Bedrock (Windows / mobile) | PlayStation | Notes |
|---|---|---|---|---|
| Small range (100 steps or fewer, for example depositing a few diamonds): Java − / + buttons, Bedrock slider | [ ] | [ ] | [ ] | |
| Large range (for example paying from a balance above 100): Java chest with −100 −10 −1 value +1 +10 +100 OK; Bedrock typed number | [ ] | [ ] | [ ] | |
| Typed amount with a controller and the on-screen keyboard | n/a | n/a | [ ] | |
| A bad typed amount (letters, 0, more than allowed) is refused and asked again | n/a | [ ] | [ ] | |

## Government

| Row | Java | Bedrock (Windows / mobile) | PlayStation | Notes |
|---|---|---|---|---|
| Leader sets taxes (flat, wealth %, fee %) with sliders / buttons, then confirms; the change is announced | [ ] | [ ] | [ ] | |
| Leader sets the three salaries | [ ] | [ ] | [ ] | |
| Leader makes a grant: player, amount, written reason, confirm | [ ] | [ ] | [ ] | |
| The Treasury page shows the balance, the rates now and the pending change | [ ] | [ ] | [ ] | |
| After a period closes, taxed citizens get one inbox message and the treasury ledger shows the lines | [ ] | [ ] | [ ] | |
| Police see Debtors; an ordinary citizen sees it greyed out | [ ] | [ ] | [ ] | |

## Must be checked on a real Bedrock client

| Check | Bedrock (Windows / mobile) | PlayStation | What you saw |
|---|---|---|---|
| The withdraw confirm text (amount, fee, total) fits and is readable | [ ] | [ ] | |
| A slider reaches both ends of its range (0 and the Charter cap) | [ ] | [ ] | |
| A typed number of six digits or more is accepted | [ ] | [ ] | |
| The pay list with many players scrolls and every name is readable | [ ] | [ ] | |

## Result

| Client | Tested by | Date | Version (Geyser / Floodgate / client) | Outcome |
|---|---|---|---|---|
| Java | | | | |
| Bedrock (Windows / mobile) | | | | |
| PlayStation | | | | |

Report anything that fails with the row name, the client, and what happened.
