package dev.fosse.civics.hook.vault;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;

/**
 * The only class that registers with Vault. Vault is a soft dependency: {@link #register} does nothing unless the
 * Vault plugin (Vault or VaultUnlocked) is enabled. Both interfaces are registered at the highest priority.
 */
public final class VaultHook {
    private VaultHook() {}

    public static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("Vault");
    }

    /** Registers both providers; returns whether Vault was present. */
    public static boolean register(Plugin plugin, VaultEconomy economy) {
        if (!present()) {
            return false;
        }
        var services = Bukkit.getServicesManager();
        services.register(net.milkbowl.vault2.economy.Economy.class, economy, plugin, ServicePriority.Highest);
        services.register(net.milkbowl.vault.economy.Economy.class, new LegacyVaultEconomy(economy), plugin,
            ServicePriority.Highest);
        return true;
    }
}
