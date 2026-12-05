package dev.fosse.civics.hook.floodgate;

import java.util.UUID;
import java.util.function.Predicate;
import org.bukkit.Bukkit;
import org.geysermc.cumulus.form.Form;
import org.geysermc.floodgate.api.FloodgateApi;

/**
 * The only class that touches the Floodgate API. Floodgate is a soft dependency: {@link #detector()} is safe to
 * call without it; {@link #send} only when it is enabled.
 */
public final class FloodgateHook {
    private FloodgateHook() {}

    public static boolean present() {
        return Bukkit.getPluginManager().isPluginEnabled("floodgate");
    }

    /** Whether a UUID belongs to a Bedrock player; always false when Floodgate is not enabled. */
    public static Predicate<UUID> detector() {
        if (!present()) {
            return id -> false;
        }
        return Api.detector();
    }

    /** Sends a form to a Bedrock player. Floodgate must be enabled. */
    public static void send(UUID player, Form form) {
        Api.send(player, form);
    }

    /** Holds the Floodgate references so they load only after the presence check. */
    private static final class Api {
        static Predicate<UUID> detector() {
            FloodgateApi api = FloodgateApi.getInstance();
            return api::isFloodgatePlayer;
        }

        static void send(UUID player, Form form) {
            FloodgateApi.getInstance().sendForm(player, form);
        }
    }
}
