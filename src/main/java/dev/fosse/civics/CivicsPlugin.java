package dev.fosse.civics;

import dev.fosse.civics.command.CivicsCommand;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.activity.ActivityTracker;
import dev.fosse.civics.core.activity.AfkSelection;
import dev.fosse.civics.core.activity.AfkSource;
import dev.fosse.civics.core.activity.IdleAfkSource;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.money.PublicLedger;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.core.tax.PeriodCloser;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
import dev.fosse.civics.hook.floodgate.FloodgateHook;
import dev.fosse.civics.hook.luckperms.LuckPermsGroupSync;
import dev.fosse.civics.hook.vault.VaultEconomy;
import dev.fosse.civics.hook.vault.VaultHook;
import dev.fosse.civics.platform.BankBlocks;
import dev.fosse.civics.platform.BukkitInventoryPort;
import dev.fosse.civics.platform.BukkitOnlineView;
import dev.fosse.civics.platform.CivicsConfig;
import dev.fosse.civics.platform.IdleListener;
import dev.fosse.civics.platform.LawLectern;
import dev.fosse.civics.platform.Listeners;
import dev.fosse.civics.platform.PurpurAfkSource;
import dev.fosse.civics.platform.Ticker;
import dev.fosse.civics.platform.Ticker.Job;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.Migrations;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Renderer;
import dev.fosse.civics.ui.UiText;
import dev.fosse.civics.ui.chest.ChatPrompt;
import dev.fosse.civics.ui.chest.ChestRenderer;
import dev.fosse.civics.ui.form.FormRenderer;
import dev.fosse.civics.ui.screens.Ctx;
import dev.fosse.civics.ui.screens.Money;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wires the services together. Order matters: configuration, database, services, then the startup run of every
 * overdue deadline ({@code processDue}) before anything can use the services, then menus, listeners, the command
 * and the once-a-second {@link Ticker}.
 *
 * <p>With the economy module on ({@code modules.economy}, read at start) the money services are built too: the
 * missed tax periods are closed before any other ledger write, the books are audited, and the activity counter and
 * the period closer join the ticker. With it off nothing of the economy is built or registered and the stored
 * balances stay untouched (E§11). Switching the module on or off needs a restart.
 */
public final class CivicsPlugin extends JavaPlugin {
    private CivicsConfig config;
    private Database db;
    private CitizenshipService citizenship;
    private Ticker ticker;
    private ChestRenderer chest;
    private ChatPrompt prompt;
    private ActivityTracker activity;
    /** The AFK source in use; chosen at enable and again on every reload. */
    private final AtomicReference<AfkSource> afk = new AtomicReference<>();

