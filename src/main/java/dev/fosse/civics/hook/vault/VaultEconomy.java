package dev.fosse.civics.hook.vault;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.Amounts;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.milkbowl.vault2.economy.AccountPermission;
import net.milkbowl.vault2.economy.Economy;
import net.milkbowl.vault2.economy.EconomyResponse;
import net.milkbowl.vault2.economy.EconomyResponse.ResponseType;

/**
 * The VaultUnlocked economy provider. Whole units only, one currency, no shared accounts. Deposits move money out
 * of the treasury (through {@link DebtService#credit}, so debts are repaid first) and withdrawals move it back;
 * nothing is minted or burned. May be called from any thread: touches the database only, never the Bukkit API.
 * World and currency arguments are ignored.
 */
@SuppressWarnings("deprecation") // must implement every Economy method, including ones VaultUnlocked deprecates
public final class VaultEconomy implements Economy {
    public static final String NAME = "Civics";
    static final String UNKNOWN_PLAYER = "Unknown player";

    private final Ledger ledger;
    private final DebtService debts;
    private final PlayerDirectory directory;
    private final Supplier<Settings> settings;

    public VaultEconomy(Ledger ledger, DebtService debts, PlayerDirectory directory, Supplier<Settings> settings) {
        this.ledger = ledger;
        this.debts = debts;
        this.directory = directory;
        this.settings = settings;
    }

    PlayerDirectory directory() {
        return directory;
    }

    // --- capabilities and currency ---

    @Override public boolean isEnabled() { return true; }
    @Override public String getName() { return NAME; }
    @Override public boolean hasSharedAccountSupport() { return false; }
    @Override public boolean hasMultiCurrencySupport() { return false; }
    @Override public int fractionalDigits(String pluginName) { return 0; }

    /** "1 Credit", "12 Credits": trailing zeros are dropped (2.00 prints as 2); a fractional input prints as is. */
    @Override public String format(BigDecimal amount) {
        Settings.Economy e = settings.get().economy();
        BigDecimal shown = amount.signum() == 0 ? BigDecimal.ZERO : amount.stripTrailingZeros();
        boolean one = shown.compareTo(BigDecimal.ONE) == 0;
        return shown.toPlainString() + " " + Amounts.currency(one, e);
    }

    @Override public String format(String pluginName, BigDecimal amount) { return format(amount); }
    @Override public String format(BigDecimal amount, String currency) { return format(amount); }
    @Override public String format(String pluginName, BigDecimal amount, String currency) { return format(amount); }

    @Override public boolean hasCurrency(String currency) { return true; }
    @Override public String getDefaultCurrency(String pluginName) { return settings.get().economy().currencyPlural(); }
    @Override public String defaultCurrencyNamePlural(String pluginName) { return settings.get().economy().currencyPlural(); }
    @Override public String defaultCurrencyNameSingular(String pluginName) { return settings.get().economy().currencySingular(); }
    @Override public Collection<String> currencies() { return List.of(settings.get().economy().currencyPlural()); }

    // --- accounts ---

    @Override public boolean createAccount(UUID accountID, String name) { return true; }
    @Override public boolean createAccount(UUID accountID, String name, boolean player) { return true; }
    @Override public boolean createAccount(UUID accountID, String name, String worldName) { return true; }
    @Override public boolean createAccount(UUID accountID, String name, String worldName, boolean player) { return true; }

    @Override public Map<UUID, String> getUUIDNameMap() {
        Map<UUID, String> out = new LinkedHashMap<>();
        for (UUID id : directory.all()) {
            out.put(id, directory.name(id));
        }
        return out;
    }

    @Override public Optional<String> getAccountName(UUID accountID) {
        return hasAccount(accountID) ? Optional.of(directory.name(accountID)) : Optional.empty();
    }

    @Override public boolean hasAccount(UUID accountID) { return directory.lastSeen(accountID).isPresent(); }
    @Override public boolean hasAccount(UUID accountID, String worldName) { return hasAccount(accountID); }
    @Override public boolean renameAccount(UUID accountID, String name) { return false; }
    @Override public boolean renameAccount(String plugin, UUID accountID, String name) { return false; }
    @Override public boolean deleteAccount(String plugin, UUID accountID) { return false; }
    @Override public boolean accountSupportsCurrency(String plugin, UUID accountID, String currency) { return true; }
    @Override public boolean accountSupportsCurrency(String plugin, UUID accountID, String currency, String world) {
        return true;
    }

