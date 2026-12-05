package dev.fosse.civics.ui.form;

import dev.fosse.civics.hook.floodgate.FloodgateHook;
import dev.fosse.civics.ui.AmountParser;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Field.ChoiceField;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.Field.ToggleField;
import dev.fosse.civics.ui.Renderer;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.response.CustomFormResponse;

/**
 * Bedrock renderer: list → SimpleForm, confirm → ModalForm, input → one CustomForm (a large number range as a
 * validated text input, E§9), text → SimpleForm with a Back button. Forms are built by {@link #build} without a
 * server and sent through an injected sender; every response handler hops to the main thread through the injected
 * {@code sync}.
 *
 * <p>Uses Cumulus types, which only exist when Floodgate is installed: construct this class only then.
 */
public final class FormRenderer implements Renderer {
    private final UiText text;
    private final BiConsumer<UUID, Form> sender;
    private final BiConsumer<UUID, String> tell;
    private final Consumer<Runnable> sync;

    /**
     * @param sender sends a built form to a Bedrock player
     * @param tell   sends a legacy section-sign chat line to a player
     * @param sync   runs a task on the server main thread
     */
    public FormRenderer(UiText text, BiConsumer<UUID, Form> sender, BiConsumer<UUID, String> tell,
            Consumer<Runnable> sync) {
        this.text = text;
        this.sender = sender;
        this.tell = tell;
        this.sync = sync;
    }

    /** The production wiring: Floodgate sends, chat via Bukkit, handlers through {@code runTask}. */
    public static FormRenderer forServer(Plugin plugin, UiText text) {
        return new FormRenderer(text, FloodgateHook::send, (id, line) -> {
            Player player = Bukkit.getPlayer(id);
            if (player != null) {
                player.sendMessage(UiText.legacy(line));
            }
        }, task -> Bukkit.getScheduler().runTask(plugin, task));
    }

    @Override
    public void show(Player player, Screen screen) {
        sender.accept(player.getUniqueId(), build(player.getUniqueId(), screen));
    }

    /** Builds the form for {@code screen}; {@code viewer} is who answers (for re-sending and chat replies). */
    public Form build(UUID viewer, Screen screen) {
        return switch (screen) {
            case ListScreen s -> list(viewer, s);
            case ConfirmScreen s -> confirm(s);
            case InputScreen s -> input(viewer, s, null, null);
            case TextScreen s -> text(s);
        };
    }

    private Form list(UUID viewer, ListScreen s) {
        SimpleForm.Builder form = SimpleForm.builder().title(s.title()).content(orEmpty(s.body()));
        for (Button b : s.buttons()) {
            form.button(b.enabled() ? b.label() : text.plain("menu.disabled",
                List.of(UiText.strip(b.label()), UiText.strip(b.disabledReason()))));
        }
        if (s.back() != null) {
            form.button(text.plain("menu.back"));
        }
        form.validResultHandler(response -> sync.accept(() -> {
            int id = response.clickedButtonId();
            if (id < s.buttons().size()) {
                Button b = s.buttons().get(id);
                if (b.enabled()) {
                    b.action().run();
                } else {
                    tell.accept(viewer, orEmpty(b.disabledReason()));
                    sender.accept(viewer, list(viewer, s));
                }
            } else if (s.back() != null) {
                s.back().run();
            }
        }));
        return form.build();
    }

    private Form confirm(ConfirmScreen s) {
        return ModalForm.builder()
            .title(s.title())
            .content(orEmpty(s.body()))
            .button1(s.yes() != null ? s.yes() : text.plain("menu.yes"))
            .button2(s.no() != null ? s.no() : text.plain("menu.no"))
            .validResultHandler(response -> sync.accept(() -> {
                Runnable r = response.clickedFirst() ? s.onYes() : s.onNo();
                if (r != null) {
                    r.run();
                }
            }))
            .build();
    }

