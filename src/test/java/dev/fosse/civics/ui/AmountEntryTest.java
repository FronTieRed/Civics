package dev.fosse.civics.ui;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.chest.ChatPrompt;
import dev.fosse.civics.ui.chest.ChestRenderer;
import dev.fosse.civics.ui.form.FormRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.geysermc.cumulus.component.Component;
import org.geysermc.cumulus.component.InputComponent;
import org.geysermc.cumulus.component.util.ComponentType;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.impl.FormDefinition;
import org.geysermc.cumulus.form.impl.FormDefinitions;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation;

/** Amount entry (E§9): the typed parser, the Bedrock text input for large ranges and the Java amount picker. */
class AmountEntryTest {

    @Test void parserAcceptsOnlyCleanWholeNumbersInRange() {             // Review Focus 2
        assertEquals(OptionalLong.of(20), AmountParser.parse(" 20 ", 1, 100));
        assertEquals(OptionalLong.of(1), AmountParser.parse("1", 1, 100));
        assertEquals(OptionalLong.of(100), AmountParser.parse("100", 1, 100));
        for (String s : List.of("", "   ", "12abc", "-5", "+5", "0", "101", "9999999999999", "9999999999999999999",
                "1.5", "1 000", "１２")) {
            assertTrue(AmountParser.parse(s, 1, 100).isEmpty(), s);
        }
        assertTrue(AmountParser.parse(null, 1, 100).isEmpty());
    }

    @Test void onlyRangesOfMoreThanAHundredStepsAreTyped() {
        assertFalse(AmountParser.typed(new NumberField("x", 0, 100, 1, 0)));
        assertTrue(AmountParser.typed(new NumberField("x", 0, 101, 1, 0)));
        assertFalse(AmountParser.typed(new NumberField("x", 0, 200, 5, 0)), "40 steps");
        assertTrue(AmountParser.typed(new NumberField("x", Integer.MIN_VALUE, Integer.MAX_VALUE, 1, 0)),
            "no overflow");
    }

    // ---------------------------------------------------------------- Bedrock

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void respond(Form form, String raw) throws Exception {
        FormDefinition definition = FormDefinitions.instance().definitionFor(form);
        definition.handleFormResponse(form, raw);
    }

    @Test void largeRangeUsesTextOnBedrockAndPickerOnJava() throws Exception {
        UUID viewer = UUID.randomUUID();
        List<Form> sent = new ArrayList<>();
        List<Runnable> queued = new ArrayList<>();
        List<List<Object>> submitted = new ArrayList<>();
        FormRenderer forms = new FormRenderer(TestText.messages(), (id, f) -> sent.add(f), (id, t) -> {},
            queued::add);
        InputScreen screen = new InputScreen("Deposit", List.of(new NumberField("Diamonds", 1, 500, 1, 1, true)),
            submitted::add, () -> {});

        CustomForm f = (CustomForm) forms.build(viewer, screen);
        assertEquals(List.of(ComponentType.INPUT), f.content().stream().map(Component::type).toList());
        InputComponent input = (InputComponent) f.content().get(0);
        assertEquals("Diamonds", input.text());
        assertTrue(input.placeholder().contains("500"), input.placeholder());

        for (String bad : List.of("12abc", "-5", "9999999999999", "", "0", "501")) {
            sent.clear();
            respond(f, "[\"" + bad + "\"]");
            queued.forEach(Runnable::run);
            queued.clear();
            assertTrue(submitted.isEmpty(), bad);
            assertEquals(1, sent.size(), "re-asked after " + bad);
            CustomForm again = (CustomForm) sent.get(0);
            assertEquals(List.of(ComponentType.LABEL, ComponentType.INPUT),
                again.content().stream().map(Component::type).toList());
            assertTrue(UiText.strip(again.content().get(0).text()).contains("500"), again.content().get(0).text());
            assertEquals(bad, ((InputComponent) again.content().get(1)).defaultText(), "the typed text is kept");
        }

        CustomForm again = (CustomForm) sent.get(0);
        respond(again, "[null,\" 20 \"]");
        queued.forEach(Runnable::run);
        queued.clear();
        assertEquals(List.of(List.of(20)), submitted);
        assertInstanceOf(Integer.class, submitted.get(0).get(0));

        respond(f, "[\"ALL\"]");
        queued.forEach(Runnable::run);
        assertEquals(List.of(500), submitted.get(1), "the all word means the max");

        // A small range keeps the phase 1 slider.
        CustomForm small = (CustomForm) forms.build(viewer, new InputScreen("Tax",
            List.of(new NumberField("Flat", 0, 20, 1, 0)), v -> {}, () -> {}));
        assertEquals(List.of(ComponentType.SLIDER), small.content().stream().map(Component::type).toList());

        // Java: the same field opens the amount picker.
        ServerMock server = MockBukkit.mock();
        try {
            PlayerMock player = server.addPlayer();
            Plugin plugin = MockBukkit.createMockPlugin();
            ChestRenderer chest = new ChestRenderer(plugin, TestText.messages(),
                new ChatPrompt(plugin, TestText.messages(), Settings::defaults));
            chest.show(player, screen);
            assertEquals(List.of("-100", "-10", "-1", "Diamonds: 1", "+1", "+10", "+100", "Cancel", "OK", "All"),
                labels(player.getOpenInventory().getTopInventory()));
            chest.show(player, new InputScreen("Tax", List.of(new NumberField("Flat", 0, 20, 1, 0)), v -> {},
                () -> {}));
            assertEquals(List.of("-1", "Flat: 0", "+1", "Back", "OK"),
                labels(player.getOpenInventory().getTopInventory()), "small ranges keep the phase 1 picker");
        } finally {
            MockBukkit.unmock();
        }
    }

