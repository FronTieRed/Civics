package dev.fosse.civics.core.office;

import java.util.Map;
import java.util.UUID;

/** Mirrors office holders into permission groups. Powers are never read back from it. */
public interface GroupSync {
    void set(UUID player, Office office, boolean member);

    /** Make group membership match exactly {@code holders}. */
    void reconcile(Map<UUID, Office> holders);
}
