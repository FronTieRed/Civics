package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.bank.InventoryPort;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.money.PublicLedger;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
import dev.fosse.civics.platform.BankBlocks;
import java.util.function.Function;
import java.util.function.Predicate;
import org.bukkit.entity.Player;

/**
 * The phase 2 services the screens use, as one bundle so {@link Ctx} gains a single component. {@code Ctx.money()}
 * is null while the economy module is disabled; every money button and screen checks it first.
 *
 * @param nearBank  true when the player stands within reach of a bank block (deposit and withdraw need it)
 * @param inventory the bank's view of a player's inventory
 * @param banks     the bank blocks an admin sets and unsets
 */
public record Money(Ledger ledger, DebtService debts, PaymentService payments, BankService bank, TaxService tax,
                    GrantService grants, AdminMoney admin, PublicLedger publicLedger, Predicate<Player> nearBank,
                    Function<Player, InventoryPort> inventory, BankBlocks banks) {}
