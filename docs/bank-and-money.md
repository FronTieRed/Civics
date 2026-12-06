# Bank and money

Phase 2 adds a currency backed by diamonds. Players bring diamonds to a bank and get money for them, pay each other, and take diamonds out again. The government taxes and pays salaries from a treasury; that side is on [Taxes and treasury](taxes-and-treasury.md).

The currency is called **Credit** / **Credits** by default (`currency-singular` and `currency-plural` in `config.yml`). Amounts are always whole numbers.

Everything here is in the **Bank & money** menu (main menu, after "Law book") and has a command as well. See [Commands and permissions](commands.md#money).

## The exchange rate

One diamond is worth `rate` units, 10 by default.

- The rate is stored in the database the moment the first deposit happens. After that, the `rate` in `config.yml` no longer counts. If you change it anyway, Civics keeps the stored rate, logs a warning at start and on reload, and warns admins when they log in.
- To change the stored rate, use `/civics admin rate <new>`. This only works while **every** balance is zero, including the treasury. Otherwise the money already out there would suddenly be backed by a different number of diamonds.
- The Treasury page in the public record shows the rate in force.

## Bank blocks

A bank is any block an admin marks. There can be as many as you like.

1. Look at the block (within 5 blocks).
2. Run `/civics admin set bank`, or use **Admin → Set / unset bank → Set bank**.

To remove one, look at it and run `/civics admin unset bank` (or **Unset bank** in the same menu). A bank block that is broken, burnt or blown up simply stops being a bank; nothing else happens, and no money is touched.

Right-clicking a bank block (tapping it on Bedrock) opens the Bank & money menu instead of using the block.

**Deposit and Withdraw only work near a bank:** within `bank-reach` blocks (5 by default) of any bank block, in the same world. Away from a bank both buttons stay in the menu, greyed out with "Go to a bank", so Java and Bedrock players see the same list. The commands answer the same way. Balance, Pay and My debt work anywhere.

## Which diamonds count

Only **plain diamonds**: the normal diamond item with nothing added. A renamed diamond, or one with lore or other data, is left alone and never counted, because a withdrawal could not give that exact item back. Diamond blocks are not accepted; craft them back into diamonds first.

Only the main inventory and the hotbar are used. Armour slots and the offhand are never counted, emptied or filled.

## Deposit

**Bank & money → Deposit**, or `/civics deposit [diamonds]`.

1. Pick how many diamonds (at most what you hold; there is an "All" button).
2. The confirm screen shows the diamonds and what you get for them.
3. On **Yes**, Civics checks everything again (you are still at a bank, you still hold the diamonds), takes the diamonds and credits the money.

If you owe a debt, the deposit pays it off first (see [Debt](#debt)).

## Withdraw

**Bank & money → Withdraw**, or `/civics withdraw [diamonds]`.

1. Pick how many diamonds. The most you can pick is what both your balance and your free inventory space allow.
2. The confirm screen shows the diamonds, their value, the **bank fee** and the total that leaves your balance.
3. On **Yes**, Civics checks everything again and gives you the diamonds.

A withdrawal is refused, before anything changes, when:

- your inventory has no room for that many diamonds (free slots and the room left in stacks of plain diamonds both count). **Nothing is ever dropped on the ground.**
- your balance is below the value plus the fee.

### The bank fee

Everyone pays it, citizen or not. The fee is `floor(value × fee %)`, on top of the withdrawal, and goes to the treasury. The Leader sets the percentage, within the Charter cap (`max-bank-fee`); it starts at 0.

The fee that counts is the one in force when you press **Yes**. If the fee (or the rate) changed while the confirm screen was open, nothing is withdrawn: the confirm screen opens again with the new figures, so you never pay a fee you were not shown.

## Pay

**Bank & money → Pay**, or `/civics pay [player] [amount]`.

- You can pay anyone who has ever joined the server, online or offline. Not yourself, at least 1, at most your balance.
- `/civics pay <player> <amount>` takes the name of an online player. For an offline player, type `/civics pay` and pick them from the list.
- Every payment ends in a confirm screen.
- An offline recipient finds the payment in their inbox.

Balances are private. A player only ever sees their own; the payer never sees the recipient's balance. Admins can read any balance (that is not logged) and adjust one (that is logged publicly).

## Debt

A debt appears when a citizen cannot pay the flat tax in full. It is a record of what is owed, not money.

- **Every** credit to a player who owes something pays the debt first, oldest first: deposits, payments received, salaries, grants, and money paid in by other plugins. The player is told how much went to the debt and what is left.
- **My debt** in the bank menu (or `/civics debt`) shows what you owe. **Repay** (or `/civics repay [amount]`) pays some of it from your balance. In practice there is rarely money to repay with, because incoming money already went to the debt first.
- A citizen who owes money **cannot leave citizenship**.
- Debt is never punished by Civics itself. Who can see it: the debtor, the Police and the Leader (`/civics debtors`).

## Interrupted bank actions

The database and the player's saved inventory are two separate files. Civics writes a journal line before it moves any diamonds and settles that line when both sides are done, so a crash in the middle never leaves half a deposit or half a withdrawal.

**If the server stops in the middle** (a crash, a killed process, a power cut), Civics finishes the job the next time that player logs in, before they can do anything else:

- If the diamonds never moved, the action is **cancelled**: nothing changed, and a withdrawal's money is returned. The player sees "did not finish and was cancelled".
- If the diamonds did move, the action is **completed**: the deposit is credited, or the withdrawal is finished. The player sees "has been completed".

A withdrawal that is cancelled gets its full money back. That refund is not taken by a debt, because it never left the player's balance as far as the books are concerned.

**Until then, the bank is closed to that player.** While an interrupted action of theirs is open, every bank button is greyed out with "An interrupted bank action of yours is still open. It is settled when you next log in." Logging out and in again settles it.

### Disputed bank actions

If the saved inventory shows neither the count before nor the count after the action, Civics does not guess. It marks the action **disputed**, moves no money, tells the player that an admin will settle it, and writes a line in the public record, for example:

> Bank action #12 of Alex (deposit, 5 diamonds) was disputed: 3 diamonds found, expected 10 or 5.

This should never happen. If it does:

1. Admins are told when it happens and again every time they log in while a disputed action is open.
2. Look at the player's inventory and the record line, and decide whether the diamonds moved.
3. Settle it in **Admin → Disputed bank actions**, or with `/civics admin journal <id> complete` or `/civics admin journal <id> void`:
    - **complete**: treat it as finished. A deposit is credited; a withdrawal's reserved money is spent and its fee goes to the treasury.
    - **void**: treat it as if it never happened. A deposit credits nothing; a withdrawal's reserved money goes back to the player.
4. If the inventory itself is wrong, fix the items by hand (for example with `/give` or `/clear`). Civics never changes items when it settles a dispute.

Settling is recorded publicly as an admin action.

## Money from other plugins (Vault)

With VaultUnlocked (2.x) installed, Civics registers as the server's economy, so other plugins (shops, jobs, rewards) use the same balances. Classic Vault 1.7 alone is not enough: Civics runs without registering and logs a warning.

- Money another plugin **pays out** to a player comes from the treasury. When the treasury is empty, the payment fails with a clear reason and that plugin decides what to do.
- Money another plugin **takes** from a player goes to the treasury.
- Nothing is created or destroyed this way. Amounts with decimals are refused.
- Only players who have joined the server have an account. A payment to or from anyone else fails with "Unknown player".
- Both kinds of movement are listed in the treasury ledger with the plugin's name.

## Admin: adjusting a balance

`/civics admin balance <player|treasury>` shows a balance. `/civics admin balance <player|treasury> <±amount> <reason>` (or **Admin → Adjust balance**) adds or removes money after a confirm screen. This and the bank are the only two ways money is created or destroyed.

- A removal cannot take more than the balance.
- No adjustment may be larger than 1,000,000,000,000,000 (10^15), or push a balance above it.
- Every adjustment is written to the public record and the treasury ledger, marked as an admin override, with the reason.
- The player is told.
