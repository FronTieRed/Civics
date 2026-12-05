package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;
import java.util.Objects;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class BukkitInventoryPortTest {
    ServerMock server;
    PlayerMock alice;
    PlayerInventory inv;
    BukkitInventoryPort port;

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
        inv = alice.getInventory();
        inv.clear();
        port = new BukkitInventoryPort(alice);
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    static ItemStack diamonds(int n) {
        return new ItemStack(Material.DIAMOND, n);
    }

    static ItemStack named(int n) {
        ItemStack item = diamonds(n);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Lucky"));
        item.setItemMeta(meta);
        return item;
    }

    /** Fills every storage slot from {@code from} on with dirt. */
    void fillWithDirt(int from) {
        for (int i = from; i < BukkitInventoryPort.STORAGE_SLOTS; i++) {
            inv.setItem(i, new ItemStack(Material.DIRT, 64));
        }
    }

    int named() {
        int n = 0;
        for (int i = 0; i < BukkitInventoryPort.STORAGE_SLOTS; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getType() == Material.DIAMOND && item.hasItemMeta()) {
                n += item.getAmount();
            }
        }
        return n;
    }

    @Test void renamedDiamondsAreNotCounted() {
        inv.setItem(0, diamonds(3));
        inv.setItem(1, named(2));
        assertEquals(3, port.plainDiamonds());
        port.removeDiamonds(3);
        assertEquals(0, port.plainDiamonds());
        assertEquals(2, named(), "the named ones are left alone");
    }

    @Test void roomCountsPartialStacksAndEmptySlots() {
        inv.setItem(0, diamonds(60));
        fillWithDirt(2); // slot 1 stays empty
        assertEquals(4 + 64, port.roomForDiamonds());
    }

    @Test void partialNamedStacksGiveNoRoom() {
        inv.setItem(0, named(10));
        fillWithDirt(1);
        assertEquals(0, port.roomForDiamonds());
        assertThrows(IllegalStateException.class, () -> port.addDiamonds(1));
        assertEquals(10, named());
    }

    @Test void armourAndOffhandSlotsAreNeverUsed() {
        inv.setItemInOffHand(diamonds(5));
        inv.setHelmet(diamonds(1));
        assertEquals(0, port.plainDiamonds(), "offhand and armour are not counted");
        fillWithDirt(0);
        assertEquals(0, port.roomForDiamonds(), "empty armour and offhand slots are no room");
        assertThrows(IllegalStateException.class, () -> port.addDiamonds(1));
        assertThrows(IllegalStateException.class, () -> port.removeDiamonds(1));
        assertEquals(5, inv.getItemInOffHand().getAmount());
        assertEquals(1, inv.getHelmet().getAmount());
    }

    @Test void addThenRemoveRoundTripsExactly() {
        inv.setItem(4, diamonds(50));
        inv.setItem(7, new ItemStack(Material.STONE, 3));
        int before = total();
        port.addDiamonds(100);
        assertEquals(150, port.plainDiamonds());
        assertEquals(64, inv.getItem(4).getAmount(), "the partial stack is topped up first");
        port.removeDiamonds(100);
        assertEquals(50, port.plainDiamonds());
        assertEquals(3, inv.getItem(7).getAmount());
        assertEquals(before, total());
    }

    int total() {
        return Arrays.stream(inv.getStorageContents()).filter(Objects::nonNull).mapToInt(ItemStack::getAmount).sum();
    }

    @Test void addNeverDropsWhatDoesNotFit() {
        fillWithDirt(1);
        assertEquals(64, port.roomForDiamonds());
        assertThrows(IllegalStateException.class, () -> port.addDiamonds(65));
        assertEquals(0, port.plainDiamonds(), "nothing given when it does not all fit");
        assertTrue(alice.getWorld().getEntities().stream().noneMatch(e -> e instanceof org.bukkit.entity.Item),
            "nothing dropped");
        port.addDiamonds(64);
        assertEquals(64, port.plainDiamonds());
    }

    @Test void removeMoreThanHeldChangesNothing() {
        inv.setItem(0, diamonds(2));
        assertThrows(IllegalStateException.class, () -> port.removeDiamonds(3));
        assertEquals(2, port.plainDiamonds());
    }
}
