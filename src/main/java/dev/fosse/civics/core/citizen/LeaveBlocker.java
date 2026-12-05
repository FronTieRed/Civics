package dev.fosse.civics.core.citizen;

import dev.fosse.civics.core.Outcome;
import java.util.Optional;
import java.util.UUID;

/** Vetoes a citizen leaving; return a failing Outcome to block. */
public interface LeaveBlocker {
    Optional<Outcome> blocks(UUID citizen);
}
