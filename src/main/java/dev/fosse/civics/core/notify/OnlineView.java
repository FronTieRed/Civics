package dev.fosse.civics.core.notify;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** The notifier's window onto who is online and how to reach them. */
public interface OnlineView {
    Set<UUID> online();

    void send(UUID to, String key, List<String> args);
}
