package dev.fosse.civics.core.activity;

import java.util.UUID;

/** Decides whether an online player currently counts as away from keyboard. */
public interface AfkSource {
    boolean isAfk(UUID player);

    /** Short human-readable name for logs and the admin status, e.g. {@code internal (5 min)}. */
    String describe();
}
