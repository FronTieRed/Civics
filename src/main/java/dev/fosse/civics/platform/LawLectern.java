package dev.fosse.civics.platform;

import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.law.LawBookPages;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.ui.UiText;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Lectern;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;

/**
 * Keeps a written copy of the law book ({@link LawBookPages}) on the lectern at {@link Kind#LAW_LECTERN}. {@link
 * #refresh()} runs every second and writes only when the law book changed, the lectern moved, or the book is gone.
 * Nobody can take the book. If the stored block is no longer a lectern (or its world is gone) this is logged once
 * and skipped until it is fixed; an unloaded chunk is skipped quietly.
 */
public final class LawLectern implements Listener {
    /** What was last written, and where. */
    record Written(BlockPos pos, long version) {}

    private final Server server;
    private final LawService laws;
    private final Locations locations;
    private final Clock clock;
    private final UiText text;
    private final Logger log;
    private final Set<BlockPos> warned = new HashSet<>();
    private Written written;
    private int writes;

    public LawLectern(Server server, LawService laws, Locations locations, Clock clock, UiText text, Logger log) {
        this.server = server;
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
        ItemStack current = lectern.getInventory().getItem(0);
        boolean hasBook = current != null && current.getType() == Material.WRITTEN_BOOK;
        if (!shouldRewrite(written, pos, version, hasBook)) {
            return;
        }
        lectern.getInventory().setItem(0, book());
        if (block.getBlockData() instanceof org.bukkit.block.data.type.Lectern data && !data.hasBook()) {
            data.setHasBook(true);
            block.setBlockData(data, false);
        }
        written = new Written(pos, version);
        writes++;
    }

    /** How many times a book was written; for tests. */
    int writes() {
        return writes;
    }

    private ItemStack book() {
        List<String> pages = LawBookPages.render(laws.all(), clock.instant(), k -> UiText.strip(text.plain(k)));
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.setTitle(UiText.strip(text.plain("lawbook.title")));
        meta.setAuthor(UiText.strip(text.plain("menu.book-author")));
        meta.addPages(pages.stream().map(Component::text).toArray(Component[]::new));
        book.setItemMeta(meta);
        return book;
    }

    private void warnOnce(BlockPos pos, String why) {
        if (warned.add(pos)) {
            log.warning("The law lectern at " + pos.world() + " " + pos.x() + " " + pos.y() + " " + pos.z()
                + " cannot be filled: " + why + ". Look at a lectern and run /civics admin set lectern.");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTake(PlayerTakeLecternBookEvent event) {
        Lectern lectern = event.getLectern();
        BlockPos pos = new BlockPos(lectern.getWorld().getName(), lectern.getX(), lectern.getY(), lectern.getZ());
        if (locations.get(Kind.LAW_LECTERN).filter(pos::equals).isPresent()) {
            event.setCancelled(true);
        }
    }
}
