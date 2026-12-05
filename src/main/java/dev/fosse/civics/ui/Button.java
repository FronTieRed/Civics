package dev.fosse.civics.ui;

import org.bukkit.Material;

/**
 * One option of a {@link Screen.ListScreen}. A disabled button is still shown (greyed, with the reason) so both
 * editions see the same list; pressing it tells the reason in chat instead of running {@code action}.
 */
public record Button(String label, Material icon, boolean enabled, String disabledReason, Runnable action) {

    public static Button of(String label, Material icon, Runnable action) {
        return new Button(label, icon, true, null, action);
    }

    public static Button disabled(String label, Material icon, String reason) {
        return new Button(label, icon, false, reason, () -> {});
    }
}
