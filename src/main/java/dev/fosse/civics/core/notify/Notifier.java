package dev.fosse.civics.core.notify;

import java.util.UUID;

public interface Notifier {
    /** Deliver now if online, otherwise store in the inbox. */
    void tell(UUID to, String key, String... args);

    /** Send to everyone online; store for every offline citizen. */
    void announce(String key, String... args);

    /** Append to the public record. */
    void record(RecordType type, UUID actor, String key, String... args);
}
