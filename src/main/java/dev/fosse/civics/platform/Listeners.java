package dev.fosse.civics.platform;

import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.ui.screens.Ctx;
import dev.fosse.civics.ui.screens.MainMenu;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

/**
 * Join and quit keep the player directory current (name, last seen); a join with unread inbox entries gets a one-line
 * hint. A right-click on the Town Hall block opens the main menu instead of using the block, on Java and Bedrock
 * alike (Bedrock taps arrive as the same main-hand right-click).
 */
public final class Listeners implements Listener {
    private final Ctx ctx;

    public Listeners(Ctx ctx) {
        this.ctx = ctx;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        ctx.directory().seen(p.getUniqueId(), p.getName());
        int unread = ctx.notifier().unread(p.getUniqueId()).size();
        if (unread > 0) {
            ctx.tell(p, "join.inbox-hint", String.valueOf(unread));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        ctx.directory().seen(p.getUniqueId(), p.getName());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block b = event.getClickedBlock();
        if (b == null) {
            return;
        }
        BlockPos pos = new BlockPos(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        if (ctx.locations().get(Kind.TOWN_HALL).filter(pos::equals).isEmpty()) {
            return;
        }
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        MainMenu.open(ctx, event.getPlayer());
    }
}
