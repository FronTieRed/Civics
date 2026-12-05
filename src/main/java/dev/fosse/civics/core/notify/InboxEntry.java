package dev.fosse.civics.core.notify;

import java.time.Instant;
import java.util.List;

public record InboxEntry(long id, Instant createdAt, String key, List<String> args) {}
