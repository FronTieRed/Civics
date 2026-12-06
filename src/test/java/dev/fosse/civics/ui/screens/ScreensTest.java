package dev.fosse.civics.ui.screens;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.Locations.BlockPos;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.bank.BankService;
import dev.fosse.civics.core.bank.FakeInventory;
import dev.fosse.civics.core.money.AdminMoney;
import dev.fosse.civics.core.money.DebtService;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.money.MoneyType;
import dev.fosse.civics.core.money.PaymentService;
import dev.fosse.civics.core.money.PublicLedger;
import dev.fosse.civics.core.tax.TaxRates;
import dev.fosse.civics.core.tax.TaxService;
import dev.fosse.civics.core.treasury.GrantService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionPhase;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.election.ElectionService.Result;
import dev.fosse.civics.core.law.Law;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.OnlineView;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.GroupSync;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.platform.BankBlocks;
import dev.fosse.civics.platform.Messages;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Field.NumberField;
import dev.fosse.civics.ui.Field.TextField;
import dev.fosse.civics.ui.Field.ToggleField;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

class ScreensTest {
    static final UUID ME = new UUID(0, 1), B = new UUID(0, 2), C = new UUID(0, 3), D = new UUID(0, 4);

    /** MockBukkit does not implement getTargetBlockExact; the test decides which block is looked at. */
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

    ServerMock server;
    Plugin plugin;
    LookingPlayer player;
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
    final Map<UUID, Screen> opened = new LinkedHashMap<>();
    final List<Screen> history = new ArrayList<>();

    @BeforeEach void setUp() throws Exception {
        server = MockBukkit.mock();
        plugin = MockBukkit.createMockPlugin();
        player = new LookingPlayer(server, "Alice", ME);
        server.addPlayer(player);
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
        Menus menus = new Menus((p, screen) -> {
            opened.put(p.getUniqueId(), screen);
            history.add(screen);
        }, null, u -> false);
        ctx = new Ctx(() -> settings, clock, citizenship, offices, elections, laws, pause, locations, directory,
            notifier, new Messages(yaml), menus, () -> {}, null);
        directory.seen(ME, "Alice");
        directory.seen(B, "Bob");
        directory.seen(C, "Carol");
        directory.seen(D, "Dave");
    }

    @AfterEach void tearDown() {
        MockBukkit.unmock();
    }

    // ---------------------------------------------------------------- helpers

    static String strip(String legacy) {
        return UiText.strip(legacy);
    }

    static List<String> labels(Screen s) {
        return ((ListScreen) s).buttons().stream().map(b -> strip(b.label())).toList();
    }

    static Button button(Screen s, String label) {
        assertInstanceOf(ListScreen.class, s, "expected a list screen to find " + label);
        return ((ListScreen) s).buttons().stream().filter(b -> strip(b.label()).equals(label)).findFirst()
            .orElseThrow(() -> new AssertionError("no button " + label + " in " + labels(s)));
    }

    /** Presses an enabled button and returns the screen it opened. */
    Screen click(Screen s, String label) {
        Button b = button(s, label);
        assertTrue(b.enabled(), label + " should be enabled but: " + b.disabledReason());
        opened.remove(ME);
        b.action().run();
        return opened.get(ME);
    }

    Screen main() {
        return MainMenu.screen(ctx, player);
    }

    Screen open(String... path) {
        Screen s = main();
        for (String label : path) {
            s = click(s, label);
        }
        return s;
    }

    Screen submit(Screen s, List<Object> values) {
        assertInstanceOf(InputScreen.class, s);
        opened.remove(ME);
        ((InputScreen) s).onSubmit().accept(values);
        return opened.get(ME);
    }

    Screen yes(Screen s) {
        assertInstanceOf(ConfirmScreen.class, s);
        opened.remove(ME);
        ((ConfirmScreen) s).onYes().run();
        return opened.get(ME);
    }

    Screen no(Screen s) {
        assertInstanceOf(ConfirmScreen.class, s);
        opened.remove(ME);
        ((ConfirmScreen) s).onNo().run();
        return opened.get(ME);
    }

    List<String> chat() {
        List<String> out = new ArrayList<>();
        String m;
        while ((m = player.nextMessage()) != null) {
            out.add(strip(m));
        }
        return out;
    }

    static String text(Screen s) {
        assertInstanceOf(TextScreen.class, s);
        return String.join("\n", ((TextScreen) s).pages());
    }

    void citizens(UUID... ids) {
        for (UUID u : ids) {
            assertTrue(citizenship.join(u).ok());
        }
    }

    void makeLeader(UUID who) {
        offices.installLeader(who, clock.instant().plus(settings.term()));
    }

    /** Citizens ME, B, C (and D); B and C stand; nominations close, so a two-candidate vote is open. */
    void twoCandidateVote() {
        citizens(ME, B, C, D);
        assertTrue(elections.openFirst(D).ok());
        assertTrue(elections.stand(B, "Bob for Leader").ok());
        assertTrue(elections.stand(C, "Carol cares").ok());
        clock.advance(settings.nominations());
        elections.processDue();
        assertEquals(ElectionPhase.VOTING, elections.view().phase());
    }

    void grantAdmin() {
        player.addAttachment(plugin, Ctx.ADMIN_PERMISSION, true);
    }

    // ---------------------------------------------------------------- brief tests

    @Test void mainMenuOrderIsFixed() {
        assertEquals(List.of("Citizenship", "Elections", "Law book", "Government", "Public record", "Inbox (0)",
            "Admin"), labels(main()));
        assertNull(((ListScreen) main()).back(), "the main menu is the root");
    }

    @Test void governmentDisabledForNonLeaderWithReason() {
        Button gov = button(main(), "Government");
        assertFalse(gov.enabled());
        assertNotNull(gov.disabledReason());
        assertFalse(strip(gov.disabledReason()).isBlank());
        assertTrue(strip(gov.disabledReason()).contains(settings.leaderTitle()), gov.disabledReason());

        citizens(ME);
        makeLeader(ME);
        assertTrue(button(main(), "Government").enabled());
        assertEquals(List.of("Appoint Police", "Appoint Judge", "Dismiss", "Enact law", "Repeal law", "Resign"),
            labels(open("Government")));
    }

