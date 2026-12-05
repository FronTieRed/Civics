package dev.fosse.civics.ui;

import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.entity.Player;

/** Opens a screen with the renderer for the player's edition: forms for Bedrock, chests for Java. */
public final class Menus {
    private final Renderer chest;
    private final Renderer form;
    private final Predicate<UUID> isBedrock;

    /** {@code form} may be null when Floodgate is not installed; everyone then gets chests. */
    public Menus(Renderer chest, Renderer form, Predicate<UUID> isBedrock) {
        this.chest = chest;
        this.form = form;
        this.isBedrock = isBedrock;
    }

    public void open(Player player, Screen screen) {
        Renderer renderer = form != null && isBedrock.test(player.getUniqueId()) ? form : chest;
        renderer.show(player, screen);
    }
}
