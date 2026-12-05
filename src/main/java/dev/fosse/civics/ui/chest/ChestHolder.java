package dev.fosse.civics.ui.chest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Marks a Civics chest menu and maps each slot to the action a click on it runs. */
public final class ChestHolder implements InventoryHolder {
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private final Set<Integer> closing = new HashSet<>();
    private final Runnable onPlayerClose;
    private Inventory inventory;
    private boolean pending;
    private boolean spent;

    /** {@code onPlayerClose} runs when the player closes this menu themself (Esc); may be null. */
    ChestHolder(Runnable onPlayerClose) {
        this.onPlayerClose = onPlayerClose;
    }

    void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    void set(int slot, Runnable action) {
        actions.put(slot, action);
    }

    /** A terminal slot: clicking it closes the menu for good (one answer only) before the action runs. */
    void setClosing(int slot, Runnable action) {
        actions.put(slot, action);
        closing.add(slot);
    }

    boolean isClosing(int slot) {
        return closing.contains(slot);
    }

    /** True once a terminal slot was clicked: later clicks and closes do nothing. */
    boolean spent() {
        return spent;
    }

    void spend() {
        spent = true;
    }

    Runnable action(int slot) {
        return actions.get(slot);
    }

    Runnable onPlayerClose() {
        return onPlayerClose;
    }

    /** True while a clicked action waits for the next tick; further clicks are ignored until it ran. */
    boolean pending() {
        return pending;
    }

    void pending(boolean pending) {
        this.pending = pending;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}