    @Test void adminNeedsThePermission() {
        Button admin = button(main(), "Admin");
        assertFalse(admin.enabled());
        assertFalse(strip(admin.disabledReason()).isBlank());
        grantAdmin();
        assertTrue(button(main(), "Admin").enabled());
        assertEquals(List.of("Set Town Hall", "Set law lectern", "Open first election", "Flag alt", "Pause"),
            labels(open("Admin")));
    }

    @Test void voteFlowEndsInConfirmAndCastsOnce() {
        twoCandidateVote();
        Screen ballot = open("Elections", "Vote");
        assertEquals(Set.of("Bob", "Carol"), Set.copyOf(labels(ballot)), "ballot order is the service's");
        assertTrue(strip(((ListScreen) ballot).body()).contains("Bob for Leader"), "statements are shown");

        Screen confirm = click(ballot, "Bob");
        assertInstanceOf(ConfirmScreen.class, confirm);
        assertTrue(strip(((ConfirmScreen) confirm).body()).contains("Bob"));
        assertFalse(elections.hasVoted(ME));

        Screen afterNo = no(confirm);
        assertFalse(elections.hasVoted(ME));
        assertEquals(labels(ballot), labels(afterNo), "No goes back to the ballot");

        confirm = click(afterNo, "Bob");
        Screen afterYes = yes(confirm);
        assertTrue(elections.hasVoted(ME));
        assertEquals(1, elections.view().votesCast());
        assertTrue(chat().stream().anyMatch(m -> m.contains("Your vote has been cast")));
        assertTrue(labels(afterYes).contains("Vote"), "Yes re-opens the Elections screen");

        // A stale second Yes (double press) is refused by the service; still one ballot.
        ((ConfirmScreen) confirm).onYes().run();
        assertEquals(1, elections.view().votesCast());
        assertTrue(chat().stream().anyMatch(m -> m.contains("already voted")));
    }

    @Test void votedPlayerSeesVoteDisabled() {
        twoCandidateVote();
        assertTrue(button(open("Elections"), "Vote").enabled());
        assertTrue(elections.vote(ME, C.toString()).ok());
        Button vote = button(open("Elections"), "Vote");
        assertFalse(vote.enabled());
        assertTrue(strip(vote.disabledReason()).contains("already voted"), vote.disabledReason());
    }

    @Test void standFlowPassesStatementThrough() {
        citizens(ME, B);
        assertTrue(elections.openFirst(B).ok());
        Screen input = open("Elections", "Stand");
        assertInstanceOf(InputScreen.class, input);
        List<Field> fields = ((InputScreen) input).fields();
        assertEquals(1, fields.size());
        TextField statement = assertInstanceOf(TextField.class, fields.get(0));
        assertEquals(settings.statementMax(), statement.maxLength());
        assertFalse(statement.multiline());

        Screen confirm = submit(input, List.of("hello"));
        assertInstanceOf(ConfirmScreen.class, confirm);
        assertTrue(strip(((ConfirmScreen) confirm).body()).contains("hello"));
        assertTrue(elections.view().candidates().isEmpty(), "nothing happens before Yes");

        yes(confirm);
        assertEquals(List.of(new dev.fosse.civics.core.election.ElectionView.Candidate(ME, "hello")),
            elections.view().candidates());
        assertFalse(button(open("Elections"), "Stand").enabled(), "already a candidate");
    }

    @Test void standCancelGoesBackToElections() {
        citizens(ME, B);
        elections.openFirst(B);
        Screen input = open("Elections", "Stand");
        opened.remove(ME);
        ((InputScreen) input).onCancel().run();
        assertTrue(labels(opened.get(ME)).contains("Stand"));
        assertTrue(elections.view().candidates().isEmpty());
    }

    @Test void enactFlowCollectsFourFieldsInOrder() {
        citizens(ME);
        makeLeader(ME);
        Screen input = open("Government", "Enact law");
        List<Field> f = ((InputScreen) input).fields();
        assertEquals(4, f.size());
        TextField title = assertInstanceOf(TextField.class, f.get(0));
        assertEquals(40, title.maxLength());
        assertFalse(title.multiline());
        TextField body = assertInstanceOf(TextField.class, f.get(1));
        assertEquals(1500, body.maxLength());
        assertTrue(body.multiline());
        NumberField fine = assertInstanceOf(NumberField.class, f.get(2));
        NumberField jail = assertInstanceOf(NumberField.class, f.get(3));
        assertEquals(0, fine.min());
        assertEquals(0, jail.min());
        assertEquals(List.of("Title", "Text", "Max fine", "Max jail (minutes)"),
            f.stream().map(x -> strip(x.label())).toList());

        Screen confirm = submit(input, List.of("No diving", "Do not dive in the pool.", 50, 10));
        assertInstanceOf(ConfirmScreen.class, confirm);
        assertTrue(strip(((ConfirmScreen) confirm).body()).contains("No diving"));
        assertTrue(laws.all().isEmpty());

        yes(confirm);
        assertEquals(1, laws.all().size());
        Law law = laws.all().get(0);
        assertEquals("No diving", law.title());
        assertEquals("Do not dive in the pool.", law.text());
        assertEquals(50, law.maxFine());
        assertEquals(10, law.maxJailMinutes());
        assertEquals(ME, law.enactedBy());
    }

