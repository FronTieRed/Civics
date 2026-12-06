package dev.fosse.civics.core.money;

import dev.fosse.civics.core.Settings;

/** Amounts as players read them: the number and the currency name, singular for exactly one. */
public final class Amounts {
    private Amounts() {}

    /** "1 Credit", "12 Credits", "0 Credits". */
    public static String format(long units, Settings.Economy economy) {
        return units + " " + currency(units == 1, economy);
    }

    /** The currency name: singular when {@code one}, else plural. */
    public static String currency(boolean one, Settings.Economy economy) {
        return one ? economy.currencySingular() : economy.currencyPlural();
    }
}
