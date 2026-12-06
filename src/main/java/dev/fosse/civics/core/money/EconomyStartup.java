package dev.fosse.civics.core.money;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.core.tax.TaxService;
import java.util.function.Supplier;

/**
 * The economy's startup steps, in this order: the ledger learns the current period; missed periods are closed
 * (before any other ledger write, E§6.3); a Charter cap that limits a stored rate is announced; the books are audited
 * (E§2.3: a mismatch is logged as an error and written to the public record, the server keeps running); a configured
 * exchange rate that differs from the locked one is warned about (E§2.4).
 */
public final class EconomyStartup {
    private EconomyStartup() {}

    /** The server log, by severity. */
    public interface Log {
        void info(String message);

        void warn(String message);

        void error(String message);
    }

    /** @return the audit, so the caller can see whether it passed */
    public static Ledger.Audit run(Ledger ledger, TaxService tax, PeriodCloser closer, Notifier notifier,
                                   Supplier<Settings> settings, Log log) {
        ledger.setPeriod(tax.currentPeriod());
        closer.processDue();
        tax.announceClamps();
        Ledger.Audit audit = ledger.audit();
        if (audit.ok()) {
            log.info("Civics money audit passed: " + audit.balances() + " units in circulation.");
        } else {
            long backed = audit.minted() - audit.burned();
            log.error("Civics money audit FAILED: balances add up to " + audit.balances()
                + " but minted minus burned is " + backed + ". Admins are warned at login.");
        }
        if (ledger.rememberAudit(audit)) { // the public record gets a mismatch once, not at every start
            notifier.record(RecordType.ADMIN, null, "admin.audit-mismatch-record",
                String.valueOf(audit.balances()), String.valueOf(audit.minted() - audit.burned()));
        }
        warnIfRateDiffers(ledger, settings, log);
        return audit;
    }

    /** E§2.4: a configured rate that differs from the locked one is ignored, with a warning. Also run on reload. */
    public static void warnIfRateDiffers(Ledger ledger, Supplier<Settings> settings, Log log) {
        long locked = ledger.rate();
        long configured = settings.get().economy().rate();
        if (locked > 0 && locked != configured) {
            log.warn("config.yml sets the exchange rate to " + configured + " but " + locked
                + " per diamond is locked in and still applies. Use /civics admin rate while every balance is zero.");
        }
    }
}