    @Override
    public void onEnable() {
        try {
            enable();
        } catch (RuntimeException e) {
            getLogger().log(Level.SEVERE, "Civics could not start and is disabled: " + e.getMessage(), e);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    /** The economy services, built only while the module is on. */
    private record Economy(Ledger ledger, DebtService debts, TaxService tax, PeriodCloser closer, BankService bank,
                           Money money) {}

    private void enable() {
        config = new CivicsConfig(getDataFolder().toPath(), this::getResource);
        config.load();

        db = Database.open(getDataFolder().toPath().resolve("civics.db"));
        db.onAfterCommitError(e -> getLogger().log(Level.SEVERE, "Civics: a message or group update failed", e));
        Migrations.apply(db);
        Clock clock = Clock.systemUTC();

        PlayerDirectory directory = new PlayerDirectory(db, clock);
        BukkitOnlineView onlineView = new BukkitOnlineView(this, directory, config.messages());
        getServer().getPluginManager().registerEvents(onlineView, this);
        StoredNotifier notifier = new StoredNotifier(db, clock, onlineView, () -> citizenship.citizens());
        citizenship = new CitizenshipService(db, clock, config::settings, notifier);
        LuckPerms luckPerms = LuckPermsProvider.get();
        LuckPermsGroupSync groupSync = new LuckPermsGroupSync(luckPerms, config.groups(), getLogger());
        OfficeService offices = new OfficeService(db, clock, config::settings, citizenship, notifier, groupSync);
        ElectionService elections = new ElectionService(db, clock, config::settings, citizenship, offices, directory,
            notifier, new SecureRandom());
        LawService laws = new LawService(db, clock, config::settings, offices, notifier);
        PauseService pause = new PauseService(db, clock, notifier);
        Locations locations = new Locations(db, notifier);

        // Internal AFK: always fed (cheap), so switching afk-source to internal needs no restart.
        IdleAfkSource idle = new IdleAfkSource(clock, () -> config.settings().economy().idleAfter());
        getServer().getPluginManager().registerEvents(new IdleListener(idle), this);
        // Always listening, so a bank block broken while the module is off still stops being a bank.
        BankBlocks banks = new BankBlocks(db, config::settings);
        getServer().getPluginManager().registerEvents(banks, this);

        // Startup resolution: every deadline that passed while the server was down, before anyone can act.
        elections.processDue();
        laws.processDue();

        Economy economy = null;
        if (config.settings().economyEnabled()) {
            economy = economy(clock, directory, notifier, offices, pause, banks, idle);
        }

        // Group membership is only reliable once the groups exist; then mirror the stored office holders.
        groupSync.ready().whenComplete((ok, error) -> getServer().getScheduler().runTask(this,
            () -> groupSync.reconcile(offices.holders())));

        UiText text = config.messages()::plain;
        prompt = new ChatPrompt(this, text, config::settings);
        chest = new ChestRenderer(this, text, prompt);
        Renderer form = null;
        if (FloodgateHook.present()) {
            form = FormRenderer.forServer(this, text);
        }
        Menus menus = new Menus(chest, form, FloodgateHook.detector());

        Economy econ = economy;
        Runnable reload = () -> {
            config.load();
            if (econ != null) {
                afk.set(chooseAfk(idle));
                econ.tax().announceClamps();
                warnIfRateDiffers(econ.ledger());
            }
        };
        Ctx ctx = new Ctx(config::settings, clock, citizenship, offices, elections, laws, pause, locations,
            directory, notifier, config.messages(), menus, reload, econ == null ? null : econ.money());

        LawLectern lectern = new LawLectern(this, laws, locations, clock, text, getLogger());
        getServer().getPluginManager().registerEvents(new Listeners(ctx, this::flushActivity), this);
        getServer().getPluginManager().registerEvents(lectern, this);
        CivicsCommand.register(this, ctx);

        if (econ != null) {
            econ.bank().onDispute(e -> getServer().getOnlinePlayers().stream().filter(Ctx::isAdmin)
                .forEach(admin -> ctx.tell(admin, "bank.disputed-alert", String.valueOf(e.id()),
                    e.player().toString())));
        }

        for (Player p : getServer().getOnlinePlayers()) { // a reload with players online
            directory.seen(p.getUniqueId(), p.getName());
            if (econ != null) { // they did not join, so recovery has not run for them yet
                try {
                    econ.bank().recover(p.getUniqueId(), new BukkitInventoryPort(p));
                } catch (RuntimeException e) {
                    getLogger().log(Level.SEVERE, "Civics: recovering the bank action of " + p.getName()
                        + " failed; it stays open until their next login", e);
                }
            }
        }

        List<Job> jobs = new ArrayList<>(List.of(
            new Job("elections", 1, elections::processDue),
            new Job("laws", 1, laws::processDue),
            new Job("lectern", 1, lectern::refresh),
            // An online Leader is never "absent": last seen is bumped for everyone online.
            new Job("seen", 60, () -> getServer().getOnlinePlayers()
                .forEach(p -> directory.seen(p.getUniqueId(), p.getName()))),
            new Job("inbox purge", 3600, () -> notifier.purge(config.settings().inboxRetention()))));
        if (econ != null) {
            ActivityTracker tracker = activity;
            int flushEvery = (int) Math.max(1, config.settings().economy().activityFlush().toSeconds());
            // A reload that turns the module off stops counting and collecting until the restart it needs.
            jobs.add(new Job("activity", 1, () -> {
                if (config.settings().economyEnabled()) {
                    tracker.tick(getServer().getOnlinePlayers().stream().map(Player::getUniqueId).toList());
                }
            }));
            jobs.add(new Job("activity flush", flushEvery, tracker::flush));
            jobs.add(new Job("tax close", 1, () -> {
                if (config.settings().economyEnabled()) {
                    econ.closer().processDue();
                }
            }));
        }
        ticker = new Ticker(this, getLogger(), jobs);
        ticker.start();
        getLogger().info("Civics enabled" + (form != null ? " with Bedrock forms (Floodgate)" : "")
            + (econ != null ? ", economy on." : ", economy off."));
    }

    /**
     * Builds the money services and runs their startup steps, in this order: the ledger learns the current period,
     * missed periods are closed (before any other ledger write), the clamps of a lowered Charter cap are announced,
     * the books are audited, and the Vault provider is registered.
     */
    private Economy economy(Clock clock, PlayerDirectory directory, StoredNotifier notifier, OfficeService offices,
                            PauseService pause, BankBlocks banks, IdleAfkSource idle) {
        Ledger ledger = new Ledger(db, clock);
        DebtService debts = new DebtService(db, clock, ledger, notifier);
        citizenship.addBlocker(debts.blocker());
        TaxService tax = new TaxService(db, clock, config::settings, offices, notifier);
        pause.onResume(tax::shiftAnchor);
        afk.set(chooseAfk(idle));
        activity = new ActivityTracker(db, clock, afk::get, pause::paused, tax::currentPeriod);
        PeriodCloser closer = new PeriodCloser(db, config::settings, tax, ledger, debts, activity, citizenship,
            offices, pause, notifier);
        BankService bank = new BankService(db, clock, config::settings, ledger, debts, tax, notifier);

        ledger.setPeriod(tax.currentPeriod());
        closer.processDue();
        tax.announceClamps();
        Ledger.Audit audit = ledger.audit();
        if (audit.ok()) {
            getLogger().info("Civics money audit passed: " + audit.balances() + " units in circulation.");
        } else {
            long backed = audit.minted() - audit.burned();
            getLogger().severe("Civics money audit FAILED: balances add up to " + audit.balances()
                + " but minted minus burned is " + backed + ". Admins are warned at login.");
            notifier.record(RecordType.ADMIN, null, "admin.audit-mismatch-record",
                String.valueOf(audit.balances()), String.valueOf(backed));
        }
        warnIfRateDiffers(ledger);

        if (VaultHook.register(this, new VaultEconomy(ledger, debts, directory, config::settings))) {
            getLogger().info("Civics registered as the Vault economy provider.");
        }

        Money money = new Money(ledger, debts, new PaymentService(ledger, debts, directory, notifier), bank, tax,
            new GrantService(ledger, debts, offices, directory, config::settings, notifier),
            new AdminMoney(ledger, debts, notifier), new PublicLedger(db, directory), banks::near,
            BukkitInventoryPort::new, banks);
        return new Economy(ledger, debts, tax, closer, bank, money);
    }

    /** E§2.4: a configured rate that differs from the locked one is ignored, with a warning. */
    private void warnIfRateDiffers(Ledger ledger) {
        long locked = ledger.rate();
        long configured = config.settings().economy().rate();
        if (locked > 0 && locked != configured) {
            getLogger().warning("config.yml sets the exchange rate to " + configured + " but " + locked
                + " per diamond is locked in and still applies. Use /civics admin rate while every balance is zero.");
        }
    }

    /** E§6.4: Purpur's AFK when the server has it and a timeout is set (in auto mode), else the internal check. */
    private AfkSource chooseAfk(IdleAfkSource idle) {
        Server server = getServer();
        Settings.Economy e = config.settings().economy();
        return AfkSelection.choose(e.afkSource(),
            PurpurAfkSource.findIsAfk(Player.class).map(h -> new PurpurAfkSource(h, server::getPlayer,
                server::getIdleTimeout, msg -> getLogger().warning(msg))),
            server.getIdleTimeout(), idle, new AfkSelection.Log() {
                @Override public void info(String message) {
                    getLogger().info(message);
                }

                @Override public void warn(String message) {
                    getLogger().warning(message);
                }
            });
    }

    private void flushActivity(UUID player) {
        if (activity != null) {
            activity.flush(player);
        }
    }

    @Override
    public void onDisable() {
        if (ticker != null) {
            ticker.stop();
        }
        // Our listeners are gone after this: an open menu would let players take its icons, a prompt would be broadcast.
        if (chest != null) {
            chest.closeAll();
        }
        if (prompt != null) {
            prompt.dropAll();
        }
        if (activity != null) {
            try {
                activity.flush(); // at most the last few seconds are at stake; never let it block the close
            } catch (RuntimeException e) {
                getLogger().log(Level.WARNING, "Civics: the last activity seconds could not be saved", e);
            }
        }
        if (db != null) {
            db.close();
        }
    }
}
