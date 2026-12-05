package dev.fosse.civics.core.bank;

/**
 * The bank's view of one player's inventory and saved player data. Called on the main thread only. A "plain"
 * diamond is the DIAMOND item with no item meta (E§4.2).
 */
public interface InventoryPort {
    /** DIAMOND items with no item meta. */
    int plainDiamonds();

    /** Space in partial plain-diamond stacks plus 64 per empty storage slot. */
    int roomForDiamonds();

    /** Throws IllegalStateException if fewer are present. */
    void removeDiamonds(int n);

    /** Throws IllegalStateException if there is no room. */
    void addDiamonds(int n);

    /** Persists the player's data now. */
    void save();
}
