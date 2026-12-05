package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

class BankBlocksTest {
    ServerMock server;
    Plugin plugin;
    WorldMock world;
    WorldMock nether;
    PlayerMock alice;
    Database db;
    BankBlocks banks;

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");
        nether = server.addSimpleWorld("nether");
        alice = server.addPlayer("Alice");
        db = TestDb.fresh();
        banks = new BankBlocks(db, Settings::defaults); // bank reach 5
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    Block block(WorldMock w, int x, int y, int z) {
        Block b = w.getBlockAt(x, y, z);
        b.setType(Material.GOLD_BLOCK);
        return b;
    }

    @Test void nearIsPerWorldAndWithinReach() {
        banks.add(block(world, 0, 64, 0));
        alice.teleport(new Location(world, 0.5, 64, 4.5)); // 4 blocks from the block's centre
        assertTrue(banks.near(alice));
        alice.teleport(new Location(world, 0.5, 64.5, 5.5)); // exactly 5
        assertTrue(banks.near(alice));
        alice.teleport(new Location(world, 0.5, 64, 6.5)); // 6
        assertFalse(banks.near(alice));
        alice.teleport(new Location(nether, 0.5, 64, 0.5)); // same coordinates, other world
        assertFalse(banks.near(alice));
    }

    @Test void addAndRemoveAreStoredAndReportChanges() {
        Block b = block(world, 3, 70, -2);
        assertFalse(banks.isBank(b));
        assertTrue(banks.add(b));
        assertFalse(banks.add(b), "already a bank");
        assertTrue(banks.isBank(b));
        assertTrue(new BankBlocks(db, Settings::defaults).isBank(b), "survives a restart");
        assertTrue(banks.remove(b));
        assertFalse(banks.remove(b), "no longer a bank");
        assertFalse(new BankBlocks(db, Settings::defaults).isBank(b));
    }

    @Test void brokenBankBlockStopsBeingABank() {
        server.getPluginManager().registerEvents(banks, plugin);
        Block bank = block(world, 0, 64, 0);
        Block other = block(world, 1, 64, 0);
        banks.add(bank);
        server.getPluginManager().callEvent(new BlockBreakEvent(other, alice));
        assertTrue(banks.isBank(bank), "breaking another block changes nothing");
        server.getPluginManager().callEvent(new BlockBreakEvent(bank, alice));
        assertFalse(banks.isBank(bank));
        assertFalse(new BankBlocks(db, Settings::defaults).isBank(bank));
    }

    @Test void cancelledBreakKeepsTheBank() {
        server.getPluginManager().registerEvents(banks, plugin);
        Block bank = block(world, 0, 64, 0);
        banks.add(bank);
        BlockBreakEvent e = new BlockBreakEvent(bank, alice);
        e.setCancelled(true);
        server.getPluginManager().callEvent(e);
        assertTrue(banks.isBank(bank));
    }
}
