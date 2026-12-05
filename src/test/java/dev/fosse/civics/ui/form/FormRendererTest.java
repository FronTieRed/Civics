package dev.fosse.civics.ui.form;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field.ChoiceField;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.Field.ToggleField;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.TestText;
import dev.fosse.civics.ui.chest.ChatPrompt;
import dev.fosse.civics.ui.chest.ChestRenderer;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.geysermc.cumulus.component.ButtonComponent;
import org.geysermc.cumulus.component.Component;
import org.geysermc.cumulus.component.DropdownComponent;
import org.geysermc.cumulus.component.InputComponent;
import org.geysermc.cumulus.component.SliderComponent;
import org.geysermc.cumulus.component.ToggleComponent;
import org.geysermc.cumulus.component.util.ComponentType;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.Form;
import org.geysermc.cumulus.form.ModalForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.impl.FormDefinition;
import org.geysermc.cumulus.form.impl.FormDefinitions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class FormRendererTest {
    final UUID viewer = UUID.randomUUID();
    final List<Form> sent = new ArrayList<>();
    final List<String> told = new ArrayList<>();
    final List<Runnable> queued = new ArrayList<>();
    final List<String> hit = new ArrayList<>();
    FormRenderer forms;

    @BeforeEach void setUp() {
        forms = new FormRenderer(TestText.messages(),
            (id, form) -> { assertEquals(viewer, id); sent.add(form); },
            (id, text) -> { assertEquals(viewer, id); told.add(text); },
            queued::add);
    }

    /** Runs everything the handlers queued for the main thread. */
    void tick() {
        List<Runnable> now = new ArrayList<>(queued);
        queued.clear();
        now.forEach(Runnable::run);
    }

    /** Feeds a raw Bedrock response (as Floodgate would) into the form's handlers. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void respond(Form form, String raw) throws Exception {
        FormDefinition definition = FormDefinitions.instance().definitionFor(form);
        definition.handleFormResponse(form, raw);
    }

    Button b(String label) {
        return new Button(label, Material.PAPER, true, null, () -> hit.add(label));
    }

    static List<String> texts(SimpleForm f) {
        return f.buttons().stream().map(ButtonComponent::text).toList();
    }

    @Test void simpleFormMirrorsButtonsThenBack() {
        SimpleForm f = (SimpleForm) forms.build(viewer,
            new ListScreen("T", "body", List.of(b("One"), b("Two")), () -> {}));
        assertEquals(List.of("One", "Two", "Back"), f.buttons().stream().map(ButtonComponent::text).toList());
        assertEquals("body", f.content());
        assertEquals("T", f.title());
    }

    @Test void noBackButtonWithoutBack() {
        SimpleForm f = (SimpleForm) forms.build(viewer, new ListScreen("Main", "", List.of(b("One")), null));
        assertEquals(List.of("One"), texts(f));
    }

    @Test void pressingAButtonRunsItsActionOnTheMainThreadHop() throws Exception {
        SimpleForm f = (SimpleForm) forms.build(viewer,
            new ListScreen("T", "body", List.of(b("One"), b("Two")), () -> hit.add("back")));
        respond(f, "1");
        assertTrue(hit.isEmpty(), "nothing runs before the main-thread hop");
        tick();
        assertEquals(List.of("Two"), hit);
        respond(f, "2");
        tick();
        assertEquals(List.of("Two", "back"), hit);
    }

    @Test void disabledButtonIsLabelledWithReasonAndAnswersWithIt() throws Exception {
        Button off = new Button("Vote", Material.PAPER, false, "Voting is closed", () -> hit.add("Vote"));
        ListScreen screen = new ListScreen("T", "body", List.of(b("One"), off), null);
        SimpleForm f = (SimpleForm) forms.build(viewer, screen);
        String label = f.buttons().get(1).text();
        assertEquals("Vote (✖ Voting is closed)", label.replaceAll("§.", ""));
        assertTrue(label.startsWith("§7"), "greyed: " + label);

        respond(f, "1");
        tick();
        assertTrue(hit.isEmpty());
        assertEquals(List.of("Voting is closed"), told);
        assertEquals(1, sent.size(), "the same form is shown again");
        assertEquals(texts(f), texts((SimpleForm) sent.get(0)));
    }

    @Test void closingAListOrConfirmRunsNothing() throws Exception {
        SimpleForm list = (SimpleForm) forms.build(viewer,
            new ListScreen("T", "body", List.of(b("One")), () -> hit.add("back")));
        respond(list, "null");
        ModalForm modal = (ModalForm) forms.build(viewer,
            new ConfirmScreen("Sure?", "Really?", "Yes", "No", () -> hit.add("yes"), () -> hit.add("no")));
        respond(modal, "null");
        tick();
        assertTrue(hit.isEmpty());
        assertTrue(sent.isEmpty());
    }

    @Test void confirmIsAModalForm() throws Exception {
        ConfirmScreen screen = new ConfirmScreen("Sure?", "Really?", "Do it", "Keep", () -> hit.add("yes"),
            () -> hit.add("no"));
        ModalForm f = (ModalForm) forms.build(viewer, screen);
        assertEquals("Sure?", f.title());
        assertEquals("Really?", f.content());
        assertEquals("Do it", f.button1());
        assertEquals("Keep", f.button2());
        respond(f, "true");
        tick();
        respond(f, "false");
        tick();
        assertEquals(List.of("yes", "no"), hit);
    }

    @Test void confirmWithoutWordsUsesYesAndNo() {
        ModalForm f = (ModalForm) forms.build(viewer,
            new ConfirmScreen("Sure?", "Really?", null, null, () -> {}, () -> {}));
        assertEquals("Yes", f.button1());
        assertEquals("No", f.button2());
    }

    static InputScreen allFields(List<List<Object>> submitted, List<String> cancelled) {
        return new InputScreen("Enact", List.of(
            new TextField("Title", "No fishing", 5, false),
            new NumberField("Max fine", 0, 10, 2, 4),
            new ChoiceField("Kind", List.of("Rule", "Ban", "Tax"), 1),
            new ToggleField("Public", true)),
            submitted::add, () -> cancelled.add("cancel"));
    }

    @Test void customFormMirrorsFieldOrder() {
        CustomForm f = (CustomForm) forms.build(viewer, allFields(new ArrayList<>(), new ArrayList<>()));
        assertEquals("Enact", f.title());
        List<Component> c = f.content();
        assertEquals(List.of(ComponentType.INPUT, ComponentType.SLIDER, ComponentType.DROPDOWN, ComponentType.TOGGLE),
            c.stream().map(Component::type).toList());
        assertEquals(List.of("Title", "Max fine", "Kind", "Public"), c.stream().map(Component::text).toList());
        InputComponent input = (InputComponent) c.get(0);
        assertEquals("No fishing", input.placeholder());
        SliderComponent slider = (SliderComponent) c.get(1);
        assertEquals(0f, slider.minValue());
        assertEquals(10f, slider.maxValue());
        assertEquals(2f, slider.step());
        assertEquals(4f, slider.defaultValue());
        DropdownComponent dropdown = (DropdownComponent) c.get(2);
        assertEquals(List.of("Rule", "Ban", "Tax"), dropdown.options());
        assertEquals(1, dropdown.defaultOption());
        assertTrue(((ToggleComponent) c.get(3)).defaultValue());
    }

    @Test void customFormSubmitsTypedValuesInOrder() throws Exception {
        List<List<Object>> submitted = new ArrayList<>();
        CustomForm f = (CustomForm) forms.build(viewer, allFields(submitted, new ArrayList<>()));
        respond(f, "[\"Ban\",6.0,2,false]");
        assertTrue(submitted.isEmpty());
        tick();
        assertEquals(List.of(List.of("Ban", 6, 2, false)), submitted);
        List<Object> values = submitted.get(0);
        assertInstanceOf(String.class, values.get(0));
        assertInstanceOf(Integer.class, values.get(1));
        assertInstanceOf(Integer.class, values.get(2));
        assertInstanceOf(Boolean.class, values.get(3));
    }

    @Test void overLengthTextReopensTheFormWithTheLimit() throws Exception {
        List<List<Object>> submitted = new ArrayList<>();
        CustomForm f = (CustomForm) forms.build(viewer, allFields(submitted, new ArrayList<>()));
        respond(f, "[\"Fishing\",6.0,2,false]");
        tick();
        assertTrue(submitted.isEmpty());
        assertEquals(1, sent.size());
        CustomForm again = (CustomForm) sent.get(0);
        List<Component> c = again.content();
        assertEquals(List.of(ComponentType.LABEL, ComponentType.INPUT, ComponentType.SLIDER, ComponentType.DROPDOWN,
            ComponentType.TOGGLE), c.stream().map(Component::type).toList());
        assertTrue(c.get(0).text().contains("5"), c.get(0).text());
        assertTrue(c.get(0).text().contains("Title"), c.get(0).text());
        assertEquals("Fishing", ((InputComponent) c.get(1)).defaultText(), "what the player typed is kept");
        assertEquals(6f, ((SliderComponent) c.get(2)).defaultValue());
        assertEquals(2, ((DropdownComponent) c.get(3)).defaultOption());
        assertFalse(((ToggleComponent) c.get(4)).defaultValue());

        respond(again, "[null,\"Fish\",6.0,2,false]");
        tick();
        assertEquals(List.of(List.of("Fish", 6, 2, false)), submitted);
    }

    @Test void closingAnInputRunsOnCancel() throws Exception {
        List<String> cancelled = new ArrayList<>();
        CustomForm f = (CustomForm) forms.build(viewer, allFields(new ArrayList<>(), cancelled));
        respond(f, "null");
        assertTrue(cancelled.isEmpty());
        tick();
        assertEquals(List.of("cancel"), cancelled);
    }

    @Test void textScreenIsAFormWithPagesAndOneBack() throws Exception {
        SimpleForm f = (SimpleForm) forms.build(viewer,
            new TextScreen("Law #1", List.of("page one", "page two"), () -> hit.add("back")));
        assertEquals("Law #1", f.title());
        assertEquals("page one\n\npage two", f.content());
        assertEquals(List.of("Back"), texts(f));
        respond(f, "0");
        tick();
        assertEquals(List.of("back"), hit);
        respond(f, "null");
        tick();
        assertEquals(List.of("back"), hit);
    }

    @Test void sameScreenSameOrderOnBothRenderers() {
        Button off = new Button("Withdraw", Material.PAPER, false, "Not a candidate", () -> {});
        ListScreen screen = new ListScreen("Elections", "body",
            List.of(b("Status"), b("Stand"), off, b("Vote")), () -> {});
        SimpleForm form = (SimpleForm) forms.build(viewer, screen);
        List<String> formLabels = form.buttons().stream()
            .map(ButtonComponent::text)
            .map(t -> t.replaceAll("§.", "").replace(" (✖ Not a candidate)", ""))
            .toList();

        ServerMock server = MockBukkit.mock();
        try {
            PlayerMock player = server.addPlayer();
            var plugin = MockBukkit.createMockPlugin();
            ChestRenderer chest = new ChestRenderer(plugin, TestText.messages(),
                new ChatPrompt(plugin, TestText.messages(), Settings::defaults));
            chest.show(player, screen);
            Inventory top = player.getOpenInventory().getTopInventory();
            List<String> chestLabels = new ArrayList<>();
            for (ItemStack item : top.getContents()) {
                if (item != null) {
                    chestLabels.add(PlainTextComponentSerializer.plainText()
                        .serialize(item.getItemMeta().displayName()));
                }
            }
            assertEquals(List.of("Status", "Stand", "Withdraw", "Vote", "Back"), chestLabels);
            assertEquals(chestLabels, formLabels);
        } finally {
            MockBukkit.unmock();
        }
    }
}
