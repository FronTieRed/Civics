package dev.fosse.civics.core.treasury;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.Amounts;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Grants (E§5): the Leader pays any known player from the treasury with a written reason. Not to themself unless the
 * Charter allows it; nothing at all while the office is vacant. A grant is a credit, so it repays debt first.
 */
public final class GrantService {
    private final DebtService debts;
    private final OfficeService offices;
    private final PlayerDirectory directory;
    private final Supplier<Settings> settings;
    private final Notifier notifier;

    public GrantService(Ledger ledger, DebtService debts, OfficeService offices, PlayerDirectory directory,
                        Supplier<Settings> settings, Notifier notifier) {
        this.debts = debts;
        this.offices = offices;
        this.directory = directory;
        this.settings = settings;
        this.notifier = notifier;
    }

    public Outcome grant(UUID leader, UUID to, long amount, String reason) {
        if (!offices.leader().filter(leader::equals).isPresent()) {
            return Outcome.fail("office.not-leader");
        }
        if (amount <= 0) {
            return Outcome.fail("money.bad-amount");
        }
        if (reason == null || reason.isBlank()) {
            return Outcome.fail("grant.reason-required");
        }
        String why = reason.strip();
        if (leader.equals(to) && !settings.get().economy().leaderSelfGrant()) {
            return Outcome.fail("grant.self-forbidden");
        }
        if (directory.lastSeen(to).isEmpty()) {
            return Outcome.fail("money.pay-unknown");
        }
        if (!debts.credit(Ledger.TREASURY, to, amount, MoneyType.GRANT, leader, why)) {
            return Outcome.fail("grant.treasury-short");
        }
        String sum = Amounts.format(amount, settings.get().economy());
        notifier.tell(to, "grant.received", sum, why);
        notifier.record(RecordType.LEDGER, leader, "grant.recorded", leader.toString(), to.toString(), sum, why);
        return Outcome.ok("grant.done", sum, to.toString());
    }
}
