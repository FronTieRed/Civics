package dev.fosse.civics.core.activity;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings.AfkMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AfkSelectionTest {
    static AfkSource named(String name) {
        return new AfkSource() {
            @Override public boolean isAfk(UUID p) { return false; }
            @Override public String describe() { return name; }
        };
    }

    @ParameterizedTest
    @CsvSource({
            "AUTO,true,5,purpur,false",
            "AUTO,true,0,internal,false",
            "AUTO,false,5,internal,false",
            "AUTO,false,0,internal,false",
            "PURPUR,true,5,purpur,false",
            "PURPUR,true,0,purpur,true",
            "PURPUR,false,5,internal,true",
            "PURPUR,false,0,internal,true",
            "INTERNAL,true,5,internal,false",
            "INTERNAL,false,0,internal,false"})
    void selectionTable(AfkMode mode, boolean purpurPresent, int timeout, String expected, boolean warns) {
        AfkSource purpur = named("purpur");
        AfkSource internal = named("internal");
        List<String> infos = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        AfkSelection.Log log = new AfkSelection.Log() {
            @Override public void info(String m) { infos.add(m); }
            @Override public void warn(String m) { warnings.add(m); }
        };
        AfkSource chosen = AfkSelection.choose(mode, purpurPresent ? Optional.of(purpur) : Optional.empty(),
                timeout, internal, log);
        assertSame(expected.equals("purpur") ? purpur : internal, chosen);
        assertEquals(warns, !warnings.isEmpty());
        assertFalse(infos.isEmpty() && warnings.isEmpty(), "every choice is logged");
    }
}
