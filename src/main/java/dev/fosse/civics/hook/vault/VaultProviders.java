package dev.fosse.civics.hook.vault;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.function.Supplier;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

/**
 * Builds and registers the Vault providers. Loading this class loads the VaultUnlocked API, so it is reached only
 * through {@link VaultHook#register} after its guard has passed. Both interfaces are registered at the highest
 * priority.
 */
final class VaultProviders {
    private VaultProviders() {}

    @SuppressWarnings("deprecation") // the legacy Vault interface is deprecated but still used by older plugins
    static void register(Plugin plugin, Ledger ledger, DebtService debts, PlayerDirectory directory,
                         Supplier<Settings> settings) {
        VaultEconomy economy = new VaultEconomy(ledger, debts, directory, settings);
        var services = Bukkit.getServicesManager();
        services.register(net.milkbowl.vault2.economy.Economy.class, economy, plugin, ServicePriority.Highest);
        services.register(net.milkbowl.vault.economy.Economy.class, new LegacyVaultEconomy(economy), plugin,
            ServicePriority.Highest);
    }
}
