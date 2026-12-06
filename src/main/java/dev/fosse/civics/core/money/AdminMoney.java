package dev.fosse.civics.core.money;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import java.util.UUID;

/**
 * Admin-only money overrides: mint or burn on a player or the Treasury, and the exchange rate while the economy is
 * empty. Every change is marked ADMIN_MINT / ADMIN_BURN in the ledger and put in the public record. A mint is
 * plain: it is never taken by the target's debt.
 */
public final class AdminMoney {
    private final Ledger ledger;
    private final Notifier notifier;

    public AdminMoney(Ledger ledger, DebtService debts, Notifier notifier) {
        this.ledger = ledger;
        this.notifier = notifier;
    }

    /** @param account a player uuid string or "TREASURY"; positive delta mints, negative burns. */
    public Outcome adjust(UUID admin, String account, long delta, String reason) {
        if (reason == null || reason.isBlank()) {
            return Outcome.fail("admin.reason-required");
        }
        if (delta == 0) {
            return Outcome.fail("admin.bad-amount");
        }
        if (Ledger.isSystemAccount(account)) {
            return Outcome.fail("admin.account-refused");
        }
        UUID player = null;
        if (!Ledger.TREASURY.equals(account)) {
            try {
                player = UUID.fromString(account);
            } catch (IllegalArgumentException | NullPointerException e) {
                return Outcome.fail("admin.bad-account");
            }
        }
        if (delta > Ledger.MAX_BALANCE || delta < -Ledger.MAX_BALANCE
            || (delta > 0 && ledger.balance(account) > Ledger.MAX_BALANCE - delta)) {
            return Outcome.fail("admin.amount-too-large", Long.toString(Ledger.MAX_BALANCE));
        }
        String amount = Long.toString(Math.abs(delta));
        if (delta > 0) {
            ledger.mint(account, delta, MoneyType.ADMIN_MINT, admin, reason);
            notifier.record(RecordType.ADMIN, admin, "admin.minted-record", admin.toString(), amount, account, reason);
            if (player != null) {
                notifier.tell(player, "admin.minted-you", amount);
            }
            return Outcome.ok("admin.minted", amount, account);
        }
        if (!ledger.burn(account, -delta, MoneyType.ADMIN_BURN, admin, reason)) {
            return Outcome.fail("admin.burn-too-large");
        }
        notifier.record(RecordType.ADMIN, admin, "admin.burned-record", admin.toString(), amount, account, reason);
        if (player != null) {
            notifier.tell(player, "admin.burned-you", amount);
        }
        return Outcome.ok("admin.burned", amount, account);
    }

    public Outcome changeRate(UUID admin, long newRate) {
        if (newRate <= 0) {
            return Outcome.fail("admin.rate-bad");
        }
        if (!ledger.setRate(newRate)) {
            return Outcome.fail("admin.rate-locked");
        }
        notifier.record(RecordType.ADMIN, admin, "admin.rate-changed-record", admin.toString(),
            Long.toString(newRate));
        return Outcome.ok("admin.rate-changed", Long.toString(newRate));
    }
}
