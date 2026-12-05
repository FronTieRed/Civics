package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

public class PurpurAfkSourceTest {
    static final UUID A = new UUID(0, 1);

    // No Purpur on the test classpath, so stand-in classes prove the lookup.
    public static class PurpurLike {
        public boolean afk;
        public boolean isAfk() { return afk; }
    }

    public static class PaperLike {}

    public static class WrongType {
        public String isAfk() { return "no"; }
    }

    public static class Throwing {
        public boolean isAfk() { throw new IllegalStateException("boom"); }
    }

    static MethodHandle handle(Class<?> type) {
        return PurpurAfkSource.findIsAfk(type).orElseThrow();
    }

    @Test void findsIsAfkOnAPurpurLikePlayer() {
        assertTrue(PurpurAfkSource.findIsAfk(PurpurLike.class).isPresent());
    }

    @Test void absentOnPaperLikeAndOnWrongReturnType() {
        assertTrue(PurpurAfkSource.findIsAfk(PaperLike.class).isEmpty());
        assertTrue(PurpurAfkSource.findIsAfk(WrongType.class).isEmpty());
    }

    @Test void mockBukkitPlayerHasNoIsAfk() {
        assertTrue(PurpurAfkSource.findIsAfk(org.bukkit.entity.Player.class).isEmpty());
    }

    @Test void readsTheLiveValueEachCall() {
        PurpurLike p = new PurpurLike();
        var src = new PurpurAfkSource(handle(PurpurLike.class), id -> p, () -> 5);
        assertFalse(src.isAfk(A));
        p.afk = true;
        assertTrue(src.isAfk(A));
    }

    @Test void offlinePlayerCountsAsAfk() {
        assertTrue(new PurpurAfkSource(handle(PurpurLike.class), id -> null, () -> 5).isAfk(A));
    }

    @Test void throwingHandleMeansActiveAndLogsOnce() {
        List<String> warnings = new ArrayList<>();
        var src = new PurpurAfkSource(handle(Throwing.class), id -> new Throwing(), () -> 5, warnings::add);
        assertFalse(src.isAfk(A));
        assertFalse(src.isAfk(A));
        assertEquals(1, warnings.size());
    }

    @Test void describesTheTimeout() {
        assertEquals("Purpur (idle timeout 7 min)",
                new PurpurAfkSource(handle(PurpurLike.class), id -> null, () -> 7).describe());
    }
}
