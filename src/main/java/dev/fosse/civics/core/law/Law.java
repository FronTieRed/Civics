package dev.fosse.civics.core.law;

import java.time.Instant;
import java.util.UUID;

/** One enacted law. Title and text are stored and shown verbatim. */
public record Law(int number, String title, String text, long maxFine, int maxJailMinutes, UUID enactedBy,
                  Instant enactedAt, Instant effectiveAt, Instant repealedAt) {
    public enum Status { PENDING, ACTIVE, REPEALED }

    public Status status(Instant now) {
        if (repealedAt != null) {
            return Status.REPEALED;
        }
        return now.isBefore(effectiveAt) ? Status.PENDING : Status.ACTIVE;
    }
}
