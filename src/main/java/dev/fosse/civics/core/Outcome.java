package dev.fosse.civics.core;

import java.util.List;

/** Result of a service call: success or failure, with a message key and its arguments. */
public record Outcome(boolean ok, String key, List<String> args) {
    public Outcome {
        args = List.copyOf(args);
    }

    public static Outcome ok(String key, String... args) {
        return new Outcome(true, key, List.of(args));
    }

    public static Outcome fail(String key, String... args) {
        return new Outcome(false, key, List.of(args));
    }
}
