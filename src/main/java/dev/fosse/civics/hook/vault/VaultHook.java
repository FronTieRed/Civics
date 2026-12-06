package dev.fosse.civics.hook.vault;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.function.Supplier;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

/**
 * The only class that registers with Vault. Vault is a soft dependency, and the provider needs VaultUnlocked (2.x):
 * {@link #register} does nothing unless the Vault plugin is enabled <em>and</em> the VaultUnlocked economy interface
 * can be loaded. With classic Vault 1.7 alone (or no Vault) Civics runs and no provider is registered.
 *
 * <p>This class must not touch any Vault type itself: the provider classes are built only in {@link VaultProviders},
 * which is loaded after the guard has passed.
 */
public final class VaultHook {
    static final String VAULT2_ECONOMY = "net.milkbowl.vault2.economy.Economy";
    static final String NOT_REGISTERED = "Vault provider not registered: VaultUnlocked 2.x required";

    private VaultHook() {}

    /** The guard decision: register only when the Vault plugin is enabled and the VaultUnlocked API is present. */
    static boolean canRegister(boolean pluginEnabled, boolean vault2Present) {
        return pluginEnabled && vault2Present;
    }

    /** Whether the VaultUnlocked economy interface can be loaded by {@code loader} (without initialising it). */
    static boolean vault2Present(ClassLoader loader) {
        try {
            Class.forName(VAULT2_ECONOMY, false, loader);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    /**
     * Registers both providers when the guard passes; returns whether they were registered. A Vault plugin that is
     * enabled without the VaultUnlocked API (classic Vault 1.7), or a provider class that fails to link, is logged as
     * a warning and Civics carries on without a provider.
     */
    public static boolean register(Plugin plugin, ClassLoader loader, Logger log, Ledger ledger, DebtService debts,
                                   PlayerDirectory directory, Supplier<Settings> settings) {
        boolean enabled = Bukkit.getPluginManager().isPluginEnabled("Vault");
        if (!enabled) {
            return false;
        }
        if (!canRegister(enabled, vault2Present(loader))) {
            log.warning(NOT_REGISTERED);
            return false;
        }
        try {
            VaultProviders.register(plugin, ledger, debts, directory, settings);
            return true;
        } catch (LinkageError e) {
            log.warning(NOT_REGISTERED + " (" + e + ")");
            return false;
        }
    }
}
