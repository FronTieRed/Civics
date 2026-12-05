package dev.fosse.civics.core.bank;

import java.time.Instant;
import java.util.UUID;

/**
 * One bank action in progress or finished (E§4.3). {@code kind} is {@code deposit} or {@code withdraw};
 * {@code state} is PENDING, DONE, VOID or DISPUTED; {@code beforeCount} is the plain-diamond count at step 1.
 */
public record JournalEntry(long id, UUID player, String kind, int diamonds, long units, long fee, int beforeCount,
                           String state, Instant at) {}
