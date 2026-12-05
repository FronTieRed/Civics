package dev.fosse.civics.ui;

import org.bukkit.entity.Player;

/** Shows a {@link Screen} to a player, as a chest or as a form. */
public interface Renderer {
    void show(Player player, Screen screen);
}
