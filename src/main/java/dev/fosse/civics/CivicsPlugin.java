package dev.fosse.civics;

import dev.fosse.civics.command.CivicsCommand;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.hook.floodgate.FloodgateHook;
import dev.fosse.civics.hook.luckperms.LuckPermsGroupSync;
import dev.fosse.civics.platform.BukkitOnlineView;
import dev.fosse.civics.platform.CivicsConfig;
import dev.fosse.civics.platform.LawLectern;
import dev.fosse.civics.platform.Listeners;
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
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.logging.Level;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.LuckPermsProvider;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wires the services together. Order matters: configuration, database, services, then the startup run of every
 * overdue deadline ({@code processDue}) before anything can use the services, then menus, listeners, the command
 * and the once-a-second {@link Ticker}.
 */
public final class CivicsPlugin extends JavaPlugin {
    private CivicsConfig config;
    private Database db;
    private CitizenshipService citizenship;
    private Ticker ticker;
    private ChestRenderer chest;
    private ChatPrompt prompt;

    @Override
    public void onEnable() {
        try {
            enable();
        } catch (RuntimeException e) {
            getLogger().log(Level.SEVERE, "Civics could not start and is disabled: " + e.getMessage(), e);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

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

        // Startup resolution: every deadline that passed while the server was down, before anyone can act.
        elections.processDue();
        laws.processDue();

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

        Ctx ctx = new Ctx(config::settings, clock, citizenship, offices, elections, laws, pause, locations,
            directory, notifier, config.messages(), menus, config::load, null); // money: wired in Task 12

        LawLectern lectern = new LawLectern(this, laws, locations, clock, text, getLogger());
        getServer().getPluginManager().registerEvents(new Listeners(ctx), this);
        getServer().getPluginManager().registerEvents(lectern, this);
        CivicsCommand.register(this, ctx);

        for (Player p : getServer().getOnlinePlayers()) { // a reload with players online
            directory.seen(p.getUniqueId(), p.getName());
        }

        ticker = new Ticker(this, getLogger(), List.of(
            new Job("elections", 1, elections::processDue),
            new Job("laws", 1, laws::processDue),
            new Job("lectern", 1, lectern::refresh),
            // An online Leader is never "absent": last seen is bumped for everyone online.
            new Job("seen", 60, () -> getServer().getOnlinePlayers()
                .forEach(p -> directory.seen(p.getUniqueId(), p.getName()))),
            new Job("inbox purge", 3600, () -> notifier.purge(config.settings().inboxRetention()))));
        ticker.start();
        getLogger().info("Civics enabled" + (form != null ? " with Bedrock forms (Floodgate)." : "."));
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
        if (db != null) {
            db.close();
        }
    }
}
