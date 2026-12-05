package dev.fosse.civics.platform;

import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.player.PlayerDirectory;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Server;
import org.bukkit.entity.Player;

/**
 * The notifier's view of the server. Every chat line a service sends goes through here: each player UUID inside an
 * argument becomes that player's latest name, and section signs are dropped from arguments so player-written text
 * (statements, law titles) cannot colour itself on Java clients.
 */
public final class BukkitOnlineView implements OnlineView {
    private final Server server;
    private final PlayerDirectory directory;
    private final Messages messages;

    public BukkitOnlineView(Server server, PlayerDirectory directory, Messages messages) {
        this.server = server;
        this.directory = directory;
        this.messages = messages;
    }

    @Override
    public Set<UUID> online() {
        Set<UUID> out = new HashSet<>();
        for (Player p : server.getOnlinePlayers()) {
            out.add(p.getUniqueId());
        }
        return out;
    }

    @Override
    public void send(UUID to, String key, List<String> args) {
        Player player = server.getPlayer(to);
        if (player == null) {
            return;
        }
        List<String> safe = directory.names(args).stream().map(a -> a.replace("§", "")).toList();
        player.sendMessage(messages.component(key, safe));
    }
}
