package dev.fosse.civics.core.notify;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record RecordEntry(long id, RecordType type, Instant at, UUID actor, String key, List<String> args) {}
