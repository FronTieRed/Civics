package dev.fosse.civics.platform;

import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.ui.screens.BankScreens;
import dev.fosse.civics.ui.screens.Ctx;
import dev.fosse.civics.ui.screens.MainMenu;
import dev.fosse.civics.ui.screens.Money;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;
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
 * hint. A right-click on the Town Hall block opens the main menu, and on a bank block the bank screen, instead of
 * using the block, on Java and Bedrock alike (Bedrock taps arrive as the same main-hand right-click).
 *
 * <p>With the economy module on, a join first settles any interrupted bank action of that player (E§4.3 recovery,
 * before they can act), and an admin is warned about a failed money audit, a locked exchange rate that differs from
 * config.yml, and disputed bank actions.
 */
public final class Listeners implements Listener {
    private final Ctx ctx;
    private final Consumer<UUID> onQuit;

    public Listeners(Ctx ctx) {
        this(ctx, player -> {});
    }

    /** @param onQuit run after the directory update when a player quits (the plugin flushes their activity) */
    public Listeners(Ctx ctx, Consumer<UUID> onQuit) {
        this.ctx = ctx;
        this.onQuit = onQuit;
    }

    /**
     * First of all join handlers (LOWEST): the directory learns the name, then any interrupted bank action is settled
     * against the inventory as it was loaded, before another plugin's join handler can change it.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoinFirst(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        ctx.directory().seen(p.getUniqueId(), p.getName());
        if (ctx.economy()) {
            recover(p);
        }
    }

    /** Last (MONITOR): admin warnings and the inbox hint, which then includes any recovery message. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        if (ctx.economy() && Ctx.isAdmin(p)) {
            warnAdmin(p, ctx.money());
        }
        int unread = ctx.notifier().unread(p.getUniqueId()).size();
        if (unread > 0) {
            ctx.tell(p, "join.inbox-hint", String.valueOf(unread));
        }
    }

    /** The bank tells the player the outcome (completed, cancelled or disputed) itself. */
    private void recover(Player p) {
        Money m = ctx.money();
        try {
            m.bank().recover(p.getUniqueId(), m.inventory().apply(p));
        } catch (RuntimeException e) {
            // The row stays PENDING: the bank stays closed to this player and recovery runs again at the next login.
            p.getServer().getLogger().log(Level.SEVERE,
                "Civics: recovering the bank action of " + p.getName() + " failed", e);
            ctx.tell(p, "bank.recovery-pending");
        }
    }

    private void warnAdmin(Player p, Money m) {
        Ledger.Audit audit = m.ledger().audit();
        if (!audit.ok()) {
            ctx.tell(p, "admin.audit-mismatch", String.valueOf(audit.balances()),
                String.valueOf(audit.minted() - audit.burned()));
        }
        long locked = m.ledger().rate();
        long configured = ctx.settings().get().economy().rate();
        if (locked > 0 && locked != configured) {
            ctx.tell(p, "admin.rate-config-ignored", String.valueOf(configured), String.valueOf(locked));
        }
        int disputed = m.bank().disputed().size();
        if (disputed > 0) {
            ctx.tell(p, "admin.disputed-waiting", String.valueOf(disputed));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player p = event.getPlayer();
        ctx.directory().seen(p.getUniqueId(), p.getName());
        onQuit.accept(p.getUniqueId());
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
        if (ctx.locations().get(Kind.TOWN_HALL).filter(pos::equals).isPresent()) {
            deny(event);
            MainMenu.open(ctx, event.getPlayer());
        } else if (ctx.economy() && ctx.money().banks().isBank(b)) {
            deny(event);
            BankScreens.open(ctx, event.getPlayer());
        }
    }

    private static void deny(PlayerInteractEvent event) {
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
    }
}
