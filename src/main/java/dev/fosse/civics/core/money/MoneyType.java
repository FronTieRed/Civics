package dev.fosse.civics.core.money;

/** Why money moved; stored on every ledger row. */
public enum MoneyType {
    DEPOSIT, WITHDRAW, BANK_FEE, PAYMENT, TAX_FLAT, TAX_WEALTH, DEBT_REPAY, SALARY, GRANT, VAULT_IN, VAULT_OUT,
    ADMIN_MINT, ADMIN_BURN, FINE, COMPENSATION
}
