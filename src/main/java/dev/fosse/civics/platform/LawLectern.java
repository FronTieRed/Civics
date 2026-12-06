package dev.fosse.civics.platform;

import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.law.LawBookPages;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.ui.UiText;
import io.papermc.paper.event.player.PlayerInsertLecternBookEvent;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Lectern;
import org.bukkit.entity.Item;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Keeps a written copy of the law book ({@link LawBookPages}) on the lectern at {@link Kind#LAW_LECTERN}. {@link
 * #refresh()} runs every second and writes only when the law book changed, the lectern moved, or the book is gone.
 * If the stored block is no longer a lectern (or its world is gone) this is logged once and skipped until it is
 * fixed; an unloaded chunk is skipped quietly.
 *
 * <p>The book never leaves a lectern (spec G36/G37): every copy carries a {@link #KEY} tag, and
 * <ul>
 *   <li>taking it is cancelled;</li>
 *   <li>breaking, exploding or burning a lectern that holds it empties the lectern first, so only the lectern drops;</li>
 *   <li>a tagged book is removed from block drops, and any tagged item that would still spawn in the world is
 *       cancelled (backstop for drop paths not listed here);</li>
 *   <li>when the law lectern moves, the old lectern is emptied: at once if its chunk is loaded, otherwise on a later
 *       refresh or when the chunk loads (which also covers a move made before a restart).</li>
 * </ul>
 */
public final class LawLectern implements Listener {
    /** What was last written, and where. */
    record Written(BlockPos pos, long version) {}

    private final Server server;
    private final NamespacedKey key;
    private final LawService laws;
    private final Locations locations;
    private final Clock clock;
    private final UiText text;
    private final Logger log;
    private final Set<BlockPos> warned = new HashSet<>();
    /** Former law lecterns whose copy could not be removed yet (chunk unloaded). */
    private final Set<BlockPos> toEmpty = new HashSet<>();
    private Written written;
    private int writes;

    public LawLectern(Plugin plugin, LawService laws, Locations locations, Clock clock, UiText text, Logger log) {
        this.server = plugin.getServer();
        this.key = new NamespacedKey(plugin, "law_book");
        this.laws = laws;
        this.locations = locations;
        this.clock = clock;
        this.text = text;
        this.log = log;
    }

    /** The pure decision: write unless the same version is already on this lectern. */
    static boolean shouldRewrite(Written last, BlockPos pos, long version, boolean hasBook) {
        return last == null || !hasBook || last.version() != version || !last.pos().equals(pos);
    }

    public void refresh() {
        Optional<BlockPos> where = locations.get(Kind.LAW_LECTERN);
        if (written != null && !where.equals(Optional.of(written.pos()))) {
            toEmpty.add(written.pos()); // the lectern moved (or was unset): the old copy must go
            written = null;             // queued once; the new position is written when it is reachable
        }
        emptyFormerLecterns(where.orElse(null));
        if (where.isEmpty()) {
            return;
        }
        BlockPos pos = where.get();
        World world = server.getWorld(pos.world());
        if (world == null) {
            warnOnce(pos, "its world is not loaded");
            return;
        }
        if (!world.isChunkLoaded(pos.x() >> 4, pos.z() >> 4)) {
            return;
        }
        Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
        if (block.getType() != Material.LECTERN || !(block.getState() instanceof Lectern lectern)) {
            warnOnce(pos, "the block there is " + block.getType() + ", not a lectern");
            return;
        }
        warned.remove(pos);
        long version = laws.version();
        boolean hasBook = isLawBook(lectern.getInventory().getItem(0));
        if (!shouldRewrite(written, pos, version, hasBook)) {
            return;
        }
        lectern.getInventory().setItem(0, book());
        setHasBook(block, true);
        written = new Written(pos, version);
        writes++;
    }

    /** How many times a book was written; for tests. */
    int writes() {
        return writes;
    }

    /** Former positions still waiting to be emptied; for tests. */
    int pendingEmpties() {
        return toEmpty.size();
    }

    /** Whether the item is a copy of the law book made by this class. */
    boolean isLawBook(ItemStack item) {
        return item != null && item.getType() == Material.WRITTEN_BOOK && item.hasItemMeta()
            && item.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    @SuppressWarnings("deprecation") // String pages on purpose: MockBukkit implements only that API (see setPages below)
    private ItemStack book() {
        // String pages are read as legacy text: a section sign typed into a law would turn into a colour code.
        List<String> pages = LawBookPages.render(laws.all(), clock.instant(), k -> UiText.strip(text.plain(k)))
            .stream().map(page -> page.replace("§", "")).toList();
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.setTitle(UiText.strip(text.plain("lawbook.title")));
        meta.setAuthor(UiText.strip(text.plain("menu.book-author")));
        meta.setPages(pages); // plain text pages; MockBukkit implements only the String page API
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        book.setItemMeta(meta);
        return book;
    }

    /** Takes the law book off this block if it is a lectern holding one. */
    private void empty(Block block) {
        if (block.getType() != Material.LECTERN || !(block.getState() instanceof Lectern lectern)) {
            return;
        }
        if (isLawBook(lectern.getInventory().getItem(0))) {
            lectern.getInventory().setItem(0, null);
            setHasBook(block, false);
        }
    }

    private void emptyFormerLecterns(BlockPos current) {
        for (Iterator<BlockPos> it = toEmpty.iterator(); it.hasNext(); ) {
            BlockPos old = it.next();
            if (old.equals(current)) {
                it.remove();
                continue;
            }
            World world = server.getWorld(old.world());
            if (world == null || !world.isChunkLoaded(old.x() >> 4, old.z() >> 4)) {
                continue; // tried again next second, and on chunk load
            }
            empty(world.getBlockAt(old.x(), old.y(), old.z()));
            it.remove();
        }
    }

    private static void setHasBook(Block block, boolean has) {
        if (block.getBlockData() instanceof org.bukkit.block.data.type.Lectern data && data.hasBook() != has) {
            data.setHasBook(has);
            block.setBlockData(data, false);
        }
    }

    private boolean isCurrent(Block b) {
        return locations.get(Kind.LAW_LECTERN).filter(posOf(b)::equals).isPresent();
    }

    private void warnOnce(BlockPos pos, String why) {
        if (warned.add(pos)) {
            log.warning("The law lectern at " + pos.world() + " " + pos.x() + " " + pos.y() + " " + pos.z()
                + " cannot be filled: " + why + ". Look at a lectern and run /civics admin set lectern.");
        }
    }

    // ---------------------------------------------------------------- the book never leaves a lectern

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTake(PlayerTakeLecternBookEvent event) {
        Lectern lectern = event.getLectern();
        if (isLawBook(event.getBook()) || isCurrent(lectern.getBlock())) {
            event.setCancelled(true);
        }
    }

    /** A player's own book put on the law lectern would be replaced (lost) on the next refresh: refuse it. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInsert(PlayerInsertLecternBookEvent event) {
        if (isCurrent(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        empty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent event) {
        empty(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().forEach(this::empty);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().forEach(this::empty);
    }

    /** Backstop: a law book in a block's drops is removed. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockDrop(BlockDropItemEvent event) {
        event.getItems().removeIf(item -> isLawBook(item.getItemStack()));
    }

    /** Backstop for every other path: a law book never appears as an item in the world. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onItemSpawn(ItemSpawnEvent event) {
        Item item = event.getEntity();
        if (isLawBook(item.getItemStack())) {
            event.setCancelled(true);
        }
    }

    /** A former law lectern in a chunk that was unloaded at the move (or before a restart) is emptied on load. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        List<Block> lecterns = new ArrayList<>();
        // Lecterns only, and no snapshots: this runs for every chunk that loads.
        for (BlockState state : event.getChunk().getTileEntities(b -> b.getType() == Material.LECTERN, false)) {
            if (state instanceof Lectern) {
                lecterns.add(state.getBlock());
            }
        }
        emptyStrayCopies(lecterns);
    }

    /** Empties every given lectern that holds a law book but is not the current law lectern. */
    void emptyStrayCopies(List<Block> lecterns) {
        Optional<BlockPos> current = locations.get(Kind.LAW_LECTERN);
        for (Block b : lecterns) {
            if (current.filter(posOf(b)::equals).isEmpty()) {
                empty(b);
            }
        }
    }

    private static BlockPos posOf(Block b) {
        return new BlockPos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }
}
