package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.law.LawBookPages;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.RecordingNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import dev.fosse.civics.ui.TestText;
import dev.fosse.civics.ui.UiText;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import io.papermc.paper.event.player.PlayerInsertLecternBookEvent;
import org.bukkit.ExplosionResult;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.block.Lectern;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

class LawLecternTest {
    static final UUID LEADER = new UUID(0, 1), ADMIN = new UUID(0, 99);

    ServerMock server;
    Plugin plugin;
    WorldMock world;
    Database db;
    FakeClock clock;
    CitizenshipService citizenship;
    OfficeService offices;
    LawService laws;
    Locations locations;
    UiText text;
    LawLectern lectern;
    final List<LogRecord> logged = new ArrayList<>();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        world = server.addSimpleWorld("world");
        db = TestDb.fresh();
        clock = new FakeClock();
        RecordingNotifier notifier = new RecordingNotifier();
        citizenship = new CitizenshipService(db, clock, Settings.defaults(), notifier);
        offices = new OfficeService(db, clock, Settings.defaults(), citizenship, notifier, new GroupSync() {
            @Override public void set(UUID player, Office office, boolean member) {}
            @Override public void reconcile(Map<UUID, Office> holders) {}
        });
        laws = new LawService(db, clock, Settings.defaults(), offices, notifier);
        locations = new Locations(db, notifier);
        text = TestText.messages();
        Logger log = Logger.getAnonymousLogger();
        log.setUseParentHandlers(false);
        log.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { logged.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        });
        lectern = new LawLectern(plugin, laws, locations, clock, text, log);
        server.getPluginManager().registerEvents(lectern, plugin);

        assertTrue(citizenship.join(LEADER).ok());
        offices.installLeader(LEADER, clock.instant().plus(Duration.ofDays(14)));
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    Block lecternAt(int x, int y, int z) {
        Block b = loadedBlock(x, y, z);
        b.setType(Material.LECTERN);
        return b;
    }

    /** A block in a loaded chunk (MockBukkit loads none by itself). */
    Block loadedBlock(int x, int y, int z) {
        world.loadChunk(x >> 4, z >> 4);
        return world.getBlockAt(x, y, z);
    }

    void setLectern(Block b) {
        assertTrue(locations.set(ADMIN, Kind.LAW_LECTERN,
            new BlockPos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ())).ok());
    }

    static ItemStack book(Block b) {
        return ((Lectern) b.getState()).getInventory().getItem(0);
    }

    @SuppressWarnings("deprecation") // the plugin writes String pages; MockBukkit implements only that API
    static List<String> pages(ItemStack book) {
        BookMeta meta = (BookMeta) book.getItemMeta();
        return meta.getPages();
    }

    List<String> expectedPages() {
        return LawBookPages.render(laws.all(), clock.instant(), k -> UiText.strip(text.plain(k)));
    }

    @Test void lecternBookIsRewrittenOnlyWhenVersionChanges() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        assertTrue(laws.enact(LEADER, "No griefing", "Do not grief.", 0, 0).ok());

        lectern.refresh();
        ItemStack first = book(b);
        assertNotNull(first);
        assertEquals(Material.WRITTEN_BOOK, first.getType());
        assertEquals(expectedPages(), pages(first));
        assertTrue(pages(first).get(1).contains("No griefing"), pages(first).toString());
        BookMeta meta = (BookMeta) first.getItemMeta();
        assertEquals(UiText.strip(text.plain("lawbook.title")), meta.getTitle());
        assertEquals(UiText.strip(text.plain("menu.book-author")), meta.getAuthor());
        assertEquals(1, lectern.writes());

        lectern.refresh();
        lectern.refresh();
        assertEquals(first, book(b)); // MockBukkit hands out copies; writes() == 1 shows nothing was rewritten
        assertEquals(1, lectern.writes());

        assertTrue(laws.enact(LEADER, "No stealing", "Do not steal.", 0, 0).ok());
        lectern.refresh();
        assertEquals(2, lectern.writes());
        assertEquals(expectedPages(), pages(book(b)));
        assertTrue(pages(book(b)).stream().anyMatch(p -> p.contains("No stealing")));
    }

    /** Legacy colour codes in a law are shown as typed text, never as formatting. */
    @Test void sectionSignsInLawTextNeverReachTheBook() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        assertTrue(laws.enact(LEADER, "\u00a7cRed rule", "Obey \u00a7k\u00a74this\u00a7r.", 0, 0).ok());
        lectern.refresh();
        List<String> pages = pages(book(b));
        assertTrue(pages.stream().anyMatch(p -> p.contains("Red rule")), pages.toString());
        for (String page : pages) {
            assertFalse(page.contains("\u00a7"), page);
        }
    }

    @Test void theBookFollowsTheLawFromPendingToInForce() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        assertTrue(laws.enact(LEADER, "No griefing", "Do not grief.", 0, 0).ok());
        lectern.refresh();
        String pending = UiText.strip(text.plain("lawbook.pending"));
        assertTrue(pages(book(b)).get(1).contains(pending));
        clock.advance(Duration.ofHours(24));
        laws.processDue();
        lectern.refresh();
        assertEquals(2, lectern.writes());
        assertFalse(pages(book(b)).get(1).contains(pending));
    }

    @Test void aNewLecternLocationGetsTheBookAtTheSameVersion() {
        Block one = lecternAt(10, 64, 10);
        setLectern(one);
        lectern.refresh();
        assertNotNull(book(one));
        Block two = lecternAt(20, 64, 20);
        setLectern(two);
        lectern.refresh();
        assertEquals(expectedPages(), pages(book(two)));
        assertEquals(2, lectern.writes());
    }

    @Test void anEmptiedLecternIsRefilled() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        lectern.refresh();
        ((Lectern) b.getState()).getInventory().setItem(0, null);
        lectern.refresh();
        assertNotNull(book(b));
        assertEquals(2, lectern.writes());
    }

    @Test void missingLecternIsSkippedWithoutError() {
        assertDoesNotThrow(lectern::refresh);       // no location set at all
        assertEquals(0, lectern.writes());
        assertEquals(List.of(), logged);

        Block stone = loadedBlock(5, 64, 5);
        stone.setType(Material.STONE);
        setLectern(stone);
        assertDoesNotThrow(lectern::refresh);
        assertDoesNotThrow(lectern::refresh);
        assertTrue(laws.enact(LEADER, "No griefing", "Do not grief.", 0, 0).ok());
        assertDoesNotThrow(lectern::refresh);
        assertEquals(0, lectern.writes());
        assertEquals(Material.STONE, stone.getType());
        assertEquals(1, logged.size(), "logged once, not every tick");

        stone.setType(Material.LECTERN);            // fixed by an admin: written on the next tick
        lectern.refresh();
        assertEquals(1, lectern.writes());
        assertEquals(expectedPages(), pages(book(stone)));
    }

    @Test void anUnloadedChunkIsSkippedQuietlyAndFilledOnceLoaded() {
        assertTrue(locations.set(ADMIN, Kind.LAW_LECTERN, new BlockPos("world", 100, 64, 100)).ok());
        lectern.refresh();
        assertEquals(0, lectern.writes());
        assertEquals(List.of(), logged);
        Block b = lecternAt(100, 64, 100);
        lectern.refresh();
        assertEquals(1, lectern.writes());
        assertNotNull(book(b));
    }

    @Test void aLecternInAMissingWorldIsSkippedWithoutError() {
        assertTrue(locations.set(ADMIN, Kind.LAW_LECTERN, new BlockPos("nether_gone", 1, 2, 3)).ok());
        assertDoesNotThrow(lectern::refresh);
        assertDoesNotThrow(lectern::refresh);
        assertEquals(0, lectern.writes());
        assertEquals(1, logged.size());
    }

    @Test void takingTheLawBookIsCancelledButOtherLecternsAreLeftAlone() {
        Block law = lecternAt(10, 64, 10);
        setLectern(law);
        lectern.refresh();
        Block other = lecternAt(30, 64, 30);
        PlayerMock p = server.addPlayer();

        Lectern lawState = (Lectern) law.getState();
        PlayerTakeLecternBookEvent take = new PlayerTakeLecternBookEvent(p,
            (org.bukkit.inventory.LecternInventory) lawState.getInventory(), lawState);
        server.getPluginManager().callEvent(take);
        assertTrue(take.isCancelled());

        Lectern otherState = (Lectern) other.getState();
        PlayerTakeLecternBookEvent free = new PlayerTakeLecternBookEvent(p,
            (org.bukkit.inventory.LecternInventory) otherState.getInventory(), otherState);
        server.getPluginManager().callEvent(free);
        assertFalse(free.isCancelled());
    }

    // ---------------------------------------------------------------- the book never leaves a lectern

    /** A filled law lectern at 10 64 10. */
    Block filled() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        lectern.refresh();
        assertTrue(lectern.isLawBook(book(b)));
        return b;
    }

    static boolean empty(Block b) {
        ItemStack item = book(b);
        return item == null || item.getType() == Material.AIR;
    }

    @Test void breakingTheLawLecternLeavesNoBookToDrop() {
        Block b = filled();
        BlockBreakEvent e = new BlockBreakEvent(b, server.addPlayer());
        server.getPluginManager().callEvent(e);
        assertFalse(e.isCancelled(), "breaking stays allowed, so admins can move it");
        assertTrue(empty(b));
    }

    @Test void aBrokenAndReplacedLecternIsNoBookFarm() {
        Block b = filled();
        for (int i = 0; i < 3; i++) {
            server.getPluginManager().callEvent(new BlockBreakEvent(b, server.addPlayer()));
            assertTrue(empty(b), "round " + i);
            b.setType(Material.AIR);
            b.setType(Material.LECTERN);
            lectern.refresh();
            assertTrue(lectern.isLawBook(book(b)));
        }
    }

    @Test void explosionsEmptyTheLawLectern() {
        Block b = filled();
        EntityExplodeEvent creeper = new EntityExplodeEvent(server.addPlayer(), b.getLocation(),
            new ArrayList<>(List.of(b)), 1f, ExplosionResult.DESTROY);
        server.getPluginManager().callEvent(creeper);
        assertTrue(empty(b));

        lectern.refresh();
        assertFalse(empty(b));
        Block bed = loadedBlock(12, 64, 10);
        BlockExplodeEvent blast = new BlockExplodeEvent(bed, bed.getState(), new ArrayList<>(List.of(b)), 1f,
            ExplosionResult.DESTROY);
        server.getPluginManager().callEvent(blast);
        assertTrue(empty(b));
    }

    @Test void burningEmptiesTheLawLectern() {
        Block b = filled();
        server.getPluginManager().callEvent(new BlockBurnEvent(b, null));
        assertTrue(empty(b));
    }

    @Test void aCancelledBreakKeepsTheBook() {
        Block b = filled();
        BlockBreakEvent e = new BlockBreakEvent(b, server.addPlayer());
        e.setCancelled(true);
        server.getPluginManager().callEvent(e);
        assertFalse(empty(b));
    }

    @Test void otherLecternsKeepTheirBooks() {
        filled();
        Block other = lecternAt(30, 64, 30);
        ItemStack own = new ItemStack(Material.WRITTEN_BOOK);
        ((Lectern) other.getState()).getInventory().setItem(0, own);
        server.getPluginManager().callEvent(new BlockBreakEvent(other, server.addPlayer()));
        assertEquals(own, book(other));
    }

    @Test void lawBooksAreFilteredFromBlockDropsAndNeverSpawn() {
        Block b = filled();
        ItemStack copy = book(b).clone();
        Item lawItem = world.dropItem(b.getLocation(), copy);
        Item other = world.dropItem(b.getLocation(), new ItemStack(Material.LECTERN));
        BlockDropItemEvent drops = new BlockDropItemEvent(b, b.getState(), server.addPlayer(),
            new ArrayList<>(List.of(lawItem, other)));
        server.getPluginManager().callEvent(drops);
        assertEquals(List.of(other), drops.getItems());

        ItemSpawnEvent spawnLaw = new ItemSpawnEvent(lawItem);
        server.getPluginManager().callEvent(spawnLaw);
        assertTrue(spawnLaw.isCancelled());
        ItemSpawnEvent spawnOther = new ItemSpawnEvent(other);
        server.getPluginManager().callEvent(spawnOther);
        assertFalse(spawnOther.isCancelled());
    }

    @Test void aPlayersOwnBookCannotBePutOnTheLawLectern() {
        Block b = lecternAt(10, 64, 10);
        setLectern(b);
        PlayerInsertLecternBookEvent insert = new PlayerInsertLecternBookEvent(server.addPlayer(), b,
            new ItemStack(Material.WRITABLE_BOOK));
        server.getPluginManager().callEvent(insert);
        assertTrue(insert.isCancelled());
        Block other = lecternAt(30, 64, 30);
        PlayerInsertLecternBookEvent free = new PlayerInsertLecternBookEvent(server.addPlayer(), other,
            new ItemStack(Material.WRITABLE_BOOK));
        server.getPluginManager().callEvent(free);
        assertFalse(free.isCancelled());
    }

    @Test void movingTheLawLecternEmptiesTheOldOne() {
        Block one = filled();
        Block two = lecternAt(20, 64, 20);
        setLectern(two);
        lectern.refresh();
        assertTrue(empty(one));
        assertTrue(lectern.isLawBook(book(two)));
    }

    @Test void anOldLecternInAnUnloadedChunkIsEmptiedOnceReachable() {
        Block one = lecternAt(200, 64, 200);
        setLectern(one);
        lectern.refresh();
        world.unloadChunk(200 >> 4, 200 >> 4);
        Block two = lecternAt(10, 64, 10);
        setLectern(two);
        lectern.refresh();
        assertTrue(lectern.isLawBook(book(one)), "unreachable for now");
        world.loadChunk(200 >> 4, 200 >> 4);
        lectern.refresh();
        assertTrue(empty(one));
    }

    /**
     * The lectern was moved while its chunk was unloaded and the server restarted since, so nothing remembers the
     * old position. On chunk load the lecterns in the chunk are checked (MockBukkit's ChunkMock has no
     * getTileEntities, so the check after that call is tested directly).
     */
    /** Once the old lectern is queued for emptying it is not queued again every second. */
    @Test void anEmptiedOldLecternIsNotQueuedAgain() {
        Block one = lecternAt(200, 64, 200);
        setLectern(one);
        lectern.refresh();
        assertTrue(locations.set(ADMIN, Kind.LAW_LECTERN, new BlockPos("world", 300, 64, 300)).ok()); // unloaded
        lectern.refresh();
        assertTrue(empty(one));
        assertEquals(0, lectern.pendingEmpties());
        world.unloadChunk(200 >> 4, 200 >> 4);
        lectern.refresh();
        lectern.refresh();
        assertEquals(0, lectern.pendingEmpties(), "the old position is not re-queued while the new one is unreachable");
    }

    @Test void aStrayCopyIsEmptiedWhenItsChunkLoads() {
        Block one = filled();
        Block two = lecternAt(20, 64, 20);
        Block players = lecternAt(30, 64, 30);
        ItemStack own = new ItemStack(Material.WRITTEN_BOOK);
        ((Lectern) players.getState()).getInventory().setItem(0, own);
        LawLectern afterRestart = new LawLectern(plugin, laws, locations, clock, text, Logger.getAnonymousLogger());
        setLectern(two);
        afterRestart.refresh();
        afterRestart.emptyStrayCopies(List.of(one, two, players));
        assertTrue(empty(one));
        assertTrue(afterRestart.isLawBook(book(two)), "the current law lectern keeps its book");
        assertEquals(own, book(players), "a player's own book is left alone");
    }

    @Test void rewriteDecision() {
        BlockPos a = new BlockPos("world", 1, 2, 3), b = new BlockPos("world", 4, 5, 6);
        LawLectern.Written w = new LawLectern.Written(a, 7);
        assertTrue(LawLectern.shouldRewrite(null, a, 7, true), "never written");
        assertFalse(LawLectern.shouldRewrite(w, a, 7, true), "same place, same version, book there");
        assertTrue(LawLectern.shouldRewrite(w, a, 8, true), "version changed");
        assertTrue(LawLectern.shouldRewrite(w, b, 7, true), "lectern moved");
        assertTrue(LawLectern.shouldRewrite(w, a, 7, false), "book gone");
    }
}
