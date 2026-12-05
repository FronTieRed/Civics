package dev.fosse.civics.platform;

import dev.fosse.civics.core.activity.AfkSource;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;

/** Reads Purpur's {@code Player#isAfk()} reflectively, so the plugin compiles and runs on plain Paper too. */
public final class PurpurAfkSource implements AfkSource {
    private final MethodHandle isAfk; // (Object) -> boolean
    private final Function<UUID, ?> onlinePlayer;
    private final IntSupplier idleTimeoutMinutes;
    private final Consumer<String> warn;
    private volatile boolean warned;

    public PurpurAfkSource(MethodHandle isAfk, Function<UUID, ?> onlinePlayer, IntSupplier idleTimeoutMinutes) {
        this(isAfk, onlinePlayer, idleTimeoutMinutes, msg -> {});
    }

    public PurpurAfkSource(MethodHandle isAfk, Function<UUID, ?> onlinePlayer, IntSupplier idleTimeoutMinutes,
                           Consumer<String> warn) {
        this.isAfk = isAfk.asType(MethodType.methodType(boolean.class, Object.class));
        this.onlinePlayer = onlinePlayer;
        this.idleTimeoutMinutes = idleTimeoutMinutes;
        this.warn = warn;
    }

    /** A public no-argument {@code boolean isAfk()} on {@code playerType}, or empty when there is none. */
    public static Optional<MethodHandle> findIsAfk(Class<?> playerType) {
        try {
            return Optional.of(MethodHandles.publicLookup()
                    .findVirtual(playerType, "isAfk", MethodType.methodType(boolean.class)));
        } catch (NoSuchMethodException | IllegalAccessException e) {
            return Optional.empty();
        }
    }

    @Override public boolean isAfk(UUID player) {
        Object p = onlinePlayer.apply(player);
        if (p == null) {
            return true;
        }
        try {
            return (boolean) isAfk.invokeExact(p);
        } catch (Throwable t) {
            if (!warned) {
                warned = true;
                warn.accept("Purpur isAfk failed, treating players as active: " + t);
            }
            return false;
        }
    }

    @Override public String describe() {
        return "Purpur (idle timeout " + idleTimeoutMinutes.getAsInt() + " min)";
    }
}
