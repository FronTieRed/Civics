package dev.fosse.civics.hook.floodgate;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

class FloodgateHookTest {
    @Test void withoutFloodgateNobodyIsBedrock() {
        MockBukkit.mock();
        try {
            Predicate<UUID> detector = FloodgateHook.detector();
            assertFalse(detector.test(UUID.randomUUID()));
        } finally {
            MockBukkit.unmock();
        }
    }
}