    @Test void everyIrreversibleActionPassesThroughConfirm() {
        twoCandidateVote();
        makeLeader(ME);
        assertTrue(offices.appoint(ME, C, Office.POLICE).ok());
        assertTrue(laws.enact(ME, "Old law", "Some text.", 0, 0).ok());

        // leave
        assertInstanceOf(ConfirmScreen.class, open("Citizenship", "Leave citizenship"));
        assertTrue(citizenship.isCitizen(ME));
        // vote
        assertInstanceOf(ConfirmScreen.class, open("Elections", "Vote", "Bob"));
        assertFalse(elections.hasVoted(ME));
        // enact
        Screen enact = submit(open("Government", "Enact law"), List.of("New law", "Text.", 0, 0));
        assertInstanceOf(ConfirmScreen.class, enact);
        assertEquals(1, laws.all().size());
        // repeal
        Screen repealPicker = open("Government", "Repeal law");
        assertEquals(List.of("#1 Old law [pending]"), labels(repealPicker));
        assertInstanceOf(ConfirmScreen.class, click(repealPicker, "#1 Old law [pending]"));
        assertNull(laws.get(1).orElseThrow().repealedAt());
        // resign
        assertInstanceOf(ConfirmScreen.class, open("Government", "Resign"));
        assertEquals(Optional.of(ME), offices.leader());
        // appoint (Police and Judge); C already holds Police, so only B and D are offered
        Screen police = open("Government", "Appoint Police");
        assertEquals(List.of("Bob", "Dave"), labels(police));
        assertInstanceOf(ConfirmScreen.class, click(police, "Bob"));
        assertEquals(List.of(C), offices.police());
        assertInstanceOf(ConfirmScreen.class, open("Government", "Appoint Judge", "Bob"));
        assertEquals(Optional.empty(), offices.judge());
        // dismiss
        Screen holders = open("Government", "Dismiss");
        assertEquals(List.of("Carol (Police)"), labels(holders));
        assertInstanceOf(ConfirmScreen.class, click(holders, "Carol (Police)"));
        assertEquals(List.of(C), offices.police());
    }

    @Test void otherConfirmedActionsAlsoConfirmFirst() {
        grantAdmin();
        citizens(ME, B, C);
        // open first election
        Screen open = open("Admin", "Open first election");
        assertInstanceOf(ConfirmScreen.class, open);
        assertEquals(ElectionPhase.NONE, elections.view().phase());
        yes(open);
        assertEquals(ElectionPhase.NOMINATIONS, elections.view().phase());
        assertFalse(button(open("Admin"), "Open first election").enabled());
        // withdraw
        assertTrue(elections.stand(ME, "me").ok());
        Screen withdraw = open("Elections", "Withdraw");
        assertInstanceOf(ConfirmScreen.class, withdraw);
        assertEquals(1, elections.view().candidates().size());
        yes(withdraw);
        assertEquals(0, elections.view().candidates().size());
        // flag alt: picker -> toggle -> confirm
        Screen picker = open("Admin", "Flag alt");
        assertEquals(List.of("Alice", "Bob", "Carol"), labels(picker));
        Screen toggle = click(picker, "Bob");
        ToggleField t = assertInstanceOf(ToggleField.class, ((InputScreen) toggle).fields().get(0));
        assertFalse(t.initial());
        Screen altConfirm = submit(toggle, List.of(true));
        assertInstanceOf(ConfirmScreen.class, altConfirm);
        assertFalse(citizenship.isAlt(B));
        yes(altConfirm);
        assertTrue(citizenship.isAlt(B));
        assertEquals(List.of("Alice", "Bob (alt)", "Carol"), labels(open("Admin", "Flag alt")));
        // pause / resume
        Screen pauseConfirm = open("Admin", "Pause");
        assertInstanceOf(ConfirmScreen.class, pauseConfirm);
        assertFalse(pause.paused());
        yes(pauseConfirm);
        assertTrue(pause.paused());
        Screen resumeConfirm = open("Admin", "Resume");
        assertInstanceOf(ConfirmScreen.class, resumeConfirm);
        assertTrue(pause.paused());
        yes(resumeConfirm);
        assertFalse(pause.paused());
    }

    @Test void recallPetitionStartAndSignConfirmFirst() {
        citizens(ME, B, C, D);
        makeLeader(D);
        // A TERM row is needed for petitions: run a one-candidate confirmation that everyone approves.
        assertTrue(elections.openFirst(D).ok());
        assertTrue(elections.stand(D, "again").ok());
        clock.advance(settings.nominations());
        elections.processDue();
        for (UUID u : List.of(ME, B, C)) {
            assertTrue(elections.vote(u, ElectionService.YES).ok());
        }
        clock.advance(settings.voting());
        elections.processDue();
        assertEquals(ElectionPhase.TERM, elections.view().phase());

        Screen elec = open("Elections");
        assertEquals(List.of("Status", "Stand", "Withdraw", "Vote", "Results", "Sign recall petition",
            "Start recall petition"), labels(elec));
        assertFalse(button(elec, "Sign recall petition").enabled());
        Screen start = click(elec, "Start recall petition");
        assertInstanceOf(ConfirmScreen.class, start);
        assertFalse(elections.petition().open());
        yes(start);
        assertTrue(elections.petition().open());
        assertEquals(List.of(ME), elections.petition().signers());

        assertFalse(button(open("Elections"), "Start recall petition").enabled());
        assertFalse(button(open("Elections"), "Sign recall petition").enabled(), "already signed");
    }

    @Test void inboxOpeningMarksRead() {
        notifier.tell(ME, "office.appointed", "police");
        notifier.tell(ME, "office.appointed-announce", B.toString(), "judge");
        assertEquals(2, notifier.unread(ME).size());
        assertEquals("Inbox (2)", labels(main()).get(5));

        Screen inbox = click(main(), "Inbox (2)");
        String body = text(inbox);
        assertTrue(body.contains("You have been appointed to the office of police."), body);
        assertTrue(body.contains("Bob has been appointed judge."), body);
        assertFalse(body.contains(B.toString()), "UUIDs are shown as names");
        assertTrue(notifier.unread(ME).isEmpty());
        assertEquals("Inbox (0)", labels(main()).get(5));
        assertNotNull(((TextScreen) inbox).back());
    }

    // ---------------------------------------------------------------- extra coverage

    @Test void uuidArgumentsAreShownAsNames() {
        UUID stranger = UUID.fromString("abcdef12-0000-0000-0000-000000000009");
        String s = strip(ctx.plain("election.result-elected", "4", B.toString(),
            B + ": 2, " + stranger + ": 1"));
        assertEquals("Election #4: Bob elected. Totals: Bob: 2, abcdef12: 1.", s);
    }

