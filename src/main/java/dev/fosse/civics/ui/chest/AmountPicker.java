package dev.fosse.civics.ui.chest;

import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.UiText;
import java.util.List;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

/**
 * Java entry for a large amount range, and for any "everything" field whatever its range (E§9: Deposit and
 * Withdraw offer All): one chest with −100 · −10 · −1 · value · +1 · +10 · +100 on the middle row, then Cancel,
 * OK and (for an "everything" field) All. Every change is clamped to the field's range and every button is one
 * click.
 */
final class AmountPicker {
    /** Steps of the − / + buttons, as multiples of the field's step, in slot order. */
    private static final int[] DELTAS = {-100, -10, -1, 0, 1, 10, 100};
    private static final int FIRST = 10;
    private static final int VALUE = 13;
    private static final int CANCEL = 18;
    private static final int OK = 22;
    private static final int ALL = 24;

    private AmountPicker() {}

    static void open(Player player, NumberField f, UiText text, Consumer<Object> answer, Runnable cancel) {
        ChestHolder holder = new ChestHolder(cancel);
        Inventory inventory = Bukkit.createInventory(holder, 27, UiText.legacy(f.label()));
        holder.attach(inventory);
        int[] value = {f.initial()};
        Runnable redraw = () -> {
            String shown = text.plain("menu.number-value",
                List.of(UiText.strip(f.label()), String.valueOf(value[0])));
            inventory.setItem(VALUE, ChestRenderer.item(Material.PAPER, shown));
            ChestRenderer.say(player, shown); // the value is never hover-only
        };
        redraw.run();
        for (int i = 0; i < DELTAS.length; i++) {
            int delta = DELTAS[i];
            if (delta == 0) {
                continue;
            }
            int slot = FIRST + i;
            String amount = String.valueOf(Math.abs(delta));
            inventory.setItem(slot, delta < 0
                ? ChestRenderer.item(Material.RED_STAINED_GLASS_PANE, text.plain("menu.minus", List.of(amount)))
                : ChestRenderer.item(Material.LIME_STAINED_GLASS_PANE, text.plain("menu.plus", List.of(amount))));
            holder.set(slot, () -> {
                value[0] = f.clamp((int) Math.clamp((long) value[0] + (long) delta * f.step(), Integer.MIN_VALUE,
                    Integer.MAX_VALUE));
                redraw.run();
            });
        }
        inventory.setItem(CANCEL, ChestRenderer.item(Material.OAK_DOOR, text.plain("menu.cancel")));
        holder.setClosing(CANCEL, cancel);
        inventory.setItem(OK, ChestRenderer.item(Material.LIME_CONCRETE, text.plain("menu.ok")));
        holder.setClosing(OK, () -> answer.accept(value[0]));
        if (f.all()) {
            inventory.setItem(ALL, ChestRenderer.item(Material.HOPPER, text.plain("menu.all")));
            holder.set(ALL, () -> {
                value[0] = f.max();
                redraw.run();
            });
        }
        player.openInventory(inventory);
    }
}
