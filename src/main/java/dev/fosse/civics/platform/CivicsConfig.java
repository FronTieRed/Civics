package dev.fosse.civics.platform;

import dev.fosse.civics.core.Settings;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.Function;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The three files in the plugin folder: config.yml, charter.yml and messages_en.yml. The first {@link #load()} copies
 * the shipped copy of any file that is missing. Every load reads all three and only then swaps them in, so a load that
 * fails (bad YAML, a bad value) keeps every old value and throws with a message naming the problem. {@link #messages()}
 * is one object for the plugin's lifetime; it reads the current text on every call.
 */
public final class CivicsConfig {
    public static final String CONFIG = "config.yml";
    public static final String CHARTER = "charter.yml";
    public static final String MESSAGES = "messages_en.yml";

    private final Path folder;
    private final Function<String, InputStream> shipped;
    private volatile Settings settings = Settings.defaults();
    private volatile ConfigurationSection groups = new MemoryConfiguration();
    private volatile YamlConfiguration messageText = new YamlConfiguration();
    private final Messages messages = new Messages(() -> messageText);

    /**
     * @param folder  the plugin's data folder
     * @param shipped opens the copy of a file shipped in the jar ({@code JavaPlugin::getResource})
     */
    public CivicsConfig(Path folder, Function<String, InputStream> shipped) {
        this.folder = folder;
        this.shipped = shipped;
    }

    /** Reads all three files. On any problem nothing changes and an {@link IllegalArgumentException} is thrown. */
    public synchronized void load() {
        for (String name : new String[] {CONFIG, CHARTER, MESSAGES}) {
            copyIfMissing(name);
        }
        YamlConfiguration config = read(CONFIG);
        YamlConfiguration charter = read(CHARTER);
        YamlConfiguration text = read(MESSAGES);
        text.setDefaults(shippedYaml(MESSAGES)); // keys the server file lacks show the shipped text
        Settings next = SettingsLoader.load(config, charter);
        ConfigurationSection nextGroups = config.getConfigurationSection("groups");

        settings = next;
        groups = nextGroups != null ? nextGroups : new MemoryConfiguration();
        messageText = text;
    }

    public Settings settings() {
        return settings;
    }

    /** The {@code groups} section of config.yml (LuckPerms prefix and weight per office). */
    public ConfigurationSection groups() {
        return groups;
    }

    public Messages messages() {
        return messages;
    }

    private void copyIfMissing(String name) {
        Path file = folder.resolve(name);
        if (Files.exists(file)) {
            return;
        }
        try (InputStream in = shipped.apply(name)) {
            if (in == null) {
                throw new IllegalStateException("The plugin jar has no " + name);
            }
            Files.createDirectories(folder);
            Files.copy(in, file);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write " + file, e);
        }
    }

    private YamlConfiguration read(String name) {
        Path file = folder.resolve(name);
        YamlConfiguration y = new YamlConfiguration();
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            y.load(r);
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot read " + name + ": " + e.getMessage(), e);
        } catch (InvalidConfigurationException e) {
            throw new IllegalArgumentException(name + " is not valid YAML: " + firstLine(e.getMessage()), e);
        }
        return y;
    }

    private YamlConfiguration shippedYaml(String name) {
        YamlConfiguration y = new YamlConfiguration();
        try (InputStream in = shipped.apply(name)) {
            if (in != null) {
                y.load(new InputStreamReader(in, StandardCharsets.UTF_8));
            }
        } catch (IOException | InvalidConfigurationException e) {
            throw new IllegalStateException("The shipped " + name + " cannot be read", e);
        }
        return y;
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }
}
