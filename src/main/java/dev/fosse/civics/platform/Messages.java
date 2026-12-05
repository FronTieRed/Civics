package dev.fosse.civics.platform;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.configuration.ConfigurationSection;

/** Renders messages_en.yml entries. Placeholders {@code <0>}, {@code <1>}... are inserted as unparsed text. */
public final class Messages {
    private final Supplier<? extends ConfigurationSection> section;
    private final MiniMessage mini = MiniMessage.miniMessage();

    public Messages(ConfigurationSection section) {
        this(() -> section);
    }

    /** Reads the section through the supplier on every call, so a reload swaps the text behind this object. */
    public Messages(Supplier<? extends ConfigurationSection> section) {
        this.section = section;
    }

    public Component component(String key, List<String> args) {
        String template = section.get().getString(key);
        if (template == null) {
            return Component.text("!" + key + "!");
        }
        List<TagResolver> resolvers = new ArrayList<>();
        for (int i = 0; i < args.size(); i++) {
            resolvers.add(Placeholder.unparsed(String.valueOf(i), args.get(i)));
        }
        return mini.deserialize(template, TagResolver.resolver(resolvers));
    }

    /**
     * Legacy section-sign text. A literal section sign inside an argument would be read as a colour code by
     * the client, so it is removed from arguments before rendering.
     */
    public String plain(String key, List<String> args) {
        List<String> safe = args.stream().map(a -> a.replace("§", "")).toList();
        return LegacyComponentSerializer.legacySection().serialize(component(key, safe));
    }
}
