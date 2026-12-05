package dev.fosse.civics.hook.vault;

import static dev.fosse.civics.core.money.Ledger.TREASURY;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.platform.BukkitOnlineView;
import dev.fosse.civics.platform.Messages;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.milkbowl.vault2.economy.EconomyResponse;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

/** A Vault deposit that repays debt, from a worker thread, through the real notifier and Bukkit view. */
class VaultNotifierThreadTest {
    ServerMock server;

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    @Timeout(15)
    @Test void debtRepayingDepositFromWorkerThreadMessagesOnTheMainThread() throws Exception {
        PlayerMock alice = server.addPlayer("Alice");
        Database db = TestDb.fresh();
        FakeClock clock = new FakeClock();
        PlayerDirectory directory = new PlayerDirectory(db, clock);
        directory.seen(alice.getUniqueId(), "Alice");
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("money.debt-repaid: '<0> repaid, <1> left'");
        BukkitOnlineView view = new BukkitOnlineView(MockBukkit.createMockPlugin(), directory, new Messages(y));
        StoredNotifier notifier = new StoredNotifier(db, clock, view, List::of);
        Ledger ledger = new Ledger(db, clock);
        DebtService debts = new DebtService(db, clock, ledger, notifier);
        VaultEconomy vault = new VaultEconomy(ledger, debts, directory, Settings::defaults);
        ledger.mint(TREASURY, 20, MoneyType.ADMIN_MINT, null, "test");
        debts.add(alice.getUniqueId(), "FINE", "x", 3);

        AtomicReference<Object> result = new AtomicReference<>();
        Thread t = new Thread(() -> {
            try {
                result.set(vault.deposit("Shop", alice.getUniqueId(), BigDecimal.valueOf(5)));
            } catch (Throwable e) {
                result.set(e);
            }
        });
        t.start();
        t.join(5000);
        assertInstanceOf(EconomyResponse.class, result.get(), String.valueOf(result.get()));
        assertTrue(((EconomyResponse) result.get()).transactionSuccess());
        assertEquals(0, debts.owed(alice.getUniqueId()));
        assertNull(alice.nextComponentMessage(), "no chat from the worker thread");
        server.getScheduler().performOneTick();
        Component got = alice.nextComponentMessage();
        assertNotNull(got);
        assertEquals("3 repaid, 0 left", PlainTextComponentSerializer.plainText().serialize(got));
    }
}