    /** {@code previous} holds the values to pre-fill after a refusal, {@code error} the line explaining it. */
    private Form input(UUID viewer, InputScreen s, List<Object> previous, String error) {
        CustomForm.Builder form = CustomForm.builder().title(s.title());
        if (error != null) {
            form.label(error);
        }
        List<Field> fields = s.fields();
        for (int i = 0; i < fields.size(); i++) {
            Object old = previous != null ? previous.get(i) : null;
            switch (fields.get(i)) {
                case TextField f -> form.input(f.label(), orEmpty(f.placeholder()), old != null ? (String) old : "");
                case NumberField f -> {
                    if (AmountParser.typed(f)) {
                        form.input(f.label(), amountHint(f), old != null ? (String) old : String.valueOf(f.initial()));
                    } else {
                        form.slider(f.label(), f.min(), f.max(), f.step(), old != null ? (Integer) old : f.initial());
                    }
                }
                case ChoiceField f -> form.dropdown(f.label(), f.options(), old != null ? (Integer) old : f.initial());
                case ToggleField f -> form.toggle(f.label(), old != null ? (Boolean) old : f.initial());
            }
        }
        int offset = error != null ? 1 : 0;
        form.validResultHandler(response -> sync.accept(() -> {
            List<Object> values = read(response, fields, offset);
            List<Object> answers = new ArrayList<>(values);
            for (int i = 0; i < fields.size(); i++) {
                String line = null;
                if (fields.get(i) instanceof TextField f && f.maxLength() > 0
                        && ((String) values.get(i)).length() > f.maxLength()) {
                    line = text.plain("menu.form-too-long",
                        List.of(UiText.strip(f.label()), String.valueOf(f.maxLength())));
                } else if (fields.get(i) instanceof NumberField f && AmountParser.typed(f)) {
                    Integer amount = typedAmount(f, (String) values.get(i));
                    if (amount == null) {
                        line = text.plain("menu.amount-invalid", List.of(UiText.strip(f.label()),
                            String.valueOf(f.min()), String.valueOf(f.max())));
                    }
                    answers.set(i, amount);
                }
                if (line != null) {
                    sender.accept(viewer, input(viewer, s, values, line)); // re-asked, with what was typed kept
                    return;
                }
            }
            s.onSubmit().accept(List.copyOf(answers));
        }));
        form.closedResultHandler(() -> sync.accept(() -> {
            if (s.onCancel() != null) {
                s.onCancel().run();
            }
        }));
        return form.build();
    }

    private static List<Object> read(CustomFormResponse response, List<Field> fields, int offset) {
        List<Object> values = new ArrayList<>();
        for (int i = 0; i < fields.size(); i++) {
            int at = i + offset;
            switch (fields.get(i)) {
                case TextField f -> values.add(orEmpty(response.asInput(at)));
                case NumberField f -> values.add(AmountParser.typed(f) ? orEmpty(response.asInput(at))
                    : f.clamp(Math.round(response.asSlider(at))));
                case ChoiceField f -> values.add(response.asDropdown(at));
                case ToggleField f -> values.add(response.asToggle(at));
            }
        }
        return values;
    }

    /** The input's placeholder: the range, and the all word when the field offers "everything". */
    private String amountHint(NumberField f) {
        List<String> args = List.of(String.valueOf(f.min()), String.valueOf(f.max()),
            UiText.strip(text.plain("menu.all")));
        return UiText.strip(text.plain(f.all() ? "menu.amount-hint-all" : "menu.amount-hint", args));
    }

    /** A typed amount: a clean whole number in range, or the all word for an "everything" field; else null. */
    private Integer typedAmount(NumberField f, String typed) {
        if (f.all() && typed.strip().equalsIgnoreCase(UiText.strip(text.plain("menu.all")))) {
            return f.max();
        }
        OptionalLong parsed = AmountParser.parse(typed, f.min(), f.max());
        return parsed.isPresent() ? (int) parsed.getAsLong() : null;
    }

    private Form text(TextScreen s) {
        return SimpleForm.builder()
            .title(s.title())
            .content(String.join("\n\n", s.pages()))
            .button(text.plain("menu.back"))
            .validResultHandler(response -> sync.accept(() -> {
                if (s.back() != null) {
                    s.back().run();
                }
            }))
            .build();
    }

    private static String orEmpty(String s) {
        return s != null ? s : "";
    }
}
