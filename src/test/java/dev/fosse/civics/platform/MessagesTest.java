package dev.fosse.civics.platform;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class MessagesTest {
    static Messages messages(String yaml) throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        y.loadFromString(yaml);
        return new Messages(y);
    }

    @Test void placeholdersAreNotParsedAsFormatting() throws Exception {
        Messages m = messages("greet: '<green>Hi <0>'");
        assertEquals("Hi <red>Bob§c", PlainTextComponentSerializer.plainText()
            .serialize(m.component("greet", List.of("<red>Bob§c"))));
    }

    @Test void plainNeverEmitsColourCodesFromArguments() throws Exception {
        Messages m = messages("greet: 'Hi <0>'");
        assertEquals("Hi <red>Bobc", m.plain("greet", List.of("<red>Bob§c")));
    }

    @Test void plainRendersTemplateFormatting() throws Exception {
        String s = messages("greet: '<green>Hi <0>'").plain("greet", List.of("Bob"));
        assertTrue(s.startsWith("§a"), s);
        assertTrue(s.contains("Hi Bob"), s);
    }

    @Test void multipleAndRepeatedPlaceholders() throws Exception {
        assertEquals("b-a-b", messages("k: '<1>-<0>-<1>'").plain("k", List.of("a", "b")));
    }

    @Test void unknownKeyIsVisible() throws Exception {
        assertEquals("!nope!", messages("a: b").plain("nope", List.of()));
    }

    @Test void everyKeyUsedInCodeExists() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (var r = new InputStreamReader(Files.newInputStream(Path.of("src/main/resources/messages_en.yml")),
                StandardCharsets.UTF_8)) {
            y.load(r);
        }
        String k = "\"([a-z]+(?:\\.[a-z0-9-]+)+)\"";
        String arg = "[^,]*?,\\s*";
        List<Pattern> shapes = List.of(
            Pattern.compile("Outcome\\.(?:ok|fail)\\(\\s*" + k),
            Pattern.compile("\\.tell\\(\\s*" + arg + k),
            Pattern.compile("\\.announce\\(\\s*" + k),
            Pattern.compile("\\.record\\(\\s*" + arg + arg + k),
            Pattern.compile("\\.(?:plain|component)\\(\\s*" + k));
        List<String> missing = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(f);
                for (Pattern p : shapes) {
                    Matcher m = p.matcher(src);
                    while (m.find()) {
                        if (!y.isString(m.group(1))) {
                            missing.add(f.getFileName() + ": " + m.group(1));
                        }
                    }
                }
            }
        }
        assertEquals(List.of(), missing);
    }
}
