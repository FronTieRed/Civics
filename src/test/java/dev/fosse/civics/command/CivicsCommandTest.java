package dev.fosse.civics.command;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.platform.Messages;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import dev.fosse.civics.ui.screens.Ctx;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.kyori.adventure.text.ComponentLike;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

/**
 * Dispatches through a Brigadier dispatcher built from {@link CivicsCommand}. {@code ArgumentTypes.player()} needs
 * a running server to parse, so the tests plug in a stand-in argument type through the package-private seam
 * {@code build(ctx, playerArgument)}: it parses one word and resolves it to the online player of that name
 * ("everyone" resolves to all online players, any unknown word to none), the same shape as the real resolver.
 */
class CivicsCommandTest {
    static final UUID ME = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), D = new UUID(0, 4);

    static final class LookingPlayer extends PlayerMock {
        Block target;

        LookingPlayer(ServerMock server, String name, UUID id) {
            super(server, name, id);
        }

        @Override public Block getTargetBlockExact(int maxDistance) {
            return target;
        }
    }

    static final class NoGroupSync implements GroupSync {
        @Override public void set(UUID player, Office office, boolean member) {}
        @Override public void reconcile(Map<UUID, Office> holders) {}
    }

    /** The few methods the command code uses; the rest is not reachable from these tests. */
    record Source(CommandSender sender) implements CommandSourceStack {
        @Override public Location getLocation() { throw new UnsupportedOperationException(); }
        @Override public CommandSender getSender() { return sender; }
        @Override public Entity getExecutor() { return sender instanceof Entity e ? e : null; }
        @Override public Player getPlayerOrThrow() { return (Player) sender; }
        @Override public Entity getEntityOrThrow() { return (Entity) sender; }
        @Override public CommandSourceStack withLocation(Location location) { return this; }
        @Override public CommandSourceStack withExecutor(Entity executor) { return this; }
        @Override public void sendReply(ComponentLike message) { sender.sendMessage(message); }
        @Override public void sendSuccess(ComponentLike message, boolean broadcast) { sender.sendMessage(message); }
        @Override public void sendFailure(ComponentLike message) { sender.sendMessage(message); }
    }

    ServerMock server;
    Plugin plugin;
    LookingPlayer alice;
    LookingPlayer bob;
    Database db;
    FakeClock clock;
    Settings settings;
    StoredNotifier notifier;
    CitizenshipService citizenship;
    OfficeService offices;
    PlayerDirectory directory;
    ElectionService elections;
    LawService laws;
    PauseService pause;
    Locations locations;
    Ctx ctx;
    CommandDispatcher<CommandSourceStack> dispatcher;
    final AtomicInteger reloads = new AtomicInteger();
    final Map<UUID, Screen> opened = new LinkedHashMap<>();

    @BeforeEach void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        alice = new LookingPlayer(server, "Alice", ME);
        bob = new LookingPlayer(server, "Bob", B);
        server.addPlayer(alice);
        server.addPlayer(bob);
        db = TestDb.fresh();
        clock = new FakeClock();
        settings = Settings.defaults();
        OnlineView nobody = new OnlineView() {
            @Override public Set<UUID> online() { return Set.of(); }
            @Override public void send(UUID to, String key, List<String> args) {}
        };
        notifier = new StoredNotifier(db, clock, nobody, () -> citizenship.citizens());
        citizenship = new CitizenshipService(db, clock, settings, notifier);
        offices = new OfficeService(db, clock, settings, citizenship, notifier, new NoGroupSync());
        directory = new PlayerDirectory(db, clock);
        elections = new ElectionService(db, clock, settings, citizenship, offices, directory, notifier, new Random(7L));
        laws = new LawService(db, clock, settings, offices, notifier);
        pause = new PauseService(db, clock, notifier);
        locations = new Locations(db, notifier);
        YamlConfiguration yaml = new YamlConfiguration();
        try (var r = new InputStreamReader(Files.newInputStream(Path.of("src/main/resources/messages_en.yml")),
                StandardCharsets.UTF_8)) {
            yaml.load(r);
        }
        Menus menus = new Menus((p, screen) -> opened.put(p.getUniqueId(), screen), null, u -> false);
        ctx = new Ctx(() -> settings, clock, citizenship, offices, elections, laws, pause, locations, directory,
            notifier, new Messages(yaml), menus, reloads::incrementAndGet, null);
        directory.seen(ME, "Alice");
        directory.seen(B, "Bob");
        directory.seen(C, "Carol");
        directory.seen(D, "Dave");

        ArgumentType<PlayerSelectorArgumentResolver> playerArg = new ArgumentType<>() {
            @Override public PlayerSelectorArgumentResolver parse(StringReader reader) {
                String word = reader.readUnquotedString();
                return src -> {
                    if (word.equals("everyone")) {
                        return new ArrayList<>(server.getOnlinePlayers());
                    }
                    Player found = server.getPlayerExact(word);
                    return found == null ? List.<Player>of() : List.<Player>of(found);
                };
            }
        };
        dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(CivicsCommand.build(ctx, playerArg));
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    // ---------------------------------------------------------------- helpers

    void dispatch(CommandSender who, String line) throws CommandSyntaxException {
        dispatcher.execute(line, new Source(who));
    }

    Screen opened(Player p) {
        return opened.get(p.getUniqueId());
    }

    static String strip(String legacy) {
        return UiText.strip(legacy);
    }

    List<String> chat(PlayerMock p) {
        List<String> out = new ArrayList<>();
        String m;
        while ((m = p.nextMessage()) != null) {
            out.add(strip(m));
        }
        return out;
    }

    List<String> console() {
        List<String> out = new ArrayList<>();
        var c = server.getConsoleSender();
        String m;
        while ((m = ((org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock) c).nextMessage()) != null) {
            out.add(strip(m));
        }
        return out;
    }

    void citizens(UUID... ids) {
        for (UUID u : ids) {
            assertTrue(citizenship.join(u).ok());
        }
    }

    void makeLeader(UUID who) {
        offices.installLeader(who, clock.instant().plus(settings.term()));
    }

    void grantAdmin(Player p) {
        p.addAttachment(plugin, "civics.admin", true);
    }

    static String text(Screen s) {
        assertInstanceOf(TextScreen.class, s);
        return String.join("\n", ((TextScreen) s).pages());
    }

    // ---------------------------------------------------------------- brief tests

    @Test void bareCommandOpensMainMenu() throws Exception {
        dispatch(alice, "civics");
        assertTrue(opened(alice) instanceof ListScreen);
        assertEquals(strip(ctx.plain("screen.main.title")), strip(((ListScreen) opened(alice)).title()));
    }

    @Test void missingArgumentOpensPicker() throws Exception {
        citizens(ME);
        makeLeader(ME);
        assertTrue(laws.enact(ME, "No diving", "Do not dive.", 0, 0).ok());
        dispatch(alice, "civics gov law repeal");
        assertEquals("Repeal law", strip(((ListScreen) opened(alice)).title()));
    }

    @Test void irreversibleCommandStillConfirms() throws Exception {
        citizens(ME);
        makeLeader(ME);
        assertTrue(laws.enact(ME, "No diving", "Do not dive.", 0, 0).ok());
        dispatch(alice, "civics gov law repeal 1");
        assertTrue(opened(alice) instanceof ConfirmScreen);
        assertEquals(1, laws.all().stream().filter(l -> l.repealedAt() == null).count());
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertEquals(0, laws.all().stream().filter(l -> l.repealedAt() == null).count(), "Yes repeals");
    }

    @Test void adminBranchNeedsPermission() {
        assertThrows(CommandSyntaxException.class, () -> dispatch(alice, "civics admin pause"));
        assertNull(opened(alice));
    }

    @Test void adminBranchWorksWithPermission() throws Exception {
        grantAdmin(alice);
        dispatch(alice, "civics admin pause");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertFalse(pause.paused(), "nothing happens before Yes");
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertTrue(pause.paused());
        dispatch(alice, "civics admin resume");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertFalse(pause.paused());
    }

    /** The exact tree of the brief, so Bedrock sees every subcommand as an enum. */
    @Test void treeContainsEveryLiteral() {
        LiteralCommandNode<CommandSourceStack> root = CivicsCommand.build(ctx);
        Set<String> literals = new HashSet<>();
        collect(root, literals);
        assertEquals(Set.of("civics", "help", "status", "citizen", "join", "leave", "election", "stand", "withdraw",
            "vote", "results", "recall", "start", "sign", "laws", "law", "gov", "appoint", "police", "judge",
            "dismiss", "enact", "repeal", "resign", "records", "elections", "admin", "inbox", "set", "townhall",
            "lectern", "open", "alt", "on", "off", "pause", "resume", "reload"), literals);
    }

    static void collect(CommandNode<CommandSourceStack> node, Set<String> out) {
        if (node instanceof LiteralCommandNode<CommandSourceStack>) {
            out.add(node.getName());
        }
        for (CommandNode<CommandSourceStack> child : node.getChildren()) {
            collect(child, out);
        }
    }

    @Test void everyCommandOfTheBriefIsExecutable() {
        CommandDispatcher<CommandSourceStack> d = new CommandDispatcher<>();
        d.getRoot().addChild(CivicsCommand.build(ctx));
        grantAdmin(alice);
        Set<String> usage = new HashSet<>(List.of(d.getAllUsage(d.getRoot(), new Source(alice), false)));
        for (String expected : List.of("civics", "civics help", "civics status", "civics citizen join",
            "civics citizen leave", "civics election status", "civics election stand", "civics election withdraw",
            "civics election vote", "civics election results", "civics election recall start",
            "civics election recall sign", "civics laws", "civics law <number>", "civics gov appoint police <player>",
            "civics gov appoint judge <player>", "civics gov dismiss <player>", "civics gov law enact",
            "civics gov law repeal <number>", "civics gov resign", "civics records laws",
            "civics records elections", "civics records admin", "civics inbox", "civics admin set townhall",
            "civics admin set lectern", "civics admin election open", "civics admin alt <player> on",
            "civics admin alt <player> off", "civics admin pause", "civics admin resume", "civics admin reload")) {
            assertTrue(usage.contains(expected), expected + " missing from " + usage);
        }
    }

    // ---------------------------------------------------------------- citizen / election

    @Test void citizenJoinActsAndLeaveConfirms() throws Exception {
        dispatch(alice, "civics citizen join");
        assertTrue(citizenship.isCitizen(ME));
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics citizen leave");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertTrue(citizenship.isCitizen(ME), "still a citizen before Yes");
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertFalse(citizenship.isCitizen(ME));
    }

    @Test void citizenAloneOpensTheCitizenshipScreen() throws Exception {
        dispatch(alice, "civics citizen");
        assertEquals(strip(ctx.plain("screen.citizenship.title")), strip(((ListScreen) opened(alice)).title()));
    }

    @Test void electionSubcommandsOpenTheirScreens() throws Exception {
        citizens(ME, B, D);
        assertTrue(elections.openFirst(D).ok());
        dispatch(alice, "civics election");
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics election status");
        assertInstanceOf(TextScreen.class, opened(alice));
        dispatch(alice, "civics election results");
        assertInstanceOf(TextScreen.class, opened(alice));
        dispatch(alice, "civics election stand");
        assertInstanceOf(InputScreen.class, opened(alice));
        assertTrue(elections.stand(ME, "Alice for Leader").ok());
        dispatch(alice, "civics election withdraw");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertTrue(elections.view().candidates().stream().anyMatch(c -> c.uuid().equals(ME)),
            "still a candidate before Yes");
    }

    @Test void voteOpensTheBallotWhenVotingIsOpenAndRefusesOtherwise() throws Exception {
        citizens(ME, B, C, D);
        assertTrue(elections.openFirst(D).ok());
        dispatch(alice, "civics election vote");
        assertNull(opened(alice), "no vote is open");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("no vote")), "the reason is told");
        assertTrue(elections.stand(B, "Bob for Leader").ok());
        assertTrue(elections.stand(C, "Carol cares").ok());
        clock.advance(settings.nominations());
        elections.processDue();
        dispatch(alice, "civics election vote");
        ListScreen ballot = assertInstanceOf(ListScreen.class, opened(alice));
        assertEquals(2, ballot.buttons().size());
        ballot.buttons().get(0).action().run();
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertFalse(elections.hasVoted(ME), "no vote before Yes");
    }

    @Test void recallCommandsConfirm() throws Exception {
        citizens(ME, B, C, D);
        makeLeader(D);
        // A TERM row is needed for petitions: a one-candidate confirmation that everyone approves.
        assertTrue(elections.openFirst(D).ok());
        assertTrue(elections.stand(D, "again").ok());
        clock.advance(settings.nominations());
        elections.processDue();
        for (UUID u : List.of(ME, B, C)) {
            assertTrue(elections.vote(u, ElectionService.YES).ok());
        }
        clock.advance(settings.voting());
        elections.processDue();
        assertEquals(dev.fosse.civics.core.election.ElectionPhase.TERM, elections.view().phase());
        dispatch(alice, "civics election recall start");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertFalse(elections.petition().open(), "nothing started before Yes");
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertTrue(elections.petition().open());
        dispatch(bob, "civics election recall sign");
        assertInstanceOf(ConfirmScreen.class, opened(bob));
        assertFalse(elections.petition().signers().contains(B));
        ((ConfirmScreen) opened(bob)).onYes().run();
        assertTrue(elections.petition().signers().contains(B));
    }

    // ---------------------------------------------------------------- laws and records

    @Test void lawCommandsOpenTheBook() throws Exception {
        citizens(ME);
        makeLeader(ME);
        assertTrue(laws.enact(ME, "No diving", "Do not dive in the pool.", 0, 0).ok());
        dispatch(alice, "civics laws");
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics law 1");
        assertTrue(text(opened(alice)).contains("Do not dive in the pool."));
        opened.clear();
        dispatch(alice, "civics law 9");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("no law #9")));
    }

    @Test void recordsAndInboxOpenTheirScreens() throws Exception {
        dispatch(alice, "civics records");
        assertInstanceOf(ListScreen.class, opened(alice));
        for (String type : List.of("laws", "elections", "admin")) {
            opened.clear();
            dispatch(alice, "civics records " + type);
            assertInstanceOf(TextScreen.class, opened(alice), type);
        }
        dispatch(alice, "civics inbox");
        assertInstanceOf(TextScreen.class, opened(alice));
    }

    // ---------------------------------------------------------------- government

    @Test void appointWithAPlayerConfirmsAndWithoutOpensThePicker() throws Exception {
        citizens(ME, B, C);
        makeLeader(ME);
        dispatch(alice, "civics gov appoint police");
        assertEquals("Appoint Police", strip(((ListScreen) opened(alice)).title()));
        dispatch(alice, "civics gov appoint police Bob");
        ConfirmScreen confirm = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertTrue(strip(confirm.body()).contains("Bob"), confirm.body());
        assertEquals(Optional.empty(), offices.officeOf(B), "nothing before Yes");
        confirm.onYes().run();
        assertEquals(Optional.of(Office.POLICE), offices.officeOf(B));
        dispatch(alice, "civics gov appoint judge Bob");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
    }

    @Test void dismissWithAPlayerConfirms() throws Exception {
        citizens(ME, B);
        makeLeader(ME);
        assertTrue(offices.appoint(ME, B, Office.POLICE).ok());
        dispatch(alice, "civics gov dismiss");
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics gov dismiss Bob");
        ConfirmScreen confirm = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(Optional.of(Office.POLICE), offices.officeOf(B));
        confirm.onYes().run();
        assertEquals(Optional.empty(), offices.officeOf(B));
    }

    @Test void dismissOfSomeoneWithoutOfficeIsRefused() throws Exception {
        citizens(ME, B);
        makeLeader(ME);
        opened.clear();
        dispatch(alice, "civics gov dismiss Bob");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("Bob") && m.contains("no appointed office")));
    }

    /** Regression: players are named in text, never shown as a UUID. */
    @Test void dismissRefusalAndStatusShowNamesNotUuids() throws Exception {
        java.util.regex.Pattern uuid = java.util.regex.Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
        citizens(ME, B, C, D);
        makeLeader(ME);
        assertTrue(offices.appoint(ME, C, Office.JUDGE).ok());
        assertTrue(offices.appoint(ME, D, Office.POLICE).ok());
        chat(alice);
        dispatch(alice, "civics gov dismiss Bob");
        String refusal = String.join("\n", chat(alice));
        assertTrue(refusal.contains("Bob"), refusal);
        assertFalse(uuid.matcher(refusal).find(), refusal);

        dispatch(alice, "civics status");
        String status = String.join("\n", chat(alice));
        assertTrue(status.contains("Alice"), status);
        assertFalse(uuid.matcher(status).find(), status);
        for (UUID id : List.of(ME, B, C, D)) {
            assertFalse(status.contains(id.toString()), status);
        }
    }

    @Test void selectorThatIsNotExactlyOnePlayerIsRefused() throws Exception {
        citizens(ME, B);
        makeLeader(ME);
        for (String selector : List.of("everyone", "nobody")) {
            dispatch(alice, "civics gov appoint police " + selector);
            assertNull(opened(alice), selector);
            assertTrue(chat(alice).stream().anyMatch(m -> m.contains("exactly one online player")), selector);
        }
    }

    @Test void governmentCommandsNeedTheLeader() throws Exception {
        citizens(ME, B);
        makeLeader(B);
        opened.clear();
        dispatch(alice, "civics gov appoint police Bob");
        dispatch(alice, "civics gov dismiss Bob");
        dispatch(alice, "civics gov law enact");
        dispatch(alice, "civics gov law repeal 1");
        dispatch(alice, "civics gov resign");
        assertNull(opened(alice));
        assertEquals(5, chat(alice).stream().filter(m -> m.contains("Only the Leader")).count());
    }

    @Test void enactAndResignOpenTheirFlows() throws Exception {
        citizens(ME);
        makeLeader(ME);
        dispatch(alice, "civics gov law enact");
        InputScreen input = assertInstanceOf(InputScreen.class, opened(alice));
        assertEquals(4, input.fields().size());
        dispatch(alice, "civics gov resign");
        assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(Optional.of(ME), offices.leader(), "still Leader before Yes");
        dispatch(alice, "civics gov");
        assertInstanceOf(ListScreen.class, opened(alice));
    }

    @Test void repealOfAnUnknownLawIsRefused() throws Exception {
        citizens(ME);
        makeLeader(ME);
        dispatch(alice, "civics gov law repeal 4");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("no law #4")));
    }

    // ---------------------------------------------------------------- admin

    @Test void adminSetUsesTheBlockLookedAt() throws Exception {
        grantAdmin(alice);
        WorldMock world = server.addSimpleWorld("world");
        Block block = world.getBlockAt(3, 64, -7);
        block.setType(Material.STONE);
        alice.target = block;
        dispatch(alice, "civics admin set townhall");
        assertEquals(Optional.of(new BlockPos("world", 3, 64, -7)), locations.get(Locations.Kind.TOWN_HALL));
        dispatch(alice, "civics admin set lectern");
        assertEquals(Optional.empty(), locations.get(Locations.Kind.LAW_LECTERN), "stone is not a lectern");
        block.setType(Material.LECTERN);
        dispatch(alice, "civics admin set lectern");
        assertEquals(Optional.of(new BlockPos("world", 3, 64, -7)), locations.get(Locations.Kind.LAW_LECTERN));
    }

    @Test void adminElectionOpenConfirmsAndAltConfirms() throws Exception {
        grantAdmin(alice);
        citizens(B);
        dispatch(alice, "civics admin election open");
        ConfirmScreen open = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(dev.fosse.civics.core.election.ElectionPhase.NONE, elections.view().phase());
        open.onYes().run();
        assertEquals(dev.fosse.civics.core.election.ElectionPhase.NOMINATIONS, elections.view().phase());

        dispatch(alice, "civics admin alt Bob on");
        ConfirmScreen alt = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertFalse(citizenship.isAlt(B), "nothing before Yes");
        alt.onYes().run();
        assertTrue(citizenship.isAlt(B));
        dispatch(alice, "civics admin alt Bob off");
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertFalse(citizenship.isAlt(B));
    }

    @Test void adminAltWithoutEnoughArgumentsOpensThePicker() throws Exception {
        grantAdmin(alice);
        citizens(B);
        dispatch(alice, "civics admin alt");
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics admin alt Bob");
        assertInstanceOf(InputScreen.class, opened(alice));
        dispatch(alice, "civics admin");
        assertInstanceOf(ListScreen.class, opened(alice));
    }

    @Test void adminSelectorNeedsExactlyOnePlayer() throws Exception {
        grantAdmin(alice);
        dispatch(alice, "civics admin alt everyone on");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("exactly one online player")));
    }

    @Test void adminReloadRunsTheReload() throws Exception {
        grantAdmin(alice);
        dispatch(alice, "civics admin reload");
        assertEquals(1, reloads.get());
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("reloaded")));
    }

    @Test void adminPauseAndResumeRefuseWhenTheStateIsAlreadyThere() throws Exception {
        grantAdmin(alice);
        opened.clear();
        dispatch(alice, "civics admin resume");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("not paused")));
        assertTrue(pause.pause(ME).ok());
        dispatch(alice, "civics admin pause");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("already paused")));
    }

    // ---------------------------------------------------------------- help, status, console

    @Test void helpAndStatusPrintForPlayers() throws Exception {
        citizens(ME);
        dispatch(alice, "civics help");
        List<String> help = chat(alice);
        assertTrue(help.size() >= 9, help.toString());
        assertTrue(help.stream().noneMatch(l -> l.startsWith("!")), help.toString());
        assertTrue(help.stream().anyMatch(l -> l.contains("/civics gov")));
        assertTrue(help.stream().noneMatch(l -> l.contains("/civics admin")), "admin line only for admins");
        grantAdmin(alice);
        dispatch(alice, "civics help");
        assertTrue(chat(alice).stream().anyMatch(l -> l.contains("/civics admin")));

        makeLeader(ME);
        dispatch(alice, "civics status");
        List<String> status = chat(alice);
        String all = String.join("\n", status);
        assertTrue(all.contains("citizen"), all);
        assertTrue(all.contains(settings.leaderTitle() + ": Alice"), all);
        assertTrue(all.contains("Unread inbox entries: 0"), all);
        assertTrue(status.stream().noneMatch(l -> l.startsWith("!")), all);
        assertNull(opened(alice), "status is text, not a screen");
    }

    @Test void consoleGetsTextForReadOnlyCommands() throws Exception {
        citizens(ME);
        makeLeader(ME);
        assertTrue(laws.enact(ME, "No diving", "Do not dive in the pool.", 0, 0).ok());
        var console = server.getConsoleSender();
        for (String line : List.of("civics help", "civics status", "civics laws", "civics law 1",
            "civics election status", "civics election results", "civics records laws",
            "civics records elections", "civics records admin")) {
            dispatch(console, line);
            List<String> out = console();
            assertFalse(out.isEmpty(), line);
            assertTrue(out.stream().noneMatch(l -> l.startsWith("!") || l.contains("Only players")), line + " " + out);
        }
        dispatch(console, "civics law 1");
        assertTrue(String.join("\n", console()).contains("Do not dive in the pool."));
        dispatch(console, "civics laws");
        assertTrue(String.join("\n", console()).contains("#1"));
        dispatch(console, "civics law 7");
        assertTrue(String.join("\n", console()).contains("no law #7"));
        assertTrue(opened.isEmpty(), "the console never opens a screen");
    }

    @Test void consoleIsToldPlayersOnlyForEverythingElse() throws Exception {
        var console = server.getConsoleSender();
        for (String line : List.of("civics", "civics citizen join", "civics citizen leave", "civics citizen",
            "civics election", "civics election stand", "civics election withdraw", "civics election vote",
            "civics election recall start", "civics election recall sign", "civics inbox", "civics gov",
            "civics gov resign", "civics gov law enact", "civics gov law repeal 1", "civics gov appoint police Alice",
            "civics gov dismiss Alice", "civics admin pause", "civics admin resume",
            "civics admin set townhall", "civics admin election open", "civics admin alt Alice on")) {
            dispatch(console, line);
            List<String> out = console();
            assertEquals(1, out.size(), line + " " + out);
            assertTrue(out.get(0).contains("Only players"), line + " " + out);
        }
        assertTrue(opened.isEmpty());
        assertEquals(0, reloads.get());
    }

    @Test void consoleMayReload() throws Exception {
        dispatch(server.getConsoleSender(), "civics admin reload");
        assertEquals(1, reloads.get());
        List<String> out = console();
        assertEquals(1, out.size(), out.toString());
        assertTrue(out.get(0).contains("reloaded"), out.toString());
    }
}
