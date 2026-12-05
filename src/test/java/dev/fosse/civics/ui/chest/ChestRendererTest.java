package dev.fosse.civics.ui.chest;

import static org.bukkit.event.inventory.ClickType.LEFT;
import static org.bukkit.event.inventory.ClickType.NUMBER_KEY;
import static org.bukkit.event.inventory.ClickType.RIGHT;
import static org.bukkit.event.inventory.ClickType.SHIFT_LEFT;
import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field.ChoiceField;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.Field.ToggleField;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Renderer;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.TestText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.simulate.entity.PlayerSimulation;

class ChestRendererTest {
    ServerMock server;
    Plugin plugin;
    PlayerMock player;
    ChatPrompt prompt;
    ChestRenderer chest;

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        player = server.addPlayer();
        prompt = new ChatPrompt(plugin, TestText.messages(), Settings::defaults);
        chest = new ChestRenderer(plugin, TestText.messages(), prompt);
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    static Button btn(String label, List<String> hit) {
        return new Button(label, Material.PAPER, true, null, () -> hit.add(label));
    }

    static ConfirmScreen confirm(List<String> hit) {
        return new ConfirmScreen("Sure?", "Really do it?", "Yes", "No", () -> hit.add("yes"), () -> hit.add("no"));
    }

    static String plain(ItemStack item) {
        if (item == null) {
            return null;
        }
        return PlainTextComponentSerializer.plainText().serialize(item.getItemMeta().displayName());
    }

    Inventory top() {
        return player.getOpenInventory().getTopInventory();
    }

    InventoryClickEvent click(PlayerMock p, int slot, ClickType type) {
        InventoryClickEvent e = new PlayerSimulation(p).simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performOneTick();
        return e;
    }

    void drain() {
        while (player.nextMessage() != null) {
            // discard
        }
    }

    void say(String message) {
        player.chat(message);
        server.getScheduler().waitAsyncEventsFinished();
        server.getScheduler().performOneTick();
    }

    @Test void buttonsAppearInOrderAndAnyClickTypeRunsTheAction() {
        List<String> hit = new ArrayList<>();
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", hit), btn("Two", hit)), null));
        Inventory top = player.getOpenInventory().getTopInventory();
        assertEquals("One", plain(top.getItem(0)));
        assertEquals("Two", plain(top.getItem(1)));
        for (ClickType t : List.of(LEFT, RIGHT, SHIFT_LEFT, NUMBER_KEY)) {
            click(player, 1, t);
        }
        assertEquals(List.of("Two", "Two", "Two", "Two"), hit);
    }

    @Test void clicksNeverMoveItems() {
        List<String> hit = new ArrayList<>();
        player.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", hit)), null));
        int topSize = top().getSize();
        for (ClickType t : List.of(LEFT, RIGHT, SHIFT_LEFT, NUMBER_KEY, ClickType.DOUBLE_CLICK, ClickType.DROP)) {
            assertTrue(click(player, 0, t).isCancelled(), "top click " + t);
        }
        // A click in the player's own inventory below the menu is cancelled too and runs nothing extra.
        InventoryClickEvent bottom = click(player, topSize + 27, SHIFT_LEFT);
        assertTrue(bottom.isCancelled());
        assertEquals("One", plain(top().getItem(0)));
        assertEquals(new ItemStack(Material.DIAMOND, 3), player.getInventory().getItem(0));
        assertTrue(player.getItemOnCursor() == null || player.getItemOnCursor().getType() == Material.AIR);
        assertEquals(6, hit.size());
    }

    @Test void dragsAreCancelled() {
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", new ArrayList<>())), null));
        Map<Integer, ItemStack> slots = new HashMap<>();
        slots.put(0, new ItemStack(Material.DIRT));
        InventoryDragEvent drag = new InventoryDragEvent(player.getOpenInventory(), null,
            new ItemStack(Material.DIRT), false, slots);
        server.getPluginManager().callEvent(drag);
        assertTrue(drag.isCancelled());
    }

