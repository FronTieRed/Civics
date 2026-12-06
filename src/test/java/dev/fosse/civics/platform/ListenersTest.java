package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.bank.FakeInventory;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.money.PublicLedger;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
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
import dev.fosse.civics.ui.screens.Money;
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
    Database db;
    OfficeService offices;
    final Map<UUID, Screen> opened = new LinkedHashMap<>();

    @BeforeEach void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");
        alice = server.addPlayer("Alice");
        db = TestDb.fresh();
        clock = new FakeClock();
        Settings settings = Settings.defaults();
        OnlineView nobody = new OnlineView() {
            @Override public Set<UUID> online() { return Set.of(); }
            @Override public void send(UUID to, String key, List<String> args) {}
        };
        notifier = new StoredNotifier(db, clock, nobody, () -> citizenship.citizens());
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        offices = new OfficeService(db, clock, settings, citizenship, notifier, new GroupSync() {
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

    // ---------------------------------------------------------------- economy (phase 2)

    Ledger ledger;
    BankBlocks banks;
    final FakeInventory inventory = new FakeInventory();
    final List<UUID> quits = new ArrayList<>();

    /** Rebuilds ctx with the money bundle and re-registers the listener with a quit hook. */
    void economy() {
        Settings settings = Settings.defaults();
        ledger = new Ledger(db, clock);
        DebtService debts = new DebtService(db, clock, ledger, notifier);
        TaxService tax = new TaxService(db, clock, () -> settings, offices, notifier);
        BankService bank = new BankService(db, clock, () -> settings, ledger, debts, tax, notifier);
        banks = new BankBlocks(db, () -> settings);
        Money money = new Money(ledger, debts, new PaymentService(ledger, debts, directory, notifier, () -> settings), bank, tax,
            new GrantService(ledger, debts, offices, directory, () -> settings, notifier),
            new AdminMoney(ledger, debts, notifier), new PublicLedger(db, directory), p -> true, p -> inventory,
            banks);
        ctx = new Ctx(ctx.settings(), clock, citizenship, offices, ctx.elections(), ctx.laws(), ctx.pause(),
            locations, directory, notifier, ctx.messages(), ctx.menus(), ctx.reload(), money);
        org.bukkit.event.HandlerList.unregisterAll(plugin);
        server.getPluginManager().registerEvents(new Listeners(ctx, quits::add), plugin);
    }

    void journal(String kind, int diamonds, int before, String state) {
        db.run(c -> {
            try (var ps = c.prepareStatement("INSERT INTO journal(uuid, kind, diamonds, units, fee, before_count, "
                + "state, at) VALUES(?,?,?,?,0,?,?,0)")) {
                ps.setString(1, alice.getUniqueId().toString());
                ps.setString(2, kind);
                ps.setInt(3, diamonds);
                ps.setLong(4, diamonds * 10L);
                ps.setInt(5, before);
                ps.setString(6, state);
                ps.executeUpdate();
            }
        });
    }

    String state() {
        return db.tx(c -> TestDb.str(c, "SELECT state FROM journal ORDER BY id DESC LIMIT 1"));
    }

    @Test void joinRecoversAnInterruptedDepositAndTellsThePlayer() {
        economy();
        journal("deposit", 3, 5, "PENDING");
        inventory.set(2); // the diamonds left the saved inventory: finish the deposit
        join(alice);
        assertEquals("DONE", state());
        assertEquals(30, ledger.balance(Ledger.account(alice.getUniqueId())));
        assertEquals(List.of("bank.recovered-completed"),
            notifier.unread(alice.getUniqueId()).stream().map(e -> e.key()).toList());
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("1 unread")), "the outcome is waiting to be read");
    }

    /** Recovery must see the inventory as loaded, before any other plugin's join handler changes it. */
    @Test void recoveryRunsAtTheLowestJoinPriority() throws Exception {
        var handler = Listeners.class.getMethod("onJoinFirst", PlayerJoinEvent.class)
            .getAnnotation(org.bukkit.event.EventHandler.class);
        assertEquals(org.bukkit.event.EventPriority.LOWEST, handler.priority());
    }

    @Test void anotherPluginsJoinHandlerCannotChangeTheInventoryFirst() {
        economy();
        journal("deposit", 3, 5, "PENDING");
        inventory.set(2);
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.LOW)
            public void kit(PlayerJoinEvent e) {
                inventory.set(7); // a join kit, say
            }
        }, plugin);
        join(alice);
        assertEquals("DONE", state(), "settled against the loaded count, before the kit");
    }

    /** A withdrawal row without its escrowed money cannot be voided: recovery fails, the row stays open. */
    @Test void aFailingRecoveryKeepsTheBankClosedAndSaysSo() {
        economy();
        journal("withdraw", 2, 4, "PENDING");
        inventory.set(4);
        join(alice);
        assertEquals("PENDING", state());
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("still open")));
    }

    @Test void joinWithoutTheEconomyModuleLeavesTheJournalAlone() {
        journal("deposit", 3, 5, "PENDING");
        inventory.set(2);
        join(alice);
        assertEquals("PENDING", state());
    }

    @Test void adminJoinWarnsAboutAuditMismatchAndDisputes() {
        economy();
        journal("deposit", 1, 1, "DISPUTED");
        db.run(c -> {
            try (var ps = c.prepareStatement("INSERT INTO accounts(id, balance) VALUES('TREASURY', 7) "
                + "ON CONFLICT(id) DO UPDATE SET balance = balance + 7")) {
                ps.executeUpdate(); // money that no ledger row explains
            }
        });
        join(alice);
        assertTrue(chat(alice).isEmpty(), "players are not warned");
        alice.addAttachment(plugin, Ctx.ADMIN_PERMISSION, true);
        join(alice);
        List<String> said = chat(alice);
        assertTrue(said.stream().anyMatch(m -> m.contains("audit") && m.contains("7")), said.toString());
        assertTrue(said.stream().anyMatch(m -> m.contains("1 disputed bank action")), said.toString());
    }

    @Test void rightClickOnABankBlockOpensTheBankScreen() {
        economy();
        Block b = world.getBlockAt(8, 64, 8);
        b.setType(Material.GOLD_BLOCK);
        banks.add(b);
        PlayerInteractEvent e = rightClick(b, EquipmentSlot.HAND, Action.RIGHT_CLICK_BLOCK);
        assertEquals(org.bukkit.event.Event.Result.DENY, e.useInteractedBlock());
        Screen s = opened.get(alice.getUniqueId());
        assertEquals(UiText.strip(ctx.plain("screen.bank.title")), UiText.strip(((ListScreen) s).title()));
    }

    @Test void quitRunsTheQuitHook() {
        economy();
        server.getPluginManager().callEvent(new PlayerQuitEvent(alice, Component.empty(),
            PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertEquals(List.of(alice.getUniqueId()), quits);
    }
}
