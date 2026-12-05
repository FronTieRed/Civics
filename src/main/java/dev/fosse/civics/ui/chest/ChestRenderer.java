package dev.fosse.civics.ui.chest;

import dev.fosse.civics.ui.AmountParser;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Field.ChoiceField;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.Field.ToggleField;
import dev.fosse.civics.ui.Renderer;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

/**
 * Java renderer: list and confirm screens as chests, text input through {@link ChatPrompt}, number / choice /
 * toggle input through small picker chests (a large number range through {@link AmountPicker}), long text as a
 * virtual book. Every click in a Civics chest is
 * cancelled and runs the slot's action whatever the click type; the action runs on the next tick.
 */
public final class ChestRenderer implements Renderer, Listener {
    static final int PAGE = 45;
    private static final int CONFIRM_YES = 11;
    private static final int CONFIRM_NO = 15;
    private static final int PICK_MINUS = 10;
    private static final int PICK_VALUE = 13;
    private static final int PICK_PLUS = 16;
    private static final int PICK_BACK = 18;
    private static final int PICK_OK = 22;

    private final Plugin plugin;
    private final UiText text;
    private final ChatPrompt prompt;

    public ChestRenderer(Plugin plugin, UiText text, ChatPrompt prompt) {
        this.plugin = plugin;
        this.text = text;
        this.prompt = prompt;
        Bukkit.getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public void show(Player player, Screen screen) {
        prompt.drop(player.getUniqueId());
        switch (screen) {
            case ListScreen s -> {
                say(player, s.body());
                openList(player, s.title(), s.buttons(), s.back(), null, false, 0);
            }
            case ConfirmScreen s -> {
                say(player, s.body());
                openConfirm(player, s);
            }
            case InputScreen s -> askField(player, s, 0, new ArrayList<>());
            case TextScreen s -> openBook(player, s);
        }
    }

    // ---- list ---------------------------------------------------------------------------------------------

    /** {@code picker}: a choice picker, whose options and Back are terminal answers. */
    private void openList(Player player, String title, List<Button> buttons, Runnable back, Runnable onClose,
            boolean picker, int page) {
        int pages = Math.max(1, (buttons.size() + PAGE - 1) / PAGE);
        int current = Math.clamp(page, 0, pages - 1);
        int from = current * PAGE;
        int to = Math.min(buttons.size(), from + PAGE);
        boolean previous = current > 0;
        boolean next = current < pages - 1;
        boolean nav = previous || next || back != null;
        int buttonRows = pages > 1 ? PAGE / 9 : Math.max(1, (to - from + 8) / 9);
        int size = (buttonRows + (nav ? 1 : 0)) * 9;

        ChestHolder holder = new ChestHolder(onClose);
        Inventory inventory = Bukkit.createInventory(holder, size, UiText.legacy(title));
        holder.attach(inventory);
        for (int i = from; i < to; i++) {
            Button b = buttons.get(i);
            int slot = i - from;
            if (b.enabled()) {
                inventory.setItem(slot, item(b.icon(), b.label()));
                if (picker) {
                    holder.setClosing(slot, b.action());
                } else {
                    holder.set(slot, b.action());
                }
            } else {
                inventory.setItem(slot, item(Material.GRAY_DYE, b.label(), b.disabledReason()));
                holder.set(slot, () -> say(player, b.disabledReason()));
            }
        }
        int row = size - 9;
        if (previous) {
            inventory.setItem(row, item(Material.ARROW, text.plain("menu.previous")));
            holder.set(row, () -> openList(player, title, buttons, back, onClose, picker, current - 1));
        }
        if (back != null) {
            inventory.setItem(row + 4, item(Material.OAK_DOOR, text.plain("menu.back")));
            if (picker) {
                holder.setClosing(row + 4, back);
            } else {
                holder.set(row + 4, back);
            }
        }
        if (next) {
            inventory.setItem(row + 8, item(Material.SPECTRAL_ARROW, text.plain("menu.next")));
            holder.set(row + 8, () -> openList(player, title, buttons, back, onClose, picker, current + 1));
        }
        player.openInventory(inventory);
    }

    // ---- confirm ------------------------------------------------------------------------------------------

    private void openConfirm(Player player, ConfirmScreen s) {
        ChestHolder holder = new ChestHolder(null);
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.legacy(s.title()));
        holder.attach(inventory);
        String yes = s.yes() != null ? s.yes() : text.plain("menu.yes");
        String no = s.no() != null ? s.no() : text.plain("menu.no");
        inventory.setItem(CONFIRM_YES, item(Material.LIME_CONCRETE, yes));
        holder.setClosing(CONFIRM_YES, orNothing(s.onYes()));
        inventory.setItem(CONFIRM_NO, item(Material.RED_CONCRETE, no));
        holder.setClosing(CONFIRM_NO, orNothing(s.onNo()));
        player.openInventory(inventory);
    }