    /** Another plugin un-cancelling the click or drag at a later priority must not free the icons. */
    @Test void aLaterListenerCannotUncancelClicksOrDrags() {
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
            public void click(InventoryClickEvent e) { e.setCancelled(false); }
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.HIGH)
            public void drag(InventoryDragEvent e) { e.setCancelled(false); }
        }, plugin);
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", new ArrayList<>())), null));
        assertTrue(click(player, 0, LEFT).isCancelled());
        Map<Integer, ItemStack> slots = new HashMap<>();
        slots.put(0, new ItemStack(Material.DIRT));
        InventoryDragEvent drag = new InventoryDragEvent(player.getOpenInventory(), null,
            new ItemStack(Material.DIRT), false, slots);
        server.getPluginManager().callEvent(drag);
        assertTrue(drag.isCancelled());
    }

    @Test void closeAllClosesOnlyCivicsMenus() {
        PlayerMock other = server.addPlayer();
        Inventory own = server.createInventory(null, 9);
        other.openInventory(own);
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", new ArrayList<>())), null));
        assertInstanceOf(ChestHolder.class, top().getHolder());
        chest.closeAll();
        Inventory now = top();
        assertTrue(now == null || !(now.getHolder() instanceof ChestHolder));
        assertSame(own, other.getOpenInventory().getTopInventory());
    }

    @Test void disabledButtonExplainsInChat() {
        List<String> hit = new ArrayList<>();
        Button off = new Button("Vote", Material.PAPER, false, "Voting is closed", () -> hit.add("Vote"));
        chest.show(player, new ListScreen("T", "body", List.of(off), null));
        assertEquals(Material.GRAY_DYE, top().getItem(0).getType());
        assertEquals("Vote", plain(top().getItem(0)));
        drain();
        click(player, 0, LEFT);
        assertTrue(hit.isEmpty());
        assertEquals("Voting is closed", player.nextMessage());
    }

    @Test void sixtyButtonsPaginate() {
        List<String> hit = new ArrayList<>();
        List<Button> buttons = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            buttons.add(btn("B" + i, hit));
        }
        chest.show(player, new ListScreen("T", "body", buttons, null));
        Inventory page1 = top();
        assertEquals(54, page1.getSize());
        for (int i = 0; i < 45; i++) {
            assertEquals("B" + i, plain(page1.getItem(i)));
        }
        assertNull(page1.getItem(45), "no Previous on page 1");
        assertNull(page1.getItem(49), "no Back without back");
        assertEquals("Next", plain(page1.getItem(53)));

        click(player, 53, LEFT);
        Inventory page2 = top();
        assertNotSame(page1, page2);
        for (int i = 0; i < 15; i++) {
            assertEquals("B" + (45 + i), plain(page2.getItem(i)));
        }
        assertNull(page2.getItem(15));
        assertEquals("Previous", plain(page2.getItem(45)));
        assertNull(page2.getItem(53), "no Next on the last page");
        assertTrue(hit.isEmpty(), "paging runs no button");

        click(player, 3, LEFT);
        assertEquals(List.of("B48"), hit);

        click(player, 45, LEFT);
        assertEquals("B0", plain(top().getItem(0)));
    }

    @Test void backSitsInTheBottomRowAndRunsBack() {
        List<String> hit = new ArrayList<>();
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", hit)), () -> hit.add("back")));
        Inventory top = top();
        assertEquals(18, top.getSize());
        assertEquals("Back", plain(top.getItem(13)));
        click(player, 13, LEFT);
        assertEquals(List.of("back"), hit);
    }

    @Test void bodyTextIsSentToChat() {
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", new ArrayList<>())), null));
        assertEquals("body", player.nextMessage());
    }

    @Test void confirmPutsYesAtElevenAndNoAtFifteen() {
        List<String> hit = new ArrayList<>();
        chest.show(player, confirm(hit));
        assertEquals("Really do it?", player.nextMessage());
        Inventory top = top();
        assertEquals(27, top.getSize());
        assertEquals(Material.LIME_CONCRETE, top.getItem(11).getType());
        assertEquals("Yes", plain(top.getItem(11)));
        assertEquals(Material.RED_CONCRETE, top.getItem(15).getType());
        assertEquals("No", plain(top.getItem(15)));
        click(player, 11, RIGHT);
        assertEquals(List.of("yes"), hit);
        chest.show(player, confirm(hit));
        click(player, 15, SHIFT_LEFT);
        assertEquals(List.of("yes", "no"), hit);
    }

    @Test void closingRunsNothing() {
        List<String> hit = new ArrayList<>();
        chest.show(player, confirm(hit));
        player.closeInventory();
        server.getScheduler().performOneTick();
        assertTrue(hit.isEmpty());
        chest.show(player, confirm(hit));
        player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performOneTick();
        assertTrue(hit.isEmpty());
        chest.show(player, new ListScreen("T", "body", List.of(btn("One", hit)), () -> hit.add("back")));
        player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performOneTick();
        assertTrue(hit.isEmpty());
    }

    /** Clicks without running the scheduler, so several clicks / closes land in the same tick. */
    InventoryClickEvent clickNoTick(PlayerMock p, int slot) {
        return new PlayerSimulation(p).simulateInventoryClick(p.getOpenInventory(), LEFT, slot);
    }

    @Test void confirmAnswersOnceAndCloses() {
        List<String> hit = new ArrayList<>();
        chest.show(player, confirm(hit));
        Inventory menu = top();
        clickNoTick(player, 11);
        clickNoTick(player, 11);
        clickNoTick(player, 15);
        server.getScheduler().performOneTick();
        assertEquals(List.of("yes"), hit);
        Inventory now = top();
        assertNotSame(menu, now, "the confirm chest is closed after the answer");
        assertTrue(now == null || !(now.getHolder() instanceof ChestHolder));
    }

    @Test void confirmYesClickedTwiceAcrossTicksRunsOnce() {
        List<String> hit = new ArrayList<>();
        chest.show(player, confirm(hit));
        InventoryView view = player.getOpenInventory();
        click(player, 11, LEFT);
        // A stale second click on the old view (e.g. a laggy client) must not answer again.
        new PlayerSimulation(player).simulateInventoryClick(view, LEFT, 11);
        server.getScheduler().performOneTick();
        assertEquals(List.of("yes"), hit);
    }

    @Test void lastPickerAnswerThenEscDoesNotCancel() {
        List<List<Object>> submitted = new ArrayList<>();
        List<String> cancelled = new ArrayList<>();
        chest.show(player, new InputScreen("N", List.of(new ToggleField("Public", false)),
            submitted::add, () -> cancelled.add("cancel")));
        click(player, 11, LEFT);
        player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performOneTick();
        assertEquals(List.of(List.of(true)), submitted);
        assertTrue(cancelled.isEmpty());
    }

    @Test void answerThenEscInTheSameTickRunsOnlyTheAnswer() {
        List<List<Object>> submitted = new ArrayList<>();
        List<String> cancelled = new ArrayList<>();
        chest.show(player, new InputScreen("N", List.of(new NumberField("Days", 1, 5, 1, 2)),
            submitted::add, () -> cancelled.add("cancel")));
        clickNoTick(player, 22);
        player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performOneTick();
        server.getScheduler().performOneTick();
        assertEquals(List.of(List.of(2)), submitted);
        assertTrue(cancelled.isEmpty());
    }

    @Test void choicePickerAnswersOnce() {
        List<List<Object>> submitted = new ArrayList<>();
        chest.show(player, new InputScreen("C", List.of(new ChoiceField("Kind", List.of("Rule", "Ban"), 0)),
            submitted::add, () -> {}));
        clickNoTick(player, 0);
        clickNoTick(player, 1);
        server.getScheduler().performOneTick();
        assertEquals(List.of(List.of(0)), submitted);
    }

    @Test void numberValueIsToldInChat() {
        chest.show(player, new InputScreen("N", List.of(new NumberField("Max fine", 0, 10, 2, 4)),
            values -> {}, () -> {}));
        assertEquals("Max fine: 4", player.nextMessage().replaceAll("§.", ""));
        click(player, 16, LEFT);
        assertEquals("Max fine: 6", player.nextMessage().replaceAll("§.", ""));
        click(player, 10, LEFT);
        assertEquals("Max fine: 4", player.nextMessage().replaceAll("§.", ""));
    }

    @Test void inputAsksFieldsOneAfterAnother() {
        List<List<Object>> submitted = new ArrayList<>();
        List<String> cancelled = new ArrayList<>();
        InputScreen screen = new InputScreen("Enact", List.of(
            new TextField("Title", "No fishing", 20, false),
            new NumberField("Max fine", 0, 10, 2, 4),
            new ChoiceField("Kind", List.of("Rule", "Ban", "Tax"), 0),
            new ToggleField("Public", false)),
            submitted::add, () -> cancelled.add("cancel"));
        chest.show(player, screen);

        say("No diving");

        Inventory number = top();
        assertEquals("Max fine: 4", plain(number.getItem(13)));
        assertEquals("-2", plain(number.getItem(10)));
        assertEquals("+2", plain(number.getItem(16)));
        assertEquals("OK", plain(number.getItem(22)));
        click(player, 16, LEFT);
        click(player, 16, LEFT);
        click(player, 16, LEFT);
        assertEquals("Max fine: 10", plain(top().getItem(13)), "clamped at max");
        click(player, 10, RIGHT);
        assertEquals("Max fine: 8", plain(top().getItem(13)));
        click(player, 22, LEFT);

        Inventory choice = top();
        assertEquals("Rule", plain(choice.getItem(0)));
        assertEquals("Ban", plain(choice.getItem(1)));
        assertEquals("Tax", plain(choice.getItem(2)));
        click(player, 2, LEFT);

        Inventory toggle = top();
        assertEquals("On", plain(toggle.getItem(11)));
        assertEquals("Off", plain(toggle.getItem(15)));
        click(player, 11, LEFT);

        assertEquals(List.of(List.of("No diving", 8, 2, true)), submitted);
        assertTrue(cancelled.isEmpty());
    }

    @Test void numberPickerClampsAtMin() {
        List<List<Object>> submitted = new ArrayList<>();
        chest.show(player, new InputScreen("N", List.of(new NumberField("Days", 1, 5, 1, 2)),
            submitted::add, () -> {}));
        click(player, 10, LEFT);
        click(player, 10, LEFT);
        click(player, 10, LEFT);
        assertEquals("Days: 1", plain(top().getItem(13)));
        click(player, 22, LEFT);
        assertEquals(List.of(List.of(1)), submitted);
    }

    @Test void pickerBackAndPlayerCloseRunOnCancel() {
        List<String> cancelled = new ArrayList<>();
        InputScreen screen = new InputScreen("N", List.of(new ToggleField("Public", true)),
            values -> fail("no submit"), () -> cancelled.add("cancel"));
        chest.show(player, screen);
        assertEquals("Back", plain(top().getItem(18)));
        click(player, 18, LEFT);
        assertEquals(List.of("cancel"), cancelled);

        chest.show(player, screen);
        player.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performOneTick();
        assertEquals(List.of("cancel", "cancel"), cancelled);
    }

    @Test void cancelWordDuringTextFieldRunsOnCancel() {
        List<String> cancelled = new ArrayList<>();
        chest.show(player, new InputScreen("S", List.of(new TextField("Statement", "", 200, true)),
            values -> fail("no submit"), () -> cancelled.add("cancel")));
        say("cancel");
        assertEquals(List.of("cancel"), cancelled);
    }

    @Test void textScreenOpensBookAndOffersBackInChat() {
        chest.show(player, new TextScreen("Law #1", List.of("page one", "page two"), () -> {}));
        String hint = player.nextMessage();
        assertNotNull(hint);
        assertTrue(hint.contains("/civics"), hint);
    }

    @Test void menusSendsBedrockPlayersToTheFormRenderer() {
        List<String> used = new ArrayList<>();
        Renderer forms = (p, s) -> used.add("form");
        Renderer chests = (p, s) -> used.add("chest");
        PlayerMock bedrock = server.addPlayer();
        UUID bedrockId = bedrock.getUniqueId();
        Menus menus = new Menus(chests, forms, id -> id.equals(bedrockId));
        Screen screen = new ListScreen("T", "", List.of(), null);
        menus.open(player, screen);
        menus.open(bedrock, screen);
        assertEquals(List.of("chest", "form"), used);
        new Menus(chests, null, id -> true).open(bedrock, screen);
        assertEquals(List.of("chest", "form", "chest"), used);
    }
}
