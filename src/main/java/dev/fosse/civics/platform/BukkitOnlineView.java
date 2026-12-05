package dev.fosse.civics.platform;

import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * The notifier's view of the server. Every chat line a service sends goes through here: each player UUID inside an
 * argument becomes that player's latest name, and section signs are dropped from arguments so player-written text
 * (statements, law titles) cannot colour itself on Java clients.
 *
 * <p>Safe to call from any thread (a Vault call may arrive on one): {@link #online()} reads a concurrent snapshot
 * that the main thread keeps current, and {@link #send} hands delivery to the main thread. Register this as a
 * listener so joins and quits keep the snapshot current.
 */
public final class BukkitOnlineView implements OnlineView, Listener {
    private final Plugin plugin;
    private final Server server;
    private final Set<UUID> snapshot = ConcurrentHashMap.newKeySet();
    private final PlayerDirectory directory;
    private final Messages messages;

    /** Construct on the main thread: the snapshot is seeded from the players online now. */
    public BukkitOnlineView(Plugin plugin, PlayerDirectory directory, Messages messages) {
        this.plugin = plugin;
        this.server = plugin.getServer();
        this.directory = directory;
        this.messages = messages;
        refresh();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        snapshot.add(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        snapshot.remove(event.getPlayer().getUniqueId());
    }

    private Set<UUID> refresh() {
        Set<UUID> now = new HashSet<>();
        for (Player p : server.getOnlinePlayers()) {
            now.add(p.getUniqueId());
        }
        snapshot.retainAll(now);
        snapshot.addAll(now);
        return now;
    }

    @Override
    public Set<UUID> online() {
        return server.isPrimaryThread() ? refresh() : new HashSet<>(snapshot);
    }

    @Override
    public void send(UUID to, String key, List<String> args) {
        List<String> safe = directory.names(args).stream().map(a -> a.replace("§", "")).toList();
        Runnable deliver = () -> {
            Player player = server.getPlayer(to);
            if (player != null) {
                player.sendMessage(messages.component(key, safe));
            }
        };
        if (server.isPrimaryThread()) {
            deliver.run();
        } else {
            server.getScheduler().runTask(plugin, deliver);
        }
    }
}
