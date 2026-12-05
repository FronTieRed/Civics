package dev.fosse.civics.ui.chest;

import java.util.HashMap;
import java.util.Map;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Marks a Civics chest menu and maps each slot to the action a click on it runs. */
public final class ChestHolder implements InventoryHolder {
    private final Map<Integer, Runnable> actions = new HashMap<>();
    private final Runnable onPlayerClose;
    private Inventory inventory;
    private boolean pending;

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
