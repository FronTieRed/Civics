package dev.fosse.civics.core.activity;

import dev.fosse.civics.core.Settings.AfkMode;
import java.util.Optional;

/** Picks the AFK source at enable and on reload (E§6.4). */
public final class AfkSelection {
    private AfkSelection() {}

    /** Log sink that keeps warnings distinguishable from info. */
    public interface Log {
        void info(String message);

        void warn(String message);
    }

    public static AfkSource choose(AfkMode mode, Optional<AfkSource> purpur, int idleTimeoutMinutes,
                                   AfkSource internal, Log log) {
        switch (mode) {
            case INTERNAL -> {
                return use(internal, log);
            }
            case PURPUR -> {
                if (purpur.isEmpty()) {
                    log.warn("afk-source is purpur but this server has no Purpur AFK; using " + internal.describe());
                    return internal;
                }
                if (idleTimeoutMinutes == 0) {
                    log.warn("Purpur idle timeout is 0: nobody will ever be AFK until a timeout is set");
                }
                return use(purpur.get(), log);
            }
            default -> {
                if (purpur.isPresent() && idleTimeoutMinutes != 0) {
                    return use(purpur.get(), log);
                }
                if (purpur.isPresent()) {
                    log.info("Purpur idle timeout is 0, using " + internal.describe());
                    return internal;
                }
                return use(internal, log);
            }
        }
    }

    private static AfkSource use(AfkSource source, Log log) {
        log.info("AFK source in use: " + source.describe());
        return source;
    }
}
