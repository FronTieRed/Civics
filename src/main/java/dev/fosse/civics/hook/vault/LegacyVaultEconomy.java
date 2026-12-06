package dev.fosse.civics.hook.vault;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;

/**
 * The classic Vault interface, delegating to {@link VaultEconomy} so both share the same balances. Name based
 * calls resolve through the player directory; zero or several matches fail. No banks.
 */
@SuppressWarnings("deprecation") // implements the legacy Vault interface, deprecated by VaultUnlocked itself
public final class LegacyVaultEconomy implements Economy {
    private static final String NO_BANKS = "Civics has no bank accounts through Vault";

    private final VaultEconomy delegate;

    public LegacyVaultEconomy(VaultEconomy delegate) {
        this.delegate = delegate;
    }

    @Override public boolean isEnabled() { return delegate.isEnabled(); }
    @Override public String getName() { return delegate.getName(); }
    @Override public boolean hasBankSupport() { return false; }
    @Override public int fractionalDigits() { return 0; }
    @Override public String format(double amount) { return delegate.format(BigDecimal.valueOf(amount)); }
    @Override public String currencyNamePlural() { return delegate.defaultCurrencyNamePlural(getName()); }
    @Override public String currencyNameSingular() { return delegate.defaultCurrencyNameSingular(getName()); }

    // --- accounts ---

    @Override public boolean hasAccount(String playerName) { return resolve(playerName) != null; }
    @Override public boolean hasAccount(OfflinePlayer player) { return delegate.hasAccount(player.getUniqueId()); }
    @Override public boolean hasAccount(String playerName, String worldName) { return hasAccount(playerName); }
    @Override public boolean hasAccount(OfflinePlayer player, String worldName) { return hasAccount(player); }

    @Override public boolean createPlayerAccount(String playerName) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player) { return true; }
    @Override public boolean createPlayerAccount(String playerName, String worldName) { return true; }
    @Override public boolean createPlayerAccount(OfflinePlayer player, String worldName) { return true; }

    // --- balances ---

    @Override public double getBalance(String playerName) {
        UUID id = resolve(playerName);
        return id == null ? 0 : balance(id);
    }

    @Override public double getBalance(OfflinePlayer player) { return balance(player.getUniqueId()); }
    @Override public double getBalance(String playerName, String world) { return getBalance(playerName); }
    @Override public double getBalance(OfflinePlayer player, String world) { return getBalance(player); }

    @Override public boolean has(String playerName, double amount) {
        UUID id = resolve(playerName);
        return id != null && has(id, amount);
    }

    @Override public boolean has(OfflinePlayer player, double amount) { return has(player.getUniqueId(), amount); }
    @Override public boolean has(String playerName, String worldName, double amount) { return has(playerName, amount); }
    @Override public boolean has(OfflinePlayer player, String worldName, double amount) { return has(player, amount); }

    // --- money movement ---

    @Override public EconomyResponse withdrawPlayer(String playerName, double amount) {
        UUID id = resolve(playerName);
        return id == null ? unknown() : withdraw(id, amount);
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        return withdraw(player.getUniqueId(), amount);
    }

    @Override public EconomyResponse withdrawPlayer(String playerName, String worldName, double amount) {
        return withdrawPlayer(playerName, amount);
    }

    @Override public EconomyResponse withdrawPlayer(OfflinePlayer player, String worldName, double amount) {
        return withdrawPlayer(player, amount);
    }

    @Override public EconomyResponse depositPlayer(String playerName, double amount) {
        UUID id = resolve(playerName);
        return id == null ? unknown() : deposit(id, amount);
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        return deposit(player.getUniqueId(), amount);
    }

    @Override public EconomyResponse depositPlayer(String playerName, String worldName, double amount) {
        return depositPlayer(playerName, amount);
    }

    @Override public EconomyResponse depositPlayer(OfflinePlayer player, String worldName, double amount) {
        return depositPlayer(player, amount);
    }

    // --- banks: not supported ---

    @Override public EconomyResponse createBank(String name, String player) { return noBanks(); }
    @Override public EconomyResponse createBank(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse deleteBank(String name) { return noBanks(); }
    @Override public EconomyResponse bankBalance(String name) { return noBanks(); }
    @Override public EconomyResponse bankHas(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankWithdraw(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse bankDeposit(String name, double amount) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankOwner(String name, OfflinePlayer player) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, String playerName) { return noBanks(); }
    @Override public EconomyResponse isBankMember(String name, OfflinePlayer player) { return noBanks(); }
    @Override public List<String> getBanks() { return List.of(); }

    // --- helpers ---

    /** The one player with this name, or null for none or several. */
    private UUID resolve(String name) {
        if (name == null) {
            return null;
        }
        List<UUID> found = delegate.directory().findByName(name);
        return found.size() == 1 ? found.get(0) : null;
    }

    private double balance(UUID id) { return delegate.getBalance(getName(), id).doubleValue(); }

    private boolean has(UUID id, double amount) { return delegate.has(getName(), id, BigDecimal.valueOf(amount)); }

    private EconomyResponse withdraw(UUID id, double amount) {
        return convert(delegate.withdraw(getName(), id, BigDecimal.valueOf(amount)));
    }

    private EconomyResponse deposit(UUID id, double amount) {
        return convert(delegate.deposit(getName(), id, BigDecimal.valueOf(amount)));
    }

    private static EconomyResponse convert(net.milkbowl.vault2.economy.EconomyResponse r) {
        EconomyResponse.ResponseType type = switch (r.type) {
            case SUCCESS -> EconomyResponse.ResponseType.SUCCESS;
            case FAILURE -> EconomyResponse.ResponseType.FAILURE;
            case NOT_IMPLEMENTED -> EconomyResponse.ResponseType.NOT_IMPLEMENTED;
        };
        return new EconomyResponse(r.amount.doubleValue(), r.balance.doubleValue(), type, r.errorMessage);
    }

    private static EconomyResponse unknown() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.FAILURE, "No single player has that name");
    }

    private static EconomyResponse noBanks() {
        return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, NO_BANKS);
    }
}
