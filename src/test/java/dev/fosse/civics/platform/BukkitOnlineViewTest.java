package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.TestDb;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class BukkitOnlineViewTest {
    ServerMock server;
    PlayerDirectory directory;
    BukkitOnlineView view;
    PlayerMock alice;

    @BeforeEach void setUp() throws Exception {
        server = MockBukkit.mock();
        alice = server.addPlayer("Alice");
        directory = new PlayerDirectory(TestDb.fresh(), new FakeClock());
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString("said: '<green><0> said: <1>'");
        view = new BukkitOnlineView(server, directory, new Messages(y));
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    @Test void onlineIsEveryOnlinePlayer() {
        PlayerMock bob = server.addPlayer("Bob");
        assertEquals(Set.of(alice.getUniqueId(), bob.getUniqueId()), view.online());
        bob.disconnect();
        assertEquals(Set.of(alice.getUniqueId()), view.online());
    }

    @Test void uuidsBecomeNamesAndSectionSignsAreDropped() {
        UUID bob = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002");
        directory.seen(bob, "Bob");
        view.send(alice.getUniqueId(), "said", List.of(bob.toString(), "§cred " + bob + "!"));
        Component got = alice.nextComponentMessage();
        assertNotNull(got);
        assertEquals("Bob said: cred Bob!", PlainTextComponentSerializer.plainText().serialize(got));
        assertNull(alice.nextComponentMessage());
    }

    @Test void sendingToSomeoneOfflineDoesNothing() {
        assertDoesNotThrow(() -> view.send(UUID.randomUUID(), "said", List.of("a", "b")));
        assertNull(alice.nextComponentMessage());
    }
}
