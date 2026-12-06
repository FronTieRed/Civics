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
import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.bank.FakeInventory;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.money.PublicLedger;
import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
import dev.fosse.civics.platform.BankBlocks;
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
import dev.fosse.civics.ui.screens.Money;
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
    ArgumentType<PlayerSelectorArgumentResolver> playerArg;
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

        playerArg = new ArgumentType<>() {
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

    // ---------------------------------------------------------------- money (phase 2)

    Ledger ledger;
    BankService bank;
    BankBlocks banks;
    final FakeInventory inventory = new FakeInventory();
    boolean nearBank = true;

    /** Rebuilds ctx with the money bundle and a fresh dispatcher, as when the economy module is enabled. */
    void economy() {
        ledger = new Ledger(db, clock);
        DebtService debts = new DebtService(db, clock, ledger, notifier);
        TaxService tax = new TaxService(db, clock, () -> settings, offices, notifier);
        bank = new BankService(db, clock, () -> settings, ledger, debts, tax, notifier);
        banks = new BankBlocks(db, () -> settings);
        Money money = new Money(ledger, debts, new PaymentService(ledger, debts, directory, notifier, () -> settings), bank, tax,
            new GrantService(ledger, debts, offices, directory, () -> settings, notifier),
            new AdminMoney(ledger, debts, notifier), new PublicLedger(db, directory), p -> nearBank,
            p -> inventory, banks);
        ctx = new Ctx(ctx.settings(), clock, citizenship, offices, elections, laws, pause, locations, directory,
            notifier, ctx.messages(), ctx.menus(), ctx.reload(), money);
        dispatcher = new CommandDispatcher<>();
        dispatcher.getRoot().addChild(CivicsCommand.build(ctx, playerArg));
    }

    void fund(UUID who, long amount) {
        ledger.mint(Ledger.account(who), amount, MoneyType.ADMIN_MINT, D, "test");
    }

    long bal(UUID who) {
        return ledger.balance(Ledger.account(who));
    }

    static final Set<String> MONEY_LITERALS = Set.of("balance", "pay", "deposit", "debt", "repay", "treasury",
        "ledger", "debtors", "tax", "salary", "grant", "bank", "unset", "journal", "complete", "void", "rate");

    @Test void moneyCommandsAbsentWhenEconomyModuleOff() {
        assertNull(ctx.money());
        Set<String> literals = new HashSet<>();
        collect(CivicsCommand.build(ctx), literals);
        for (String money : MONEY_LITERALS) {
            assertFalse(literals.contains(money), money);
        }
        assertFalse(literals.contains("balance"));
        assertFalse(literals.contains("pay"));
        assertFalse(literals.contains("deposit"));
    }

    @Test void moneyCommandsAbsentWhenTheConfigurationTurnsTheModuleOff() {
        economy();
        settings = new Settings(settings.leaderTitle(), settings.maxPolice(), settings.rejoinCooldown(),
            settings.judgeInactive(), settings.leaderAbsent(), settings.term(), settings.nominations(),
            settings.voting(), settings.runoff(), settings.turnoutExtension(), settings.minTurnout(),
            settings.reopenAfterNoCandidates(), settings.recallThreshold(), settings.recallCooldown(),
            settings.statementMax(), settings.lawNotice(), settings.lawTitleMax(), settings.lawTextMax(),
            settings.inboxRetention(), settings.displayZone(), settings.cancelWord(), settings.doneWord(), false,
            settings.economy());
        ctx = new Ctx(() -> settings, clock, citizenship, offices, elections, laws, pause, locations, directory,
            notifier, ctx.messages(), ctx.menus(), ctx.reload(), ctx.money());
        Set<String> literals = new HashSet<>();
        collect(CivicsCommand.build(ctx), literals);
        assertTrue(literals.stream().noneMatch(MONEY_LITERALS::contains), literals.toString());
    }

    @Test void moneyTreeHasEveryCommandOfTheSpec() {
        economy();
        CommandDispatcher<CommandSourceStack> d = new CommandDispatcher<>();
        d.getRoot().addChild(CivicsCommand.build(ctx));
        grantAdmin(alice);
        Set<String> usage = new HashSet<>(List.of(d.getAllUsage(d.getRoot(), new Source(alice), false)));
        for (String expected : List.of("civics balance", "civics pay", "civics pay <player>",
            "civics pay <player> <amount>", "civics deposit", "civics deposit <diamonds>", "civics withdraw",
            "civics withdraw <diamonds>", "civics debt", "civics repay", "civics repay <amount>", "civics treasury",
            "civics ledger", "civics debtors", "civics gov tax", "civics gov salary", "civics gov grant",
            "civics gov grant <player>", "civics gov grant <player> <amount>", "civics admin set bank",
            "civics admin unset bank", "civics admin balance", "civics admin balance treasury",
            "civics admin balance <player>", "civics admin balance <player> <amount> <reason>",
            "civics admin balance treasury <amount> <reason>", "civics admin journal",
            "civics admin journal <id> complete", "civics admin journal <id> void", "civics admin rate",
            "civics admin rate <rate>",
            // phase 1 commands are all still there
            "civics admin set townhall", "civics admin set lectern", "civics election withdraw")) {
            assertTrue(usage.contains(expected), expected + " missing from " + usage);
        }
    }

    @Test void bankCommandsAwayFromBankAreRefused() throws Exception {
        economy();
        nearBank = false;
        inventory.set(10);
        fund(ME, 100);
        dispatch(alice, "civics deposit 3");
        assertInstanceOf(ListScreen.class, opened(alice), "back to the bank screen, no Confirm");
        dispatch(alice, "civics withdraw 2");
        assertInstanceOf(ListScreen.class, opened(alice));
        opened.clear();
        dispatch(alice, "civics deposit");
        dispatch(alice, "civics withdraw");
        assertFalse(opened(alice) instanceof InputScreen);
        assertEquals(4, chat(alice).stream().filter(m -> m.contains("Go to a bank")).count());
        assertEquals(100, bal(ME));
        assertEquals(10, inventory.plainDiamonds());
    }

    @Test void depositAndWithdrawAtABankConfirmFirst() throws Exception {
        economy();
        inventory.set(5);
        dispatch(alice, "civics deposit 9");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("plain diamonds")));
        dispatch(alice, "civics deposit 3");
        ConfirmScreen deposit = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(0, bal(ME), "nothing before Yes");
        deposit.onYes().run();
        assertEquals(30, bal(ME));
        assertEquals(2, inventory.plainDiamonds());

        dispatch(alice, "civics withdraw 4");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("not have enough money")));
        dispatch(alice, "civics withdraw 2");
        ConfirmScreen withdraw = assertInstanceOf(ConfirmScreen.class, opened(alice));
        withdraw.onYes().run();
        assertEquals(10, bal(ME));
        assertEquals(4, inventory.plainDiamonds());

        inventory.capacity(4);
        dispatch(alice, "civics withdraw 1");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("no room")));
        dispatch(alice, "civics deposit");
        assertInstanceOf(InputScreen.class, opened(alice));
    }

    @Test void payCommandConfirmsAndFallsBackToThePicker() throws Exception {
        economy();
        fund(ME, 50);
        dispatch(alice, "civics pay");
        ListScreen picker = assertInstanceOf(ListScreen.class, opened(alice));
        assertTrue(picker.buttons().stream().anyMatch(b -> strip(b.label()).contains("Carol")),
            "offline players are in the picker");
        dispatch(alice, "civics pay Bob");
        assertInstanceOf(InputScreen.class, opened(alice));
        dispatch(alice, "civics pay Bob 20");
        ConfirmScreen confirm = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(0, bal(B));
        confirm.onYes().run();
        assertEquals(20, bal(B));
        assertEquals(30, bal(ME));
        opened.clear();
        dispatch(alice, "civics pay Alice 5");
        dispatch(alice, "civics pay Bob 31");
        assertNull(opened(alice));
        List<String> said = chat(alice);
        assertTrue(said.stream().anyMatch(m -> m.contains("cannot pay yourself")), said.toString());
        assertTrue(said.stream().anyMatch(m -> m.contains("not have enough money")), said.toString());
    }

    @Test void balanceDebtTreasuryAndLedgerAnswer() throws Exception {
        economy();
        fund(ME, 12);
        dispatch(alice, "civics balance");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("12 Credits")));
        dispatch(alice, "civics debt");
        assertInstanceOf(ListScreen.class, opened(alice));
        dispatch(alice, "civics repay 3");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("owe nothing")));
        dispatch(alice, "civics treasury");
        assertTrue(text(opened(alice)).contains("Treasury balance"));
        dispatch(alice, "civics ledger");
        assertInstanceOf(TextScreen.class, opened(alice));
        dispatch(alice, "civics debtors");
        assertTrue(text(opened(alice)).contains("Only the Police"), text(opened(alice)));

        var console = server.getConsoleSender();
        dispatch(console, "civics treasury");
        assertTrue(String.join("\n", console()).contains("Treasury balance"));
        dispatch(console, "civics balance");
        assertTrue(String.join("\n", console()).contains("Only players"));
    }

    @Test void governmentMoneyCommandsNeedTheLeader() throws Exception {
        economy();
        citizens(ME, B);
        makeLeader(B);
        opened.clear();
        dispatch(alice, "civics gov tax");
        dispatch(alice, "civics gov salary");
        dispatch(alice, "civics gov grant");
        dispatch(alice, "civics gov grant Bob 5");
        assertNull(opened(alice));
        assertEquals(4, chat(alice).stream().filter(m -> m.contains("Only the Leader")).count());

        dispatch(bob, "civics gov tax");
        assertEquals(3, assertInstanceOf(InputScreen.class, opened(bob)).fields().size());
        dispatch(bob, "civics gov salary");
        assertEquals(3, assertInstanceOf(InputScreen.class, opened(bob)).fields().size());
        dispatch(bob, "civics gov grant");
        assertInstanceOf(ListScreen.class, opened(bob));
        ledger.mint(Ledger.TREASURY, 40, MoneyType.ADMIN_MINT, D, "test");
        dispatch(bob, "civics gov grant Alice 25");
        InputScreen grant = assertInstanceOf(InputScreen.class, opened(bob));
        assertEquals(25, ((dev.fosse.civics.ui.Field.NumberField) grant.fields().get(0)).initial());
        opened.clear();
        dispatch(bob, "civics gov grant Bob 5");
        assertNull(opened(bob), "no self-grant under the default Charter");
    }

    @Test void adminBalanceReadsAndAdjustsWithAConfirm() throws Exception {
        economy();
        grantAdmin(alice);
        fund(B, 7);
        dispatch(alice, "civics admin balance Bob");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("Bob holds 7 Credits")));
        dispatch(alice, "civics admin balance treasury 100 seed money");
        ConfirmScreen add = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(0, ledger.balance(Ledger.TREASURY));
        add.onYes().run();
        assertEquals(100, ledger.balance(Ledger.TREASURY));
        dispatch(alice, "civics admin balance Bob -5 mistake");
        ((ConfirmScreen) opened(alice)).onYes().run();
        assertEquals(2, bal(B));
        dispatch(alice, "civics admin balance Bob 5");
        assertInstanceOf(InputScreen.class, opened(alice), "no reason: the adjustment screen");
        dispatch(alice, "civics admin balance");
        assertInstanceOf(ListScreen.class, opened(alice));
        opened.clear();
        dispatch(alice, "civics admin balance Bob 0 nothing");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("must not be zero")));

        dispatch(server.getConsoleSender(), "civics admin balance treasury");
        assertTrue(String.join("\n", console()).contains("Treasury holds 100 Credits"));
        assertThrows(CommandSyntaxException.class, () -> dispatch(bob, "civics admin balance Bob"));
    }

    @Test void adminSetAndUnsetBank() throws Exception {
        economy();
        grantAdmin(alice);
        WorldMock world = server.addSimpleWorld("world");
        Block block = world.getBlockAt(2, 64, 2);
        block.setType(Material.GOLD_BLOCK);
        alice.target = block;
        dispatch(alice, "civics admin set bank");
        assertTrue(banks.isBank(block));
        dispatch(alice, "civics admin unset bank");
        assertFalse(banks.isBank(block));
        alice.target = null;
        dispatch(alice, "civics admin set bank");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("Look at a block")));
    }

    @Test void adminJournalAndRate() throws Exception {
        economy();
        grantAdmin(alice);
        opened.clear();
        dispatch(alice, "civics admin journal 5 complete");
        assertNull(opened(alice));
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("#5 is not disputed")));
        dispatch(alice, "civics admin journal");
        assertInstanceOf(ListScreen.class, opened(alice));

        dispatch(alice, "civics admin rate");
        assertTrue(chat(alice).stream().anyMatch(m -> m.contains("10 per diamond")));
        dispatch(alice, "civics admin rate 20");
        ConfirmScreen rate = assertInstanceOf(ConfirmScreen.class, opened(alice));
        assertEquals(10, bank.rate(), "nothing before Yes");
        rate.onYes().run();
        assertEquals(20, bank.rate());
    }
}
