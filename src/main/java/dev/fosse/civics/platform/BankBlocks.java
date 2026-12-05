package dev.fosse.civics.platform;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.entity.EntityExplodeEvent;

/**
 * Bank blocks (E§4.1), stored in {@code bank_blocks} and mirrored in memory, since {@link #near} is asked on every
 * bank screen. An admin sets and unsets them; a bank block that is broken, burnt or blown up simply stops being one
 * (registered as a listener for that). Main thread only.
 */
public final class BankBlocks implements Listener {
    private final Database db;
    private final Supplier<Settings> settings;
    private final Set<BlockPos> blocks = new HashSet<>();

    public BankBlocks(Database db, Supplier<Settings> settings) {
        this.db = db;
        this.settings = settings;
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT world, x, y, z FROM bank_blocks");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    blocks.add(new BlockPos(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
                }
            }
        });
    }

    static BlockPos pos(Block b) {
        return new BlockPos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    /** Makes the block a bank; false if it already was one. */
    public boolean add(Block block) {
        BlockPos p = pos(block);
        if (blocks.contains(p)) {
            return false;
        }
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "INSERT OR IGNORE INTO bank_blocks(world, x, y, z) VALUES(?,?,?,?)")) {
                ps.setString(1, p.world());
                ps.setInt(2, p.x());
                ps.setInt(3, p.y());
                ps.setInt(4, p.z());
                ps.executeUpdate();
            }
        });
        blocks.add(p);
        return true;
    }

    /** Stops the block being a bank; false if it was not one. */
    public boolean remove(Block block) {
        BlockPos p = pos(block);
        if (!blocks.contains(p)) {
            return false;
        }
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                "DELETE FROM bank_blocks WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
                ps.setString(1, p.world());
                ps.setInt(2, p.x());
                ps.setInt(3, p.y());
                ps.setInt(4, p.z());
                ps.executeUpdate();
            }
        });
        blocks.remove(p);
        return true;
    }

    public boolean isBank(Block block) {
        return blocks.contains(pos(block));
    }

    /**
     * True when the player stands in the same world as a bank block and within {@code bank-reach} blocks of it,
     * measured from the player's feet to the centre of the block.
     */
    public boolean near(Player player) {
        Location at = player.getLocation();
        if (at.getWorld() == null) {
            return false;
        }
        String world = at.getWorld().getName();
        double reach = settings.get().economy().bankReach();
        double reachSq = reach * reach;
        for (BlockPos b : blocks) {
            if (!b.world().equals(world)) {
                continue;
            }
            double dx = b.x() + 0.5 - at.getX();
            double dy = b.y() + 0.5 - at.getY();
            double dz = b.z() + 0.5 - at.getZ();
            if (dx * dx + dy * dy + dz * dz <= reachSq) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- a destroyed bank block stops being a bank

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        remove(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        remove(e.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().forEach(this::remove);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().forEach(this::remove);
    }
}
