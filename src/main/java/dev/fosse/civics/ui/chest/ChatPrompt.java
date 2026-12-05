package dev.fosse.civics.ui.chest;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.UiText;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/**
 * Java text input: the player's next chat message (or messages, for multi-line fields, until the done word) is
 * taken as the answer instead of being broadcast. The text is passed on verbatim as plain text.
 */
public final class ChatPrompt implements Listener {
    private record Pending(TextField field, Consumer<String> onText, Runnable onCancel, List<String> lines) {}

    private final Plugin plugin;
    private final UiText text;
    private final Supplier<Settings> settings;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    /** Chat events taken as a prompt answer, so the guard re-cancels them even if the answer was handled already. */
    private final Set<AsyncChatEvent> taken = Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public ChatPrompt(Plugin plugin, UiText text, Supplier<Settings> settings) {
        this.plugin = plugin;
        this.text = text;
        this.settings = settings;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    /** Asks for {@code field}; replaces any earlier prompt of this player. Handlers run on the main thread. */
    public void ask(Player player, TextField field, Consumer<String> onText, Runnable onCancel) {
        pending.put(player.getUniqueId(), new Pending(field, onText, onCancel, new ArrayList<>()));
        hint(player, field);
    }

    /** Forgets the player's prompt without running anything. */
    public void drop(UUID player) {
        pending.remove(player);
    }

    /** Forgets every prompt without running anything (plugin disable). */
    public void dropAll() {
        pending.clear();
    }

    public boolean isAsking(UUID player) {
        return pending.containsKey(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Player player = event.getPlayer();
        Pending p = pending.get(player.getUniqueId());
        if (p == null) {
            return;
        }
        event.setCancelled(true);
        taken.add(event);
        String message = PlainTextComponentSerializer.plainText().serialize(event.originalMessage());
        Bukkit.getScheduler().runTask(plugin, () -> handle(player, p, message));
    }

    /** Cancelled again last, in case a listener in between un-cancelled it: an answer is never broadcast. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onChatGuard(AsyncChatEvent event) {
        if (taken.remove(event) || pending.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }

    private void handle(Player player, Pending p, String message) {
        UUID id = player.getUniqueId();
        if (pending.get(id) != p) {
            return; // dropped, replaced or answered in the meantime
        }
        Settings s = settings.get();
        String word = message.trim();
        if (word.equalsIgnoreCase(s.cancelWord())) {
            pending.remove(id, p);
            tell(player, text.plain("menu.cancelled"));
            p.onCancel().run();
            return;
        }
        int max = p.field().maxLength();
        if (p.field().multiline()) {
            if (word.equalsIgnoreCase(s.doneWord())) {
                pending.remove(id, p);
                p.onText().accept(String.join("\n", p.lines()));
                return;
            }
            int length = String.join("\n", p.lines()).length() + (p.lines().isEmpty() ? 0 : 1) + message.length();
            if (max > 0 && length > max) {
                tell(player, text.plain("menu.too-long", List.of(String.valueOf(max))));
                hint(player, p.field());
                return;
            }
            p.lines().add(message);
            if (max > 0) {
                tell(player, text.plain("menu.prompt-line-added",
                    List.of(String.valueOf(length), String.valueOf(max), s.doneWord())));
            } else {
                tell(player, text.plain("menu.prompt-line-added-open", List.of(String.valueOf(length), s.doneWord())));
            }
            return;
        }
        if (max > 0 && message.length() > max) {
            tell(player, text.plain("menu.too-long", List.of(String.valueOf(max))));
            hint(player, p.field());
            return;
        }
        pending.remove(id, p);
        p.onText().accept(message);
    }

    private void hint(Player player, TextField field) {
        Settings s = settings.get();
        String label = UiText.strip(field.label());
        if (field.multiline()) {
            tell(player, text.plain("menu.prompt-multiline", List.of(label, s.doneWord(), s.cancelWord())));
        } else {
            tell(player, text.plain("menu.prompt", List.of(label, s.cancelWord())));
        }
        if (field.placeholder() != null && !field.placeholder().isBlank()) {
            tell(player, text.plain("menu.prompt-example", List.of(UiText.strip(field.placeholder()))));
        }
    }

    private static void tell(Player player, String legacy) {
        player.sendMessage(UiText.legacy(legacy));
    }
}