    // ---- input --------------------------------------------------------------------------------------------

    private void askField(Player player, InputScreen s, int index, List<Object> values) {
        if (index >= s.fields().size()) {
            s.onSubmit().accept(List.copyOf(values));
            return;
        }
        Runnable cancel = orNothing(s.onCancel());
        Consumer<Object> answer = value -> {
            List<Object> more = new ArrayList<>(values);
            more.add(value);
            askField(player, s, index + 1, more);
        };
        Field field = s.fields().get(index);
        switch (field) {
            case TextField f -> {
                player.closeInventory();
                prompt.ask(player, f, answer::accept, cancel);
            }
            case NumberField f -> {
                if (AmountParser.typed(f) || f.all()) { // "All" is one click on Java (E§9)
                    AmountPicker.open(player, f, text, answer, cancel);
                } else {
                    openNumber(player, f, answer, cancel);
                }
            }
            case ChoiceField f -> {
                List<Button> options = new ArrayList<>();
                for (int i = 0; i < f.options().size(); i++) {
                    int choice = i;
                    Material icon = i == f.initial() ? Material.LIME_DYE : Material.PAPER;
                    options.add(new Button(f.options().get(i), icon, true, null, () -> answer.accept(choice)));
                }
                openList(player, f.label(), options, cancel, cancel, true, 0);
            }
            case ToggleField f -> openToggle(player, f, answer, cancel);
        }
    }

