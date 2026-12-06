package dev.fosse.civics.platform;

import dev.fosse.civics.core.bank.InventoryPort;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * The bank's view of a live player inventory (E§4.2, E§4.3). Only plain diamonds count: the {@code DIAMOND} item
 * with no added data at all (no name, lore or anything else). Only the 36 storage slots (main inventory and
 * hotbar) are read or changed, never armour or the offhand. Main thread only.
 *
 * <p>{@link #save()} is {@code Player#saveData()}: it exists in the Paper API (checked with javap on
 * paper-api 26.3). That it writes the player file synchronously, on the calling thread, is unverified (the API jar
 * does not show it); recovery still settles a lost write as long as the file holds the before or the after state.
 */
public final class BukkitInventoryPort implements InventoryPort {
    /** Main inventory plus hotbar: slots 0..35 of a player inventory. */
    static final int STORAGE_SLOTS = 36;

    private final Player player;

    public BukkitInventoryPort(Player player) {
        this.player = player;
    }

    /**
     * A diamond equal, apart from the amount, to a freshly made one: no name, lore, enchantment or other data. On
     * Paper this is the same as {@code !hasItemMeta()}; compared this way because MockBukkit reports an empty meta
     * on every stored stack.
     */
    static boolean plain(ItemStack item) {
        return item != null && item.getType() == Material.DIAMOND && item.isSimilar(new ItemStack(Material.DIAMOND));
    }

    private static int stackSize() {
        return Material.DIAMOND.getMaxStackSize();
    }

    private PlayerInventory inv() {
        return player.getInventory();
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() <= 0;
    }

    @Override public int plainDiamonds() {
        int n = 0;
        for (int i = 0; i < STORAGE_SLOTS; i++) {
            ItemStack item = inv().getItem(i);
            if (plain(item)) {
                n += item.getAmount();
            }
        }
        return n;
    }

    @Override public int roomForDiamonds() {
        int room = 0;
        for (int i = 0; i < STORAGE_SLOTS; i++) {
            ItemStack item = inv().getItem(i);
            if (empty(item)) {
                room += stackSize();
            } else if (plain(item)) {
                room += Math.max(0, stackSize() - item.getAmount());
            }
        }
        return room;
    }

    /** Takes {@code n} plain diamonds, last slots first; throws, changing nothing, if fewer are held. */
    @Override public void removeDiamonds(int n) {
        if (n < 0) {
            throw new IllegalArgumentException("n must not be negative");
        }
        if (plainDiamonds() < n) {
            throw new IllegalStateException("only " + plainDiamonds() + " plain diamonds held, " + n + " needed");
        }
        int left = n;
        for (int i = STORAGE_SLOTS - 1; i >= 0 && left > 0; i--) {
            ItemStack item = inv().getItem(i);
            if (!plain(item)) {
                continue;
            }
            int take = Math.min(left, item.getAmount());
            left -= take;
            if (take == item.getAmount()) {
                inv().setItem(i, null);
            } else {
                item.setAmount(item.getAmount() - take);
                inv().setItem(i, item);
            }
        }
    }

    /**
     * Gives {@code n} plain diamonds, topping up partial stacks before filling empty slots. Never drops anything:
     * throws, changing nothing, if the storage slots cannot hold them all.
     */
    @Override public void addDiamonds(int n) {
        if (n < 0) {
            throw new IllegalArgumentException("n must not be negative");
        }
        if (roomForDiamonds() < n) {
            throw new IllegalStateException("room for only " + roomForDiamonds() + " diamonds, " + n + " needed");
        }
        int left = n;
        for (int i = 0; i < STORAGE_SLOTS && left > 0; i++) {
            ItemStack item = inv().getItem(i);
            if (plain(item) && item.getAmount() < stackSize()) {
                int put = Math.min(left, stackSize() - item.getAmount());
                item.setAmount(item.getAmount() + put);
                inv().setItem(i, item);
                left -= put;
            }
        }
        for (int i = 0; i < STORAGE_SLOTS && left > 0; i++) {
            if (empty(inv().getItem(i))) {
                int put = Math.min(left, stackSize());
                inv().setItem(i, new ItemStack(Material.DIAMOND, put));
                left -= put;
            }
        }
    }

    @Override public void save() {
        player.saveData();
    }
}
