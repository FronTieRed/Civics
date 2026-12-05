package dev.fosse.civics.hook.luckperms;

import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.group.Group;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.matcher.NodeMatcher;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.PrefixNode;
import net.luckperms.api.node.types.WeightNode;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Mirrors office holders into the LuckPerms groups civics_leader, civics_police and civics_judge.
 * LuckPerms futures complete off the main thread; nothing here touches Bukkit state from them.
 */
public final class LuckPermsGroupSync implements GroupSync {
    private final LuckPerms api;
    private final Logger log;

    /** @param groups the config.yml {@code groups} section: leader|police|judge, each with prefix and weight. */
    public LuckPermsGroupSync(LuckPerms api, ConfigurationSection groups, Logger log) {
        this.api = api;
        this.log = log;
        for (Office office : Office.values()) {
            ConfigurationSection cfg = groups.getConfigurationSection(office.name().toLowerCase(Locale.ROOT));
            String prefix = cfg == null ? "" : cfg.getString("prefix", "");
            int weight = cfg == null ? 0 : cfg.getInt("weight", 0);
            ensureGroup(office.groupName(), prefix, weight);
        }
    }

    private void ensureGroup(String name, String prefix, int weight) {
        api.getGroupManager().loadGroup(name).thenCompose(existing -> {
            if (existing.isPresent()) {
                return java.util.concurrent.CompletableFuture.<Void>completedFuture(null);
            }
            return api.getGroupManager().createAndLoadGroup(name).thenCompose(group -> {
                configure(group, prefix, weight);
                return api.getGroupManager().saveGroup(group);
            });
        }).exceptionally(t -> {
            log.log(Level.WARNING, "Could not create LuckPerms group " + name, t);
            return null;
        });
    }

    private static void configure(Group group, String prefix, int weight) {
        group.data().add(PrefixNode.builder(prefix, weight).build());
        group.data().add(WeightNode.builder(weight).build());
    }

    @Override
    public void set(UUID player, Office office, boolean member) {
        InheritanceNode node = InheritanceNode.builder(office.groupName()).build();
        api.getUserManager().modifyUser(player, user -> {
            if (member) {
                user.data().add(node);
            } else {
                user.data().remove(node);
            }
        }).exceptionally(t -> {
            log.log(Level.WARNING, "Could not update LuckPerms group for " + player, t);
            return null;
        });
    }

    @Override
    public void reconcile(Map<UUID, Office> holders) {
        for (Office office : Office.values()) {
            InheritanceNode node = InheritanceNode.builder(office.groupName()).build();
            api.getUserManager().<Node>searchAll(NodeMatcher.key(node)).thenAccept(found -> {
                for (UUID uuid : found.keySet()) {
                    if (holders.get(uuid) != office) {
                        set(uuid, office, false);
                    }
                }
                holders.forEach((uuid, held) -> {
                    if (held == office && !found.containsKey(uuid)) {
                        set(uuid, office, true);
                    }
                });
            }).exceptionally(t -> {
                log.log(Level.WARNING, "Could not reconcile LuckPerms group " + office.groupName(), t);
                return null;
            });
        }
    }
}
