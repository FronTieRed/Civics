package dev.fosse.civics.ui;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

/**
 * Source of the renderers' own text (Back, Next, prompt hints...), backed by {@code Messages::plain}, so every
 * word a menu shows comes from messages_en.yml.
 */
@FunctionalInterface
public interface UiText {
    /** Legacy section-sign text for a messages_en.yml key. */
    String plain(String key, List<String> args);

    default String plain(String key) {
        return plain(key, List.of());
    }

    /** Legacy section-sign text as a component (the screens carry legacy strings). */
    static Component legacy(String text) {
        return LegacyComponentSerializer.legacySection().deserialize(text == null ? "" : text);
    }

    /** As {@link #legacy}, without the italics Minecraft puts on custom item names. */
    static Component itemName(String text) {
        return legacy(text).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    /** Legacy text with its formatting removed, for use as an argument inside another message. */
    static String strip(String text) {
        return PlainTextComponentSerializer.plainText().serialize(legacy(text));
    }
}
