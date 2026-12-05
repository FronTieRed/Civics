package dev.fosse.civics.core.money;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.UUID;

/**
 * Player-to-player payments. Outcomes and messages carry only the amount and the other party, never a balance or
 * debt: balances are private and debt is visible to the debtor, Police and the Leader only.
 */
public final class PaymentService {
    private final DebtService debts;
    private final PlayerDirectory directory;
    private final Notifier notifier;

    public PaymentService(Ledger ledger, DebtService debts, PlayerDirectory directory, Notifier notifier) {
        this.debts = debts;
        this.directory = directory;
        this.notifier = notifier;
    }

    public Outcome pay(UUID from, UUID to, long amount) {
        if (amount <= 0) {
            return Outcome.fail("money.bad-amount");
        }
        if (from.equals(to)) {
            return Outcome.fail("money.pay-self");
        }
        if (directory.lastSeen(to).isEmpty()) {
            return Outcome.fail("money.pay-unknown");
        }
        if (!debts.credit(Ledger.account(from), to, amount, MoneyType.PAYMENT, from, "payment")) {
            return Outcome.fail("money.insufficient");
        }
        notifier.tell(to, "money.received", Long.toString(amount), from.toString());
        return Outcome.ok("money.paid", Long.toString(amount), to.toString());
    }
}