    // ---------------------------------------------------------------- Java picker

    static List<String> labels(Inventory top) {
        List<String> out = new ArrayList<>();
        for (ItemStack item : top.getContents()) {
            if (item != null) {
                out.add(PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName()));
            }
        }
        return out;
    }

    static int slot(Inventory top, String label) {
        for (int i = 0; i < top.getSize(); i++) {
            ItemStack item = top.getItem(i);
            if (item != null && PlainTextComponentSerializer.plainText()
                    .serialize(item.getItemMeta().displayName()).equals(label)) {
                return i;
            }
        }
        throw new AssertionError("no " + label + " in " + labels(top));
    }

    @Test void pickerClampsAndAllJumpsToMax() {
        ServerMock server = MockBukkit.mock();
        try {
            PlayerMock player = server.addPlayer();
            Plugin plugin = MockBukkit.createMockPlugin();
            ChestRenderer chest = new ChestRenderer(plugin, TestText.messages(),
                new ChatPrompt(plugin, TestText.messages(), Settings::defaults));
            List<List<Object>> submitted = new ArrayList<>();
            List<String> cancelled = new ArrayList<>();
            InputScreen screen = new InputScreen("Withdraw",
                List.of(new NumberField("Diamonds", 1, 250, 1, 1, true)), submitted::add, () -> cancelled.add("x"));
            chest.show(player, screen);
            Inventory top = player.getOpenInventory().getTopInventory();
            java.util.function.Consumer<String> press = label -> {
                new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT,
                    slot(top, label));
                server.getScheduler().performOneTick();
            };
            java.util.function.Supplier<String> value = () -> labels(top).get(3);

            press.accept("-100");
            assertEquals("Diamonds: 1", value.get(), "clamped at the minimum");
            press.accept("+100");
            press.accept("+100");
            press.accept("+10");
            press.accept("+1");
            assertEquals("Diamonds: 212", value.get());
            press.accept("+100");
            assertEquals("Diamonds: 250", value.get(), "clamped at the maximum");
            press.accept("-1");
            press.accept("-10");
            assertEquals("Diamonds: 239", value.get());
            press.accept("All");
            assertEquals("Diamonds: 250", value.get());
            press.accept("-100");
            press.accept("OK");
            assertEquals(List.of(List.of(150)), submitted);
            assertNotSame(top, player.getOpenInventory().getTopInventory(), "OK closes the picker");

            // Without "everything" there is no All button; Cancel runs onCancel.
            chest.show(player, new InputScreen("Pay", List.of(new NumberField("Amount", 1, 1000, 1, 1)),
                submitted::add, () -> cancelled.add("cancel")));
            Inventory pay = player.getOpenInventory().getTopInventory();
            assertFalse(labels(pay).contains("All"));
            new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT,
                slot(pay, "Cancel"));
            server.getScheduler().performOneTick();
            assertEquals(List.of("cancel"), cancelled);
            assertEquals(1, submitted.size());
        } finally {
            MockBukkit.unmock();
        }
    }

    @Test void everythingFieldUsesThePickerOnJavaWhateverItsRange() {
        ServerMock server = MockBukkit.mock();
        try {
            PlayerMock player = server.addPlayer();
            Plugin plugin = MockBukkit.createMockPlugin();
            ChestRenderer chest = new ChestRenderer(plugin, TestText.messages(),
                new ChatPrompt(plugin, TestText.messages(), Settings::defaults));
            List<List<Object>> submitted = new ArrayList<>();
            NumberField deposit = new NumberField("Diamonds", 1, 64, 1, 1, true);
            assertFalse(AmountParser.typed(deposit), "a small range");
            chest.show(player, new InputScreen("Deposit", List.of(deposit), submitted::add, () -> {}));
            Inventory top = player.getOpenInventory().getTopInventory();
            assertTrue(labels(top).contains("All"), labels(top).toString());
            for (String label : List.of("All", "OK")) {
                new PlayerSimulation(player).simulateInventoryClick(player.getOpenInventory(), ClickType.LEFT,
                    slot(top, label));
                server.getScheduler().performOneTick();
            }
            assertEquals(List.of(List.of(64)), submitted, "deposit everything in two clicks");
        } finally {
            MockBukkit.unmock();
        }
    }
}