    private void openNumber(Player player, NumberField f, Consumer<Object> answer, Runnable cancel) {
        ChestHolder holder = new ChestHolder(cancel);
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.legacy(f.label()));
        holder.attach(inventory);
        int[] value = {f.initial()};
        String step = String.valueOf(f.step());
        Runnable redraw = () -> {
            String shown = text.plain("menu.number-value",
                List.of(UiText.strip(f.label()), String.valueOf(value[0])));
            inventory.setItem(PICK_VALUE, item(Material.PAPER, shown));
            say(player, shown); // the value is never hover-only
        };
        redraw.run();
        inventory.setItem(PICK_MINUS, item(Material.RED_STAINED_GLASS_PANE, text.plain("menu.minus", List.of(step))));
        holder.set(PICK_MINUS, () -> {
            value[0] = f.clamp(value[0] - f.step());
            redraw.run();
        });
        inventory.setItem(PICK_PLUS, item(Material.LIME_STAINED_GLASS_PANE, text.plain("menu.plus", List.of(step))));
        holder.set(PICK_PLUS, () -> {
            value[0] = f.clamp(value[0] + f.step());
            redraw.run();
        });
        inventory.setItem(PICK_OK, item(Material.LIME_CONCRETE, text.plain("menu.ok")));
        holder.setClosing(PICK_OK, () -> answer.accept(value[0]));
        inventory.setItem(PICK_BACK, item(Material.OAK_DOOR, text.plain("menu.back")));
        holder.setClosing(PICK_BACK, cancel);
        player.openInventory(inventory);
    }

    private void openToggle(Player player, ToggleField f, Consumer<Object> answer, Runnable cancel) {
        ChestHolder holder = new ChestHolder(cancel);
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.legacy(f.label()));
        holder.attach(inventory);
        inventory.setItem(CONFIRM_YES, item(Material.LIME_DYE, text.plain("menu.toggle-on")));
        holder.setClosing(CONFIRM_YES, () -> answer.accept(true));
        inventory.setItem(CONFIRM_NO, item(Material.GRAY_DYE, text.plain("menu.toggle-off")));
        holder.setClosing(CONFIRM_NO, () -> answer.accept(false));
        inventory.setItem(PICK_BACK, item(Material.OAK_DOOR, text.plain("menu.back")));
        holder.setClosing(PICK_BACK, cancel);
        player.openInventory(inventory);
    }

    // ---- text ---------------------------------------------------------------------------------------------

    private void openBook(Player player, TextScreen s) {
        List<Component> pages = s.pages().stream().map(UiText::legacy).toList();
        player.closeInventory();
        player.openBook(Book.book(UiText.legacy(s.title()), UiText.legacy(text.plain("menu.book-author")), pages));
        // A book cannot carry a button: offer Back as a clickable chat line, with /civics as the fallback.
        Component hint;
        if (s.back() != null) {
            Runnable back = s.back();
            hint = UiText.legacy(text.plain("menu.book-back"))
                .clickEvent(ClickEvent.callback(audience -> back.run()));
        } else {
            hint = UiText.legacy(text.plain("menu.book-menu")).clickEvent(ClickEvent.runCommand("/civics"));
        }
        player.sendMessage(hint);
    }

    // ---- events -------------------------------------------------------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ChestHolder holder)) {
            return;
        }
        event.setCancelled(true);
        int slot = event.getRawSlot();
        if (slot < 0 || slot >= top.getSize()) {
            return;
        }
        Runnable action = holder.action(slot);
        if (action == null || holder.pending() || holder.spent()) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        if (holder.isClosing(slot)) {
            // One answer only: from now on this menu ignores clicks and Esc, and it is closed before the answer runs.
            holder.spend();
            Bukkit.getScheduler().runTask(plugin, () -> {
                Inventory open = player.getOpenInventory().getTopInventory();
                if (open != null && open.getHolder() == holder) {
                    player.closeInventory(); // Reason.PLUGIN: runs nothing
                }
                action.run();
            });
            return;
        }
        holder.pending(true);
        // Opening or closing inventories inside a click event is unsafe; run on the next tick.
        Bukkit.getScheduler().runTask(plugin, () -> {
            holder.pending(false);
            action.run();
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ChestHolder) {
            event.setCancelled(true);
        }
    }

    /** Cancelled again last, in case a listener in between un-cancelled it: menu icons never move. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClickGuard(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ChestHolder) {
            event.setCancelled(true);
        }
    }

    /** See {@link #onClickGuard}. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDragGuard(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ChestHolder) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getReason() != InventoryCloseEvent.Reason.PLAYER) {
            return; // replaced by another menu, closed by us, or the player left
        }
        if (event.getView().getTopInventory().getHolder() instanceof ChestHolder holder
                && !holder.spent() && holder.onPlayerClose() != null) {
            Bukkit.getScheduler().runTask(plugin, holder.onPlayerClose());
        }
    }

    /** Closes every open Civics menu (plugin disable): with the listeners gone their icons could be taken. */
    public void closeAll() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder() instanceof ChestHolder) {
                player.closeInventory();
            }
        }
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    private static Runnable orNothing(Runnable r) {
        return r != null ? r : () -> {};
    }

    static void say(Player player, String legacy) {
        if (legacy != null && !legacy.isBlank()) {
            player.sendMessage(UiText.legacy(legacy));
        }
    }

    static ItemStack item(Material icon, String label) {
        return item(icon, label, null);
    }

    private static ItemStack item(Material icon, String label, String detail) {
        ItemStack stack = new ItemStack(icon);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(UiText.itemName(label));
        if (detail != null && !detail.isBlank()) {
            meta.lore(List.of(UiText.itemName(detail)));
        }
        stack.setItemMeta(meta);
        return stack;
    }
}
