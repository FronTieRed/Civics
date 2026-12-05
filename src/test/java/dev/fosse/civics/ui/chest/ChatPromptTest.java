package dev.fosse.civics.ui.chest;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.TestText;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

class ChatPromptTest {
    ServerMock server;
    Plugin plugin;
    PlayerMock player;
    ChatPrompt prompt;
    /** Whether each chat event was cancelled when it reached MONITOR, i.e. whether it would be broadcast. */
    final List<Boolean> cancelled = Collections.synchronizedList(new ArrayList<>());
    final List<String> texts = new ArrayList<>();
    final List<String> cancels = new ArrayList<>();
    final List<Boolean> onMainThread = new ArrayList<>();

    @BeforeEach void setUp() {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        player = server.addPlayer();
        prompt = new ChatPrompt(plugin, TestText.messages(), Settings::defaults);
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void seen(AsyncChatEvent e) {
                cancelled.add(e.isCancelled());
            }
        }, plugin);
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    void ask(TextField field) {
        prompt.ask(player, field, t -> {
            onMainThread.add(Bukkit.isPrimaryThread());
            texts.add(t);
        }, () -> {
            onMainThread.add(Bukkit.isPrimaryThread());
            cancels.add("cancel");
        });
    }

    void say(PlayerMock who, String message) {
        who.chat(message);
        server.getScheduler().waitAsyncEventsFinished();
        server.getScheduler().performOneTick();
    }

    void drain() {
        while (player.nextMessage() != null) {
            // discard
        }
    }

    @Test void askSendsAHintNamingTheCancelWord() {
        ask(new TextField("Statement", "", 50, false));
        String hint = player.nextMessage();
        assertNotNull(hint);
        assertTrue(hint.contains("Statement"), hint);
        assertTrue(hint.contains("cancel"), hint);
    }

    @Test void nextMessageIsConsumedNotBroadcast() {
        ask(new TextField("Statement", "", 50, false));
        say(player, "hello there");
        assertEquals(List.of("hello there"), texts);
        assertEquals(List.of(true), cancelled);
        assertTrue(prompt.isAsking(player.getUniqueId()) == false);

        say(player, "just chatting");
        assertEquals(List.of("hello there"), texts, "only the next message is consumed");
        assertEquals(List.of(true, false), cancelled);
        assertEquals(List.of(true), onMainThread);
    }

    /** Another plugin un-cancelling the chat at a later priority must not broadcast a prompt answer. */
    @Test void aLaterListenerCannotUncancelAPromptAnswer() {
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler(priority = EventPriority.HIGH)
            public void uncancel(AsyncChatEvent e) {
                e.setCancelled(false);
            }
        }, plugin);
        ask(new TextField("Statement", "", 50, false));
        say(player, "secret answer");
        assertEquals(List.of("secret answer"), texts);
        assertEquals(List.of(true), cancelled);
        say(player, "just chatting");
        assertEquals(List.of(true, false), cancelled, "ordinary chat is left alone");
    }

    @Test void dropAllForgetsEveryPrompt() {
        PlayerMock other = server.addPlayer();
        ask(new TextField("Statement", "", 50, false));
        prompt.ask(other, new TextField("Statement", "", 50, false), t -> {}, () -> {});
        prompt.dropAll();
        assertFalse(prompt.isAsking(player.getUniqueId()));
        assertFalse(prompt.isAsking(other.getUniqueId()));
    }

    @Test void otherPlayersAreNotAffected() {
        PlayerMock other = server.addPlayer();
        ask(new TextField("Statement", "", 50, false));
        say(other, "hi all");
        assertEquals(List.of(false), cancelled);
        assertTrue(texts.isEmpty());
        assertTrue(prompt.isAsking(player.getUniqueId()));
    }

    @Test void textIsPassedThroughVerbatim() {
        ask(new TextField("Statement", "", 50, false));
        say(player, "  <red>Vote §cme & <bold>now  ");
        assertEquals(List.of("  <red>Vote §cme & <bold>now  "), texts);
    }

    @Test void cancelWordCancels() {
        ask(new TextField("Statement", "", 50, false));
        drain();
        say(player, " Cancel ");
        assertEquals(List.of("cancel"), cancels);
        assertTrue(texts.isEmpty());
        assertEquals(List.of(true), cancelled);
        assertEquals("Cancelled.", player.nextMessage().replaceAll("§.", ""));
        assertEquals(List.of(true), onMainThread);

        say(player, "after");
        assertEquals(List.of(true, false), cancelled);
        assertTrue(texts.isEmpty());
    }

    @Test void cancelWordCancelsMultilineToo() {
        ask(new TextField("Law text", "", 500, true));
        say(player, "a");
        say(player, "cancel");
        assertEquals(List.of("cancel"), cancels);
        assertTrue(texts.isEmpty());
    }

    @Test void multilineAccumulatesUntilDone() {
        ask(new TextField("Law text", "", 500, true));
        say(player, "a");
        say(player, "b");
        assertTrue(texts.isEmpty(), "nothing delivered before done");
        say(player, "done");
        assertEquals(List.of("a\nb"), texts);
        assertEquals(List.of(true, true, true), cancelled);
        assertEquals(List.of(true), onMainThread);
    }

    @Test void overLengthIsRefusedAndReasked() {
        ask(new TextField("Statement", "", 5, false));
        drain();
        say(player, "toolong");
        assertTrue(texts.isEmpty());
        String refusal = player.nextMessage();
        assertNotNull(refusal);
        assertTrue(refusal.contains("5"), refusal);
        assertNotNull(player.nextMessage(), "the prompt is asked again");
        assertTrue(prompt.isAsking(player.getUniqueId()));
        assertEquals(List.of(true), cancelled);

        say(player, "short");
        assertEquals(List.of("short"), texts);
    }

    @Test void multilineOverLengthRefusesTheLineAndKeepsEarlierLines() {
        ask(new TextField("Law text", "", 5, true));
        say(player, "ab");
        drain();
        say(player, "cdef");          // "ab\ncdef" = 7 > 5
        String refusal = player.nextMessage();
        assertNotNull(refusal);
        assertTrue(refusal.contains("5"), refusal);
        say(player, "cd");            // "ab\ncd" = 5
        say(player, "done");
        assertEquals(List.of("ab\ncd"), texts);
    }

    @Test void quitDropsPrompt() {
        ask(new TextField("Statement", "", 50, false));
        player.disconnect();
        player.reconnect();
        say(player, "hello");
        assertEquals(List.of(false), cancelled, "broadcast normally");
        assertTrue(texts.isEmpty());
        assertTrue(cancels.isEmpty());
        assertFalse(prompt.isAsking(player.getUniqueId()));
    }

    @Test void dropForgetsThePrompt() {
        ask(new TextField("Statement", "", 50, false));
        prompt.drop(player.getUniqueId());
        say(player, "hello");
        assertEquals(List.of(false), cancelled);
        assertTrue(texts.isEmpty());
    }
}