    // --- balances ---

    @Override public BigDecimal getBalance(String pluginName, UUID accountID) {
        return BigDecimal.valueOf(ledger.balance(Ledger.account(accountID)));
    }

    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world) {
        return getBalance(pluginName, accountID);
    }

    @Override public BigDecimal getBalance(String pluginName, UUID accountID, String world, String currency) {
        return getBalance(pluginName, accountID);
    }

    @Override public boolean has(String pluginName, UUID accountID, BigDecimal amount) {
        return getBalance(pluginName, accountID).compareTo(amount) >= 0;
    }

    @Override public boolean has(String pluginName, UUID accountID, String worldName, BigDecimal amount) {
        return has(pluginName, accountID, amount);
    }

    @Override public boolean has(String pluginName, UUID accountID, String worldName, String currency, BigDecimal amount) {
        return has(pluginName, accountID, amount);
    }

    // --- money movement ---

    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, BigDecimal amount) {
        Long n = whole(amount);
        if (n == null) {
            return failure(accountID, "Amount must be a positive whole number");
        }
        if (!hasAccount(accountID)) {
            return failure(accountID, UNKNOWN_PLAYER);
        }
        boolean ok = ledger.transfer(Ledger.account(accountID), Ledger.TREASURY, n, MoneyType.VAULT_OUT, null,
            pluginName);
        return ok ? success(amount, accountID) : failure(accountID, "Insufficient funds");
    }

    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String worldName, BigDecimal amount) {
        return withdraw(pluginName, accountID, amount);
    }

    @Override public EconomyResponse withdraw(String pluginName, UUID accountID, String worldName, String currency,
                                              BigDecimal amount) {
        return withdraw(pluginName, accountID, amount);
    }

    @Override public EconomyResponse deposit(String pluginName, UUID accountID, BigDecimal amount) {
        Long n = whole(amount);
        if (n == null) {
            return failure(accountID, "Amount must be a positive whole number");
        }
        if (!hasAccount(accountID)) { // E§7: only known players have accounts; no orphan account for a stray UUID
            return failure(accountID, UNKNOWN_PLAYER);
        }
        boolean ok = debts.credit(Ledger.TREASURY, accountID, n, MoneyType.VAULT_IN, null, pluginName);
        return ok ? success(amount, accountID) : failure(accountID, "The treasury cannot afford this");
    }

    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String worldName, BigDecimal amount) {
        return deposit(pluginName, accountID, amount);
    }

    @Override public EconomyResponse deposit(String pluginName, UUID accountID, String worldName, String currency,
                                             BigDecimal amount) {
        return deposit(pluginName, accountID, amount);
    }

    // --- shared accounts: not supported ---

    @Override public boolean createSharedAccount(String pluginName, UUID accountID, String name, UUID owner) { return false; }
    @Override public boolean isAccountOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean setOwner(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean isAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean addAccountMember(String pluginName, UUID accountID, UUID uuid,
                                              AccountPermission... initial) { return false; }
    @Override public boolean removeAccountMember(String pluginName, UUID accountID, UUID uuid) { return false; }
    @Override public boolean hasAccountPermission(String pluginName, UUID accountID, UUID uuid,
                                                  AccountPermission permission) { return false; }
    @Override public boolean updateAccountPermission(String pluginName, UUID accountID, UUID uuid,
                                                     AccountPermission permission, boolean value) { return false; }

    // --- helpers ---

    /** The amount as a positive long, or null when it is zero, negative, fractional or too large. */
    static Long whole(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            return null;
        }
        try {
            return amount.longValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    private EconomyResponse success(BigDecimal amount, UUID account) {
        return new EconomyResponse(amount, getBalance(NAME, account), ResponseType.SUCCESS, "");
    }

    private EconomyResponse failure(UUID account, String message) {
        return new EconomyResponse(BigDecimal.ZERO, getBalance(NAME, account), ResponseType.FAILURE, message);
    }
}
