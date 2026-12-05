package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CivicsConfigTest {
    @TempDir Path folder;

    /** The shipped files, read from src/main/resources the way the plugin reads them from its jar. */
    static final Function<String, InputStream> SHIPPED = name -> CivicsConfigTest.class.getResourceAsStream("/" + name);

    CivicsConfig config() {
        return new CivicsConfig(folder, SHIPPED);
    }

    void write(String name, String text) throws Exception {
        Files.writeString(folder.resolve(name), text, StandardCharsets.UTF_8);
    }

    void edit(String name, String from, String to) throws Exception {
        String s = Files.readString(folder.resolve(name), StandardCharsets.UTF_8);
        assertTrue(s.contains(from), name + " has no '" + from + "'");
        write(name, s.replace(from, to));
    }

    @Test void firstLoadWritesTheShippedFilesAndTheirValuesAreTheDefaults() {
        CivicsConfig c = config();
        c.load();
        for (String f : List.of("config.yml", "charter.yml", "messages_en.yml")) {
            assertTrue(Files.isRegularFile(folder.resolve(f)), f);
        }
        assertEquals(Settings.defaults(), c.settings());
        assertEquals("&6[President] ", c.groups().getString("leader.prefix"));
        assertEquals(80, c.groups().getInt("police.weight"));
        assertEquals("Civics configuration reloaded.", strip(c.messages().plain("command.reloaded", List.of())));
    }

    @Test void existingFilesAreNotOverwritten() throws Exception {
        Files.createDirectories(folder);
        write("charter.yml", "nominations: 1m\nvoting: 1m\n");
        CivicsConfig c = config();
        c.load();
        assertEquals(Duration.ofMinutes(1), c.settings().nominations());
        assertEquals(Duration.ofMinutes(1), c.settings().voting());
        assertEquals("nominations: 1m\nvoting: 1m\n", Files.readString(folder.resolve("charter.yml")));
    }

    @Test void reloadSwapsSettingsAndMessagesBehindTheSameObjects() throws Exception {
        CivicsConfig c = config();
        c.load();
        Messages messages = c.messages();
        edit("charter.yml", "nominations: 48h", "nominations: 1m");
        edit("config.yml", "leader-title: President", "leader-title: Mayor");
        edit("messages_en.yml", "Civics configuration reloaded.", "Reloaded it.");
        c.load();
        assertEquals(Duration.ofMinutes(1), c.settings().nominations());
        assertEquals("Mayor", c.settings().leaderTitle());
        assertSame(messages, c.messages());
        assertEquals("Reloaded it.", strip(messages.plain("command.reloaded", List.of())));
    }

    @Test void invalidSettingKeepsTheOldValuesAndThrows() throws Exception {
        CivicsConfig c = config();
        c.load();
        edit("charter.yml", "nominations: 48h", "nominations: 1m");
        edit("config.yml", "min-turnout: 3", "min-turnout: lots");
        edit("messages_en.yml", "Civics configuration reloaded.", "Reloaded it.");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, c::load);
        assertTrue(e.getMessage().contains("min-turnout"), e.getMessage());
        assertEquals(Settings.defaults(), c.settings());
        assertEquals("Civics configuration reloaded.", strip(c.messages().plain("command.reloaded", List.of())));
    }

    @Test void brokenYamlKeepsTheOldValuesAndThrows() throws Exception {
        CivicsConfig c = config();
        c.load();
        edit("charter.yml", "nominations: 48h", "nominations: 1m");
        write("messages_en.yml", "command: [unclosed\n");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, c::load);
        assertTrue(e.getMessage().contains("messages_en.yml"), e.getMessage());
        assertEquals(Duration.ofHours(48), c.settings().nominations());
        assertEquals("Civics configuration reloaded.", strip(c.messages().plain("command.reloaded", List.of())));
    }

    @Test void aMessageMissingFromTheServerFileFallsBackToTheShippedText() throws Exception {
        Files.createDirectories(folder);
        write("messages_en.yml", "command:\n  reloaded: 'Done.'\n");
        CivicsConfig c = config();
        c.load();
        assertEquals("Done.", strip(c.messages().plain("command.reloaded", List.of())));
        assertEquals("Only players can use this command.",
            strip(c.messages().plain("command.players-only", List.of())));
    }

    static String strip(String legacy) {
        return legacy.replaceAll("§.", "");
    }
}