    @Test void longEntriesAreSplitIntoPagesWithoutLosingText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; sb.length() < 700; i++) {
            sb.append(sb.isEmpty() ? "" : " ").append("word").append(i);
        }
        String longEntry = sb.toString();
        List<String> pages = ctx.pages(List.of("short one", longEntry, "after"), "empty");
        for (String page : pages) {
            assertTrue(page.length() <= dev.fosse.civics.core.law.LawBookPages.PAGE_CHARS, page.length() + ": " + page);
        }
        assertEquals("short one", pages.get(0), "the long entry starts on a page of its own");
        assertEquals("after", pages.get(pages.size() - 1));
        List<String> middle = pages.subList(1, pages.size() - 1);
        assertTrue(middle.size() >= 3);
        assertEquals(longEntry, String.join(" ", middle), "joined pages reproduce the entry");

        String unbroken = "x".repeat(500);
        List<String> hard = ctx.pages(List.of(unbroken), "empty");
        assertTrue(hard.stream().allMatch(p -> p.length() <= dev.fosse.civics.core.law.LawBookPages.PAGE_CHARS));
        assertEquals(unbroken, String.join("", hard), "an over-long word is hard-split");
    }

    @Test void longPetitionStatusFitsOnPages() {
        citizens(ME);
        for (int i = 0; i < 40; i++) {
            UUID u = new UUID(1, i);
            directory.seen(u, "Signer_with_long_name_" + i);
        }
        String signers = String.join(", ", java.util.stream.IntStream.range(0, 40)
            .mapToObj(i -> new UUID(1, i).toString()).toList());
        List<String> pages = ctx.pages(List.of(ctx.plain("screen.elections.status-petition", "40", "41", signers)),
            "");
        assertTrue(pages.size() > 1);
        assertTrue(pages.stream().allMatch(p -> p.length() <= dev.fosse.civics.core.law.LawBookPages.PAGE_CHARS));
        assertTrue(String.join(" ", pages).contains("Signer_with_long_name_39"), "the last signer is not cut off");
    }

    @Test void resultsRenderElectionAndRecallOutcomes() {
        Instant at = Instant.parse("2026-01-10T12:00:00Z");
        Map<String, Integer> cands = new LinkedHashMap<>();
        cands.put(B.toString(), 2);
        cands.put(C.toString(), 1);
        Map<String, Integer> yesNo = new LinkedHashMap<>();
        yesNo.put(ElectionService.YES, 3);
        yesNo.put(ElectionService.NO, 1);
        assertEquals("#1 (2026-01-10 12:00): Bob elected. Totals: Bob 2, Carol 1.",
            strip(ElectionScreens.resultLine(ctx, new Result(1, at, B.toString(), cands))));
        assertEquals("#2 (2026-01-10 12:00): nobody stood.",
            strip(ElectionScreens.resultLine(ctx, new Result(2, at, ElectionService.OUTCOME_NO_CANDIDATES, Map.of()))));
        assertEquals("#3 (2026-01-10 12:00): no votes were cast.",
            strip(ElectionScreens.resultLine(ctx, new Result(3, at, ElectionService.OUTCOME_NO_VOTES, Map.of()))));
        Map<String, Integer> rejected = new LinkedHashMap<>();
        rejected.put(ElectionService.YES, 1);
        rejected.put(ElectionService.NO, 3);
        assertEquals("#4 (2026-01-10 12:00): the only candidate was not confirmed. Totals: Yes 1, No 3.",
            strip(ElectionScreens.resultLine(ctx, new Result(4, at, ElectionService.OUTCOME_REJECTED, rejected))));
        assertEquals("Recall #5 (2026-01-10 12:00): the Leader was recalled. Totals: Yes 3, No 1.",
            strip(ElectionScreens.resultLine(ctx, new Result(5, at, ElectionService.OUTCOME_RECALLED, yesNo))));
        assertEquals("Recall #6 (2026-01-10 12:00): the Leader stays. Totals: Yes 3, No 1.",
            strip(ElectionScreens.resultLine(ctx, new Result(6, at, ElectionService.OUTCOME_NOT_RECALLED, yesNo))));
        assertEquals("Recall #7 (2026-01-10 12:00): cancelled without a result.",
            strip(ElectionScreens.resultLine(ctx, new Result(7, at, ElectionService.OUTCOME_RECALL_CANCELLED,
                Map.of()))));
    }

    @Test void resultsScreenListsClosedElections() {
        assertTrue(text(open("Elections", "Results")).contains("No results yet."));
        citizens(ME, B);
        elections.openFirst(B);
        clock.advance(settings.nominations());
        elections.processDue();
        String results = text(open("Elections", "Results"));
        assertTrue(results.contains("nobody stood"), results);
    }

    @Test void confirmationVoteOffersYesAndNo() {
        citizens(ME, B, C);
        elections.openFirst(C);
        elections.stand(B, "only me");
        clock.advance(settings.nominations());
        elections.processDue();
        Screen ballot = open("Elections", "Vote");
        assertEquals(List.of("Yes", "No"), labels(ballot));
        assertTrue(strip(((ListScreen) ballot).body()).contains("Bob"));
        yes(click(ballot, "No"));
        assertTrue(elections.hasVoted(ME));
    }

    @Test void citizenshipJoinAndLeave() {
        Screen cit = open("Citizenship");
        assertEquals(List.of("Become a citizen", "My status"), labels(cit));
        click(cit, "Become a citizen");
        assertTrue(citizenship.isCitizen(ME));
        assertTrue(chat().stream().anyMatch(m -> m.contains("You are now a citizen.")));
        Screen leave = open("Citizenship", "Leave citizenship");
        Screen back = no(leave);
        assertTrue(citizenship.isCitizen(ME));
        assertEquals(List.of("Leave citizenship", "My status"), labels(back));
        yes(open("Citizenship", "Leave citizenship"));
        assertFalse(citizenship.isCitizen(ME));
        assertTrue(text(open("Citizenship", "My status")).contains("You are not a citizen."));
    }

    @Test void lawBookListsLawsWithPendingMark() {
        citizens(ME);
        makeLeader(ME);
        assertTrue(laws.enact(ME, "No diving", "Do not dive in the pool.", 0, 0).ok());
        assertEquals(List.of("#1 No diving [pending]"), labels(open("Law book")));
        clock.advance(settings.lawNotice());
        Screen book = open("Law book");
        assertEquals(List.of("#1 No diving"), labels(book));
        String t = text(click(book, "#1 No diving"));
        assertTrue(t.contains("Do not dive in the pool."), t);
        assertTrue(laws.repeal(ME, 1).ok());
        assertEquals(List.of(), labels(open("Law book")));
    }

    @Test void publicRecordShowsEntriesWithNames() {
        citizens(ME, B);
        makeLeader(ME);
        laws.enact(ME, "No diving", "Text.", 0, 0);
        offices.appoint(ME, B, Office.JUDGE);
        assertEquals(List.of("Laws", "Election results", "Admin overrides"), labels(open("Public record")));
        assertTrue(text(open("Public record", "Laws")).contains("No diving"));
        assertTrue(text(open("Public record", "Admin overrides")).contains("No entries."));
        grantAdmin();
        yes(open("Admin", "Pause"));
        String admin = text(open("Public record", "Admin overrides"));
        assertTrue(admin.contains("Alice paused Civics."), admin);
    }

    @Test void confirmedGovernmentActionsTakeEffectAndReopen() {
        citizens(ME, B, C, D);
        makeLeader(ME);
        Screen after = yes(open("Government", "Appoint Police", "Bob"));
        assertEquals(List.of(B), offices.police());
        assertTrue(labels(after).contains("Appoint Police"), "re-opens Government");
        yes(open("Government", "Appoint Judge", "Carol"));
        assertEquals(Optional.of(C), offices.judge());
        assertFalse(button(open("Government"), "Appoint Judge").enabled());
        yes(open("Government", "Dismiss", "Bob (Police)"));
        assertEquals(List.of(), offices.police());
        laws.enact(ME, "Old law", "x", 0, 0);
        yes(open("Government", "Repeal law", "#1 Old law [pending]"));
        assertNotNull(laws.get(1).orElseThrow().repealedAt());
        assertFalse(button(open("Government"), "Repeal law").enabled());
        Screen afterResign = yes(open("Government", "Resign"));
        assertEquals(Optional.empty(), offices.leader());
        assertEquals(labels(main()), labels(afterResign), "resigning goes back to the main menu");
    }

    @Test void setLocationsUseTheBlockLookedAt() {
        grantAdmin();
        WorldMock world = server.addSimpleWorld("world");
        player.target = null;
        click(open("Admin"), "Set Town Hall");
        assertEquals(Optional.empty(), locations.get(Locations.Kind.TOWN_HALL));
        assertTrue(chat().stream().anyMatch(m -> m.contains("Look at a block")));

        Block block = world.getBlockAt(3, 64, -7);
        block.setType(Material.STONE);
        player.target = block;
        click(open("Admin"), "Set Town Hall");
        assertEquals(Optional.of(new BlockPos("world", 3, 64, -7)), locations.get(Locations.Kind.TOWN_HALL));

        click(open("Admin"), "Set law lectern");
        assertEquals(Optional.empty(), locations.get(Locations.Kind.LAW_LECTERN), "stone is not a lectern");
        block.setType(Material.LECTERN);
        click(open("Admin"), "Set law lectern");
        assertEquals(Optional.of(new BlockPos("world", 3, 64, -7)), locations.get(Locations.Kind.LAW_LECTERN));
    }

    // ---------------------------------------------------------------- economy (phase 2)

    Ledger ledger;
    DebtService debts;
    TaxService tax;
    BankService bank;
    final FakeInventory inventory = new FakeInventory();
    boolean nearBank = true;

    /** Rebuilds ctx with the money bundle, as when the economy module is enabled. */
    void economy() {
        ledger = new Ledger(db, clock);
        debts = new DebtService(db, clock, ledger, notifier);
        tax = new TaxService(db, clock, () -> settings, offices, notifier);
        bank = new BankService(db, clock, () -> settings, ledger, debts, tax, notifier);
        Money money = new Money(ledger, debts, new PaymentService(ledger, debts, directory, notifier, () -> settings), bank, tax,
            new GrantService(ledger, debts, offices, directory, () -> settings, notifier),
            new AdminMoney(ledger, debts, notifier), new PublicLedger(db, directory), p -> nearBank,
            p -> inventory, new BankBlocks(db, () -> settings));
        ctx = new Ctx(ctx.settings(), ctx.clock(), citizenship, offices, elections, laws, pause, locations, directory,
            notifier, ctx.messages(), ctx.menus(), ctx.reload(), money);
    }

    void fund(UUID who, long amount) {
        ledger.mint(Ledger.account(who), amount, MoneyType.ADMIN_MINT, B, "test");
    }

    long bal(UUID who) {
        return ledger.balance(Ledger.account(who));
    }

    void setFeeBp(int bp) {
        db.run(c -> {
            try (var ps = c.prepareStatement("UPDATE tax_rates SET fee_bp = ? WHERE effective_period = 0")) {
                ps.setInt(1, bp);
                ps.executeUpdate();
            }
        });
    }

    static NumberField numberField(Screen s, int i) {
        assertInstanceOf(InputScreen.class, s);
        return (NumberField) ((InputScreen) s).fields().get(i);
    }

    static String body(Screen s) {
        return switch (s) {
            case ConfirmScreen c -> strip(c.body());
            case ListScreen l -> strip(l.body());
            default -> throw new AssertionError("no body: " + s);
        };
    }

    @Test void mainMenuOrderWithEconomy() {
        economy();
        assertEquals(List.of("Citizenship", "Elections", "Law book", "Bank & money", "Government", "Public record",
            "Inbox (0)", "Admin"), labels(main()));
        assertEquals(List.of("Balance", "Deposit", "Withdraw", "Pay", "My debt"), labels(open("Bank & money")));
    }

    @Test void mainMenuWithoutEconomyModuleIsPhase1Order() {
        assertNull(ctx.money());
        assertEquals(List.of("Citizenship", "Elections", "Law book", "Government", "Public record", "Inbox (0)",
            "Admin"), labels(main()));
        assertEquals(List.of("Laws", "Election results", "Admin overrides"), labels(open("Public record")));
        grantAdmin();
        assertFalse(labels(open("Admin")).contains("Adjust balance"));
        citizens(ME);
        makeLeader(ME);
        assertFalse(labels(open("Government")).contains("Taxes"));
    }

    @Test void depositDisabledAwayFromBankWithReason() {
        economy();
        nearBank = false;
        Screen bankScreen = open("Bank & money");
        for (String label : List.of("Deposit", "Withdraw")) {
            Button b = button(bankScreen, label);
            assertFalse(b.enabled(), label);
            assertTrue(strip(b.disabledReason()).toLowerCase().contains("bank"), b.disabledReason());
        }
        fund(ME, 5);
        for (String label : List.of("Balance", "Pay", "My debt")) {
            assertTrue(button(open("Bank & money"), label).enabled(), label + " works anywhere");
        }
        nearBank = true;
        assertTrue(button(open("Bank & money"), "Deposit").enabled());
    }

    @Test void walkingAwayBeforeConfirmRefusesTheDeposit() {
        economy();
        inventory.set(10);
        Screen confirm = submit(open("Bank & money", "Deposit"), List.of(4));
        nearBank = false;
        chat();
        yes(confirm);
        assertEquals(0, bal(ME));
        assertEquals(10, inventory.plainDiamonds());
        assertTrue(chat().stream().anyMatch(m -> m.contains("Go to a bank")));
    }

    @Test void pendingRecoveryDisablesEveryBankButton() {
        economy();
        inventory.set(10);
        inventory.failAfter(3); // the process "dies" removing the diamonds: the row stays PENDING
        assertThrows(FakeInventory.SimulatedCrash.class, () -> bank.deposit(ME, inventory, 2));
        inventory.crash();
        assertTrue(bank.hasPending(ME));
        Screen bankScreen = open("Bank & money");
        for (Button b : ((ListScreen) bankScreen).buttons()) {
            assertFalse(b.enabled(), b.label());
            assertTrue(strip(b.disabledReason()).contains("next log"), b.disabledReason());
        }
    }

    @Test void depositFlowConfirmsThenDeposits() {
        economy();
        inventory.set(10);
        Screen amount = open("Bank & money", "Deposit");
        NumberField f = numberField(amount, 0);
        assertEquals(1, f.min());
        assertEquals(10, f.max(), "at most the diamonds held");
        assertTrue(f.all());
        Screen confirm = submit(amount, List.of(4));
        assertInstanceOf(ConfirmScreen.class, confirm);
        assertTrue(body(confirm).contains("4 diamonds") && body(confirm).contains("40 Credits"), body(confirm));
        assertEquals(0, bal(ME), "nothing before Confirm");
        Screen after = yes(confirm);
        assertEquals(40, bal(ME));
        assertEquals(6, inventory.plainDiamonds());
        assertEquals(labels(open("Bank & money")), labels(after), "re-opens the bank");
    }

    @Test void depositWithoutDiamondsSaysSo() {
        economy();
        inventory.set(0);
        Screen s = open("Bank & money", "Deposit");
        assertInstanceOf(ListScreen.class, s, "back on the bank screen");
        assertTrue(chat().stream().anyMatch(m -> m.contains("plain diamonds")));
    }

    @Test void withdrawConfirmShowsFeeAndTotal() {
        economy();
        setFeeBp(1000);
        fund(ME, 100);
        inventory.set(0);
        Screen amount = open("Bank & money", "Withdraw");
        assertEquals(9, numberField(amount, 0).max(), "9 x 10 + 9 fee = 99 <= 100; 10 would cost 110");
        Screen confirm = submit(amount, List.of(5));
        String b = body(confirm);
        assertTrue(b.contains("5 diamonds") && b.contains("50 Credits") && b.contains("fee of 5 Credits")
            && b.contains("55 Credits"), b);
        yes(confirm);
        assertEquals(45, bal(ME));
        assertEquals(5, inventory.plainDiamonds());
        assertEquals(5, ledger.balance(Ledger.TREASURY));
    }

    @Test void inventoryChangedBeforeConfirmIsRefused() {                 // Review Focus 3
        economy();
        inventory.set(10);
        Screen confirm = submit(open("Bank & money", "Deposit"), List.of(5));
        inventory.set(2); // diamonds moved away while the Confirm was open
        chat();
        yes(confirm);
        assertEquals(0, bal(ME));
        assertEquals(2, inventory.plainDiamonds());
        assertTrue(chat().stream().anyMatch(m -> m.contains("You do not hold that many plain diamonds")));

        fund(ME, 100);
        Screen withdraw = submit(open("Bank & money", "Withdraw"), List.of(3));
        inventory.capacity(3); // inventory filled meanwhile: 2 held, room for 1
        chat();
        yes(withdraw);
        assertEquals(100, bal(ME));
        assertEquals(2, inventory.plainDiamonds());
        assertTrue(chat().stream().anyMatch(m -> m.contains("no room")));
    }

    @Test void bankFailureAfterSettlingShowsANeutralMessage() {
        economy();
        inventory.set(10);
        Screen confirm = submit(open("Bank & money", "Deposit"), List.of(3));
        inventory.failOnce(3); // removeDiamonds throws in-process; the bank settles it and rethrows
        chat();
        List<LogRecord> logged = new ArrayList<>();
        Handler capture = new Handler() {
            @Override public void publish(LogRecord r) { logged.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        Logger log = server.getLogger();
        boolean parents = log.getUseParentHandlers();
        Handler[] others = log.getHandlers();
        for (Handler h : others) {
            log.removeHandler(h);
        }
        log.setUseParentHandlers(false);
        log.addHandler(capture);
        try {
            yes(confirm);
        } finally {
            log.removeHandler(capture);
            for (Handler h : others) {
                log.addHandler(h);
            }
            log.setUseParentHandlers(parents);
        }
        List<String> lines = chat();
        assertTrue(lines.stream().anyMatch(m -> m.contains("Check your balance")), lines.toString());
        assertTrue(lines.stream().noneMatch(m -> m.contains("deposited")), lines.toString());
        assertTrue(ledger.audit().ok());
        assertEquals(1, logged.size());
        assertEquals(Level.WARNING, logged.get(0).getLevel());
        assertInstanceOf(IllegalStateException.class, logged.get(0).getThrown(), "the failure is logged, not lost");
    }

    @Test void withdrawFeeChangedBeforeConfirmIsQuotedAgain() {      // E§4.4
        economy();
        setFeeBp(1000);
        fund(ME, 100);
        Screen confirm = submit(open("Bank & money", "Withdraw"), List.of(5));
        assertTrue(body(confirm).contains("fee of 5 Credits"), body(confirm));
        setFeeBp(500); // the fee changes while the Confirm is open
        chat();
        Screen again = yes(confirm);
        assertEquals(100, bal(ME), "nothing withdrawn at a fee the player was not shown");
        assertEquals(0, inventory.plainDiamonds());
        assertTrue(chat().stream().anyMatch(m -> m.contains("fee or rate changed")));
        assertInstanceOf(ConfirmScreen.class, again);
        assertTrue(body(again).contains("fee of 2 Credits") && body(again).contains("52 Credits"), body(again));
        yes(again);
        assertEquals(48, bal(ME));
        assertEquals(5, inventory.plainDiamonds());
    }

    @Test void payAndRepayConfirmsAreRefusedWhileABankActionIsPending() {
        economy();
        fund(ME, 50);
        debts.add(ME, "TAX_FLAT", "p0", 30);
        Screen pay = submit(click(open("Bank & money", "Pay"), "Bob"), List.of(10));
        Screen repay = submit(click(open("Bank & money", "My debt"), "Repay"), List.of(10));
        inventory.set(10);
        inventory.failAfter(3);
        assertThrows(FakeInventory.SimulatedCrash.class, () -> bank.deposit(ME, inventory, 2));
        inventory.crash();
        chat();
        yes(pay);
        yes(repay);
        assertEquals(50, bal(ME));
        assertEquals(0, bal(B));
        assertEquals(30, debts.owed(ME));
        assertEquals(2, chat().stream().filter(m -> m.contains("next log")).count());
    }

    @Test void balanceIsPrivateAndShownOnlyToTheOwner() {
        economy();
        fund(ME, 42);
        fund(B, 999);
        Screen bankScreen = open("Bank & money");
        assertTrue(body(bankScreen).contains("42 Credits"), body(bankScreen));
        chat();
        click(bankScreen, "Balance");
        List<String> lines = chat();
        assertTrue(lines.stream().anyMatch(m -> m.contains("42 Credits")), lines.toString());
        assertTrue(lines.stream().noneMatch(m -> m.contains("999")));
    }

    @Test void payFlowPicksPlayerThenAmountThenConfirms() {
        economy();
        fund(ME, 30);
        Screen picker = open("Bank & money", "Pay");
        assertEquals(List.of("Bob", "Carol", "Dave"), labels(picker).stream().sorted().toList(), "never yourself");
        Screen amount = click(picker, "Bob");
        assertEquals(30, numberField(amount, 0).max());
        Screen confirm = submit(amount, List.of(12));
        assertTrue(body(confirm).contains("Bob") && body(confirm).contains("12 Credits"), body(confirm));
        assertEquals(30, bal(ME));
        yes(confirm);
        assertEquals(18, bal(ME));
        assertEquals(12, bal(B));
    }

    @Test void payWithEmptyBalanceIsDisabled() {
        economy();
        Button pay = button(open("Bank & money"), "Pay");
        assertFalse(pay.enabled());
        assertNotNull(pay.disabledReason());
    }

    @Test void repayFlowFromMyDebt() {
        economy();
        debts.add(ME, "TAX_FLAT", "p0", 30);
        fund(ME, 10);
        Screen myDebt = open("Bank & money", "My debt");
        assertTrue(body(myDebt).contains("30 Credits"), body(myDebt));
        Screen amount = click(myDebt, "Repay");
        assertEquals(10, numberField(amount, 0).max(), "at most the balance and the debt");
        Screen confirm = submit(amount, List.of(10));
        assertEquals(30, debts.owed(ME));
        yes(confirm);
        assertEquals(20, debts.owed(ME));
        assertEquals(0, bal(ME));
        assertFalse(button(open("Bank & money", "My debt"), "Repay").enabled(), "no money left to repay with");
    }

    @Test void taxScreenFieldsAreCappedByCharter() {
        economy();
        citizens(ME);
        makeLeader(ME);
        Screen gov = open("Government");
        assertEquals(List.of("Appoint Police", "Appoint Judge", "Dismiss", "Enact law", "Repeal law", "Resign",
            "Taxes", "Salaries", "Grant", "Debtors"), labels(gov));
        Screen taxes = click(gov, "Taxes");
        Settings.Economy e = settings.economy();
        assertEquals(e.maxFlatTax(), numberField(taxes, 0).max());
        assertEquals(e.maxWealthBp(), numberField(taxes, 1).max());
        assertEquals(e.maxBankFeeBp(), numberField(taxes, 2).max());
        Screen confirm = submit(taxes, List.of(15, 250, 100));
        assertTrue(body(confirm).contains("2.50%") && body(confirm).contains("1.00%"), body(confirm));
        assertTrue(tax.pending().isEmpty(), "nothing before Confirm");
        yes(confirm);
        assertEquals(15, tax.pending().orElseThrow().rates().flat());
        assertEquals(250, tax.pending().orElseThrow().rates().wealthBp());
        assertEquals(100, tax.pending().orElseThrow().rates().feeBp());

        Screen salaries = click(open("Government"), "Salaries");
        for (int i = 0; i < 3; i++) {
            assertEquals(e.maxSalary(), numberField(salaries, i).max());
        }
        assertEquals(15, numberField(click(open("Government"), "Taxes"), 0).initial(), "starts from pending");
        yes(submit(salaries, List.of(40, 30, 20)));
        TaxService.Pending pending = tax.pending().orElseThrow();
        assertEquals(15, pending.rates().flat(), "the salary change keeps the pending taxes");
        assertEquals(40, pending.rates().salaryLeader());
        assertEquals(30, pending.rates().salaryJudge());
        assertEquals(20, pending.rates().salaryPolice());
    }

    @Test void grantFlowPaysFromTheTreasury() {
        economy();
        citizens(ME);
        makeLeader(ME);
        assertFalse(button(open("Government"), "Grant").enabled(), "empty treasury");
        ledger.mint(Ledger.TREASURY, 100, MoneyType.ADMIN_MINT, B, "test");
        Screen picker = open("Government", "Grant");
        assertFalse(labels(picker).contains("Alice"), "no self-grant by default");
        Screen input = click(picker, "Carol");
        assertEquals(100, numberField(input, 0).max());
        assertInstanceOf(TextField.class, ((InputScreen) input).fields().get(1));
        Screen confirm = submit(input, List.of(25, "Road repairs"));
        assertTrue(body(confirm).contains("Carol") && body(confirm).contains("Road repairs"), body(confirm));
        yes(confirm);
        assertEquals(25, bal(C));
        assertEquals(75, ledger.balance(Ledger.TREASURY));
    }

    @Test void debtorsVisibleOnlyToPoliceAndLeader() {
        economy();
        citizens(ME, B, C);
        debts.add(C, "TAX_FLAT", "p0", 7);
        assertFalse(button(main(), "Government").enabled(), "a plain citizen cannot open Government");
        makeLeader(B);
        assertTrue(offices.appoint(B, ME, Office.POLICE).ok());
        Screen gov = open("Government");
        assertTrue(button(gov, "Debtors").enabled());
        assertFalse(button(gov, "Taxes").enabled());
        String list = text(click(gov, "Debtors"));
        assertTrue(list.contains("Carol") && list.contains("7 Credits"), list);
        assertFalse(list.contains(C.toString()), "names, never UUIDs");
    }

    @Test void publicRecordShowsTreasuryAndLedger() {
        economy();
        citizens(ME);
        makeLeader(ME);
        ledger.mint(Ledger.TREASURY, 80, MoneyType.ADMIN_MINT, B, "seed");
        assertTrue(tax.set(ME, new TaxRates(5, 100, 200, 0, 0, 0)).ok());
        Screen record = open("Public record");
        assertEquals(List.of("Laws", "Election results", "Admin overrides", "Treasury", "Treasury ledger"),
            labels(record));
        String treasury = text(click(record, "Treasury"));
        assertTrue(treasury.contains("80 Credits"), treasury);
        assertTrue(treasury.contains("1.00%") && treasury.contains("2.00%"), "pending rates shown: " + treasury);
        assertTrue(new GrantService(ledger, debts, offices, directory, () -> settings, notifier)
            .grant(ME, C, 30, "Bridge").ok());
        String lines = text(click(open("Public record"), "Treasury ledger"));
        assertTrue(lines.contains("Carol") && lines.contains("Bridge") && lines.contains("30"), lines);
    }

    @Test void adminSetsAndUnsetsTheBankLookedAt() {
        economy();
        grantAdmin();
        WorldMock world = server.addSimpleWorld("world");
        Block block = world.getBlockAt(1, 64, 1);
        block.setType(Material.GOLD_BLOCK);
        player.target = null;
        Screen banks = click(open("Admin"), "Set / unset bank");
        assertEquals(List.of("Set bank", "Unset bank"), labels(banks));
        click(banks, "Set bank");
        assertTrue(chat().stream().anyMatch(m -> m.contains("Look at a block")));
        player.target = block;
        click(open("Admin", "Set / unset bank"), "Set bank");
        assertTrue(ctx.money().banks().isBank(block));
        assertTrue(chat().stream().anyMatch(m -> m.contains("is now a bank")));
        click(open("Admin", "Set / unset bank"), "Set bank");
        assertTrue(chat().stream().anyMatch(m -> m.contains("already a bank")));
        click(open("Admin", "Set / unset bank"), "Unset bank");
        assertFalse(ctx.money().banks().isBank(block));
        assertTrue(chat().stream().anyMatch(m -> m.contains("no longer a bank")));
    }

    @Test void adminAdjustBalanceConfirmsFirst() {
        economy();
        grantAdmin();
        Screen admin = open("Admin");
        assertTrue(labels(admin).containsAll(List.of("Set / unset bank", "Adjust balance", "Disputed bank actions")),
            labels(admin).toString());
        Screen targets = click(admin, "Adjust balance");
        assertEquals("Treasury", labels(targets).get(0));
        Screen input = click(targets, "Bob");
        Screen confirm = submit(input, List.of(0, 25, "Refund"));
        assertTrue(body(confirm).contains("Bob") && body(confirm).contains("25"), body(confirm));
        assertEquals(0, bal(B));
        yes(confirm);
        assertEquals(25, bal(B));
        yes(submit(click(click(open("Admin"), "Adjust balance"), "Bob"), List.of(1, 5, "Oops")));
        assertEquals(20, bal(B));
    }

    @Test void adminSettlesDisputedBankActions() {
        economy();
        grantAdmin();
        assertFalse(button(open("Admin"), "Disputed bank actions").enabled(), "none disputed");
        inventory.set(10);
        inventory.failAfter(3);
        assertThrows(FakeInventory.SimulatedCrash.class, () -> bank.deposit(ME, inventory, 2));
        inventory.crash();
        inventory.set(4); // neither before (10) nor after (8)
        bank.recover(ME, inventory);
        assertEquals(1, bank.disputed().size());
        Screen list = open("Admin", "Disputed bank actions");
        assertEquals(1, labels(list).size());
        assertTrue(labels(list).get(0).contains("Alice"), labels(list).toString());
        Screen choice = click(list, labels(list).get(0));
        assertEquals(List.of("Complete", "Void"), labels(choice));
        Screen confirm = click(choice, "Void");
        assertInstanceOf(ConfirmScreen.class, confirm);
        assertEquals(1, bank.disputed().size());
        yes(confirm);
        assertEquals(0, bank.disputed().size());
    }

    @Test void moneyScreenWithoutTheBundleGoesBackToTheMainMenu() {
        Screen s = BankScreens.screen(ctx, player);
        assertEquals(labels(main()), labels(s));
        // Builders that commands open directly are guarded too.
        citizens(ME);
        makeLeader(ME);
        grantAdmin();
        for (Screen direct : List.of(BankScreens.payPicker(ctx, player), BankScreens.debtScreen(ctx, player),
                BankScreens.depositConfirm(ctx, player, 1), BankScreens.withdrawConfirm(ctx, player, 1),
                TreasuryScreens.taxInput(ctx, player), TreasuryScreens.salaryInput(ctx, player),
                TreasuryScreens.grantPicker(ctx, player), AdminScreens.adjustTargets(ctx, player),
                AdminScreens.adjustInput(ctx, player, B.toString()), AdminScreens.disputedList(ctx, player))) {
            assertEquals(labels(main()), labels(direct));
        }
    }
}
