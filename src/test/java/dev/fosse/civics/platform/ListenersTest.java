package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.UiText;
import dev.fosse.civics.ui.screens.Ctx;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

class ListenersTest {
    static final UUID ADMIN = new UUID(0, 99);

    ServerMock server;
    Plugin plugin;
    WorldMock world;
    PlayerMock alice;
    FakeClock clock;
    StoredNotifier notifier;
    CitizenshipService citizenship;
    PlayerDirectory directory;
    Locations locations;
    Ctx ctx;
    final Map<UUID, Screen> opened = new LinkedHashMap<>();

    @BeforeEach void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");
        alice = server.addPlayer("Alice");
        Database db = TestDb.fresh();
        clock = new FakeClock();
        Settings settings = Settings.defaults();
        OnlineView nobody = new OnlineView() {
            @Override public Set<UUID> online() { return Set.of(); }
            @Override public void send(UUID to, String key, List<String> args) {}
        };
        notifier = new StoredNotifier(db, clock, nobody, () -> citizenship.citizens());
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        OfficeService offices = new OfficeService(db, clock, settings, citizenship, notifier, new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        });
        directory = new PlayerDirectory(db, clock);
        ElectionService elections = new ElectionService(db, clock, settings, citizenship, offices, directory,
            notifier, new Random(1));
        LawService laws = new LawService(db, clock, settings, offices, notifier);
        locations = new Locations(db, notifier);
        YamlConfiguration yaml = new YamlConfiguration();
        try (var r = new InputStreamReader(Files.newInputStream(Path.of("src/main/resources/messages_en.yml")),
                StandardCharsets.UTF_8)) {
            yaml.load(r);
        }
        Menus menus = new Menus((p, screen) -> opened.put(p.getUniqueId(), screen), null, u -> false);
        ctx = new Ctx(() -> settings, clock, citizenship, offices, elections, laws, new PauseService(db, clock, notifier),
            locations, directory, notifier, new Messages(yaml), menus, () -> {}, null);
        server.getPluginManager().registerEvents(new Listeners(ctx), plugin);
        while (alice.nextComponentMessage() != null) {
            // drop whatever MockBukkit said on join
        }
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    List<String> chat(PlayerMock p) {
        List<String> out = new ArrayList<>();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            out.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c));
        }
        return out;
    }

    void join(PlayerMock p) {
        server.getPluginManager().callEvent(new PlayerJoinEvent(p, Component.empty()));
    }

    PlayerInteractEvent rightClick(Block block, EquipmentSlot hand, Action action) {
        PlayerInteractEvent e = new PlayerInteractEvent(alice, action, null, block, BlockFace.UP, hand);
        server.getPluginManager().callEvent(e);
        return e;
    }

    Block townHall() {
        Block b = world.getBlockAt(3, 64, 3);
        b.setType(Material.BELL);
        assertTrue(locations.set(ADMIN, Kind.TOWN_HALL, new BlockPos("world", 3, 64, 3)).ok());
        return b;
    }

    @Test void joinRecordsNameAndLastSeen() {
        join(alice);
        assertEquals("Alice", directory.name(alice.getUniqueId()));
        assertEquals(Optional.of(clock.instant()), directory.lastSeen(alice.getUniqueId()));
    }

    @Test void joinWithUnreadInboxGivesOneHint() {
        assertTrue(citizenship.join(alice.getUniqueId()).ok());
        notifier.tell(alice.getUniqueId(), "law.in-effect", "1", "No griefing");
        notifier.tell(alice.getUniqueId(), "law.in-effect", "2", "No stealing");
        join(alice);
        List<String> said = chat(alice);
        assertEquals(1, said.size(), said.toString());
        assertTrue(said.get(0).contains("2"), said.get(0));
        assertTrue(said.get(0).contains("/civics inbox"), said.get(0));
    }

    @Test void joinWithNothingUnreadSaysNothing() {
        join(alice);
        assertEquals(List.of(), chat(alice));
    }

    @Test void quitBumpsLastSeen() {
        join(alice);
        clock.advance(Duration.ofHours(3));
        Instant later = clock.instant();
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(),
            PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(Optional.of(later), directory.lastSeen(alice.getUniqueId()));
    }

    @Test void rightClickOnTheTownHallOpensTheMainMenu() {
        Block hall = townHall();
        PlayerInteractEvent e = rightClick(hall, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
        assertEquals(org.bukkit.event.Event.Result.DENY, e.useInteractedBlock());
        Screen s = opened.get(alice.getUniqueId());
        assertInstanceOf(ListScreen.class, s);
        assertEquals(UiText.strip(ctx.plain("screen.main.title")), UiText.strip(((ListScreen) s).title()));
    }

    @Test void otherBlocksOffHandAndLeftClicksAreIgnored() {
        Block hall = townHall();
        Block elsewhere = world.getBlockAt(4, 64, 3);
        elsewhere.setType(Material.BELL);
        assertNotEquals(org.bukkit.event.Event.Result.DENY,
            rightClick(elsewhere, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK).useInteractedBlock());
        assertNotEquals(org.bukkit.event.Event.Result.DENY,
            rightClick(hall, EquipmentSlot.OFF_HAND, Action.RIGHT_CLICK_BLOCK).useInteractedBlock());
        assertNotEquals(org.bukkit.event.Event.Result.DENY,
            rightClick(hall, EquipmentSlot.HAND, Action.LEFT_CLICK_BLOCK).useInteractedBlock());
        assertTrue(opened.isEmpty());
    }

    @Test void noTownHallSetIgnoresEveryClick() {
        Block b = world.getBlockAt(3, 64, 3);
        b.setType(Material.BELL);
        assertNotEquals(org.bukkit.event.Event.Result.DENY,
            rightClick(b, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK).useInteractedBlock());
        assertTrue(opened.isEmpty());
    }
}
