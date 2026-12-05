package dev.fosse.civics.ui;

import dev.fosse.civics.platform.Messages;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;

/** The real messages_en.yml as a {@link UiText}, so tests see the same chrome text players see. */
public final class TestText {
    private TestText() {}

    public static UiText messages() {
        YamlConfiguration y = new YamlConfiguration();
        try (var r = new InputStreamReader(Files.newInputStream(Path.of("src/main/resources/messages_en.yml")),
                StandardCharsets.UTF_8)) {
            y.load(r);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return new Messages(y)::plain;
    }
}
