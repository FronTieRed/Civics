package dev.fosse.civics.ui.screens;

import static dev.fosse.civics.core.election.ElectionService.NO;
import static dev.fosse.civics.core.election.ElectionService.YES;

import dev.fosse.civics.core.election.ElectionPhase;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.election.ElectionService.PetitionView;
import dev.fosse.civics.core.election.ElectionService.Result;
import dev.fosse.civics.core.election.ElectionView;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * Status, standing, withdrawing, voting, results and recall petitions. Order follows spec section 5:
 * Status, Stand, Withdraw, Vote, Results, Sign recall petition, Start recall petition.
 */
public final class ElectionScreens {
    /** Closed elections shown on the Results page. */
    static final int RESULTS_SHOWN = 20;

    private ElectionScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        ElectionView v = ctx.elections().view();
        PetitionView pet = ctx.elections().petition();
        boolean citizen = ctx.citizenship().isCitizen(me);
        boolean candidate = v.candidates().stream().anyMatch(c -> c.uuid().equals(me));
        boolean nominations = v.phase() == ElectionPhase.NOMINATIONS;

        List<Button> b = new ArrayList<>();
        b.add(Button.of(ctx.plain("screen.elections.status"), Material.CLOCK, () -> ctx.open(p, status(ctx, p))));

        String stand = ctx.plain("screen.elections.stand");
        if (!nominations) {
            b.add(Button.disabled(stand, Material.OAK_SIGN, ctx.plain("screen.reason.not-nominations")));
        } else if (!citizen) {
            b.add(Button.disabled(stand, Material.OAK_SIGN, ctx.plain("screen.reason.not-citizen")));
        } else if (candidate) {
            b.add(Button.disabled(stand, Material.OAK_SIGN, ctx.plain("screen.reason.already-candidate")));
        } else {
            b.add(Button.of(stand, Material.OAK_SIGN, () -> ctx.open(p, standInput(ctx, p))));
        }

        String withdraw = ctx.plain("screen.elections.withdraw");
        if (!nominations) {
            b.add(Button.disabled(withdraw, Material.BARRIER, ctx.plain("screen.reason.not-nominations")));
        } else if (!candidate) {
            b.add(Button.disabled(withdraw, Material.BARRIER, ctx.plain("screen.reason.not-candidate")));
        } else {
            b.add(Button.of(withdraw, Material.BARRIER, () -> ctx.open(p, withdrawConfirm(ctx, p))));
        }

        String vote = ctx.plain("screen.elections.vote");
        if (!v.phase().isVoting()) {
            b.add(Button.disabled(vote, Material.WRITABLE_BOOK, ctx.plain("screen.reason.no-vote")));
        } else if (ctx.elections().hasVoted(me)) {
            b.add(Button.disabled(vote, Material.WRITABLE_BOOK, ctx.plain("screen.reason.already-voted")));
        } else {
            b.add(Button.of(vote, Material.WRITABLE_BOOK, () -> ctx.open(p, ballot(ctx, p))));
        }

        b.add(Button.of(ctx.plain("screen.elections.results"), Material.BOOK, () -> ctx.open(p, results(ctx, p))));

        String sign = ctx.plain("screen.elections.sign");
        if (!pet.open()) {
            b.add(Button.disabled(sign, Material.FEATHER, ctx.plain("screen.reason.no-petition")));
        } else if (pet.signers().contains(me)) {
            b.add(Button.disabled(sign, Material.FEATHER, ctx.plain("screen.reason.already-signed")));
        } else {
            b.add(Button.of(sign, Material.FEATHER, () -> ctx.open(p, signConfirm(ctx, p))));
        }

        String start = ctx.plain("screen.elections.start");
        if (v.phase() != ElectionPhase.TERM) {
            b.add(Button.disabled(start, Material.TNT, ctx.plain("screen.reason.not-term")));
        } else if (pet.open()) {
            b.add(Button.disabled(start, Material.TNT, ctx.plain("screen.reason.petition-open")));
        } else {
            b.add(Button.of(start, Material.TNT, () -> ctx.open(p, startConfirm(ctx, p))));
        }

        return new ListScreen(ctx.plain("screen.elections.title"),
            ctx.plain("screen.elections.body", phaseName(ctx, v.phase()), ctx.when(v.deadline())), b,
            () -> MainMenu.open(ctx, p));
    }

    // ---------------------------------------------------------------- status and results

    public static TextScreen status(Ctx ctx, Player p) {
        ElectionView v = ctx.elections().view();
        List<String> entries = new ArrayList<>();
        entries.add(ctx.plain("screen.elections.status-phase", phaseName(ctx, v.phase()), ctx.when(v.deadline())));
        ctx.offices().leader().ifPresent(l -> entries.add(
            ctx.plain("screen.elections.status-leader", ctx.settings().get().leaderTitle(), l.toString())));
        for (ElectionView.Candidate c : v.candidates()) {
            entries.add(ctx.plain("screen.elections.status-candidate", c.uuid().toString(), c.statement()));
        }
        if (v.phase().isVoting()) {
            entries.add(ctx.plain("screen.elections.status-votes", String.valueOf(v.votesCast()),
                String.valueOf(v.rollSize())));
        }
        PetitionView pet = ctx.elections().petition();
        if (pet.open()) {
            List<String> signers = pet.signers().stream().map(UUID::toString).toList();
            entries.add(ctx.plain("screen.elections.status-petition", String.valueOf(pet.signers().size()),
                String.valueOf(pet.needed()), String.join(", ", signers)));
        }
        return new TextScreen(ctx.plain("screen.elections.status"), ctx.pages(entries, ""),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static TextScreen results(Ctx ctx, Player p) {
        List<String> entries = ctx.elections().results(RESULTS_SHOWN).stream().map(r -> resultLine(ctx, r)).toList();
        return new TextScreen(ctx.plain("screen.elections.results"),
            ctx.pages(entries, ctx.plain("screen.results.none")), () -> ctx.open(p, screen(ctx, p)));
    }

    /** One closed election or recall vote; recall outcomes have their own wording (no candidate is stored). */
    public static String resultLine(Ctx ctx, Result r) {
        String id = String.valueOf(r.id());
        String when = ctx.when(r.closedAt());
        String totals = totals(ctx, r.totals());
        return switch (r.outcome()) {
            case ElectionService.OUTCOME_NO_CANDIDATES -> ctx.plain("screen.results.no-candidates", id, when);
            case ElectionService.OUTCOME_NO_VOTES -> ctx.plain("screen.results.no-votes", id, when);
            case ElectionService.OUTCOME_REJECTED -> ctx.plain("screen.results.rejected", id, when, totals);
            case ElectionService.OUTCOME_RECALLED -> ctx.plain("screen.results.recalled", id, when, totals);
            case ElectionService.OUTCOME_NOT_RECALLED -> ctx.plain("screen.results.not-recalled", id, when, totals);
            case ElectionService.OUTCOME_RECALL_CANCELLED -> ctx.plain("screen.results.recall-cancelled", id, when);
            default -> isUuid(r.outcome())
                ? ctx.plain("screen.results.elected", id, when, r.outcome(), totals)
                : ctx.plain("screen.results.other", id, when, r.outcome());
        };
    }

    private static String totals(Ctx ctx, Map<String, Integer> totals) {
        if (totals.isEmpty()) {
            return UiText.strip(ctx.plain("screen.results.no-totals"));
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, Integer> e : totals.entrySet()) {
            parts.add(UiText.strip(ctx.plain("screen.results.total", choiceName(ctx, e.getKey()),
                String.valueOf(e.getValue()))));
        }
        return String.join(", ", parts);
    }

    private static String choiceName(Ctx ctx, String choice) {
        return switch (choice) {
            case YES -> UiText.strip(ctx.plain("menu.yes"));
            case NO -> UiText.strip(ctx.plain("menu.no"));
            default -> choice;
        };
    }

    private static boolean isUuid(String s) {
        try {
            UUID.fromString(s);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static String phaseName(Ctx ctx, ElectionPhase phase) {
        return UiText.strip(switch (phase) {
            case NONE -> ctx.plain("screen.phase.none");
            case NOMINATIONS -> ctx.plain("screen.phase.nominations");
            case VOTING -> ctx.plain("screen.phase.voting");
            case VOTING_EXTENDED -> ctx.plain("screen.phase.voting-extended");
            case RUNOFF -> ctx.plain("screen.phase.runoff");
            case RECALL_VOTE -> ctx.plain("screen.phase.recall-vote");
            case IDLE_NO_CANDIDATES -> ctx.plain("screen.phase.idle");
            case TERM -> ctx.plain("screen.phase.term");
        });
    }

    // ---------------------------------------------------------------- stand and withdraw

    public static InputScreen standInput(Ctx ctx, Player p) {
        Field statement = new Field.TextField(ctx.plain("screen.stand.statement"),
            ctx.plain("screen.stand.statement-hint"), ctx.settings().get().statementMax(), false);
        return new InputScreen(ctx.plain("screen.stand.title"), List.of(statement),
            values -> ctx.open(p, standConfirm(ctx, p, (String) values.get(0))),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen standConfirm(Ctx ctx, Player p, String statement) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.stand.title"), ctx.plain("screen.stand.confirm", statement),
            () -> ctx.act(p, () -> ctx.elections().stand(me, statement), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen withdrawConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.elections.withdraw"), ctx.plain("screen.withdraw.confirm"),
            () -> ctx.act(p, () -> ctx.elections().withdraw(me), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }

    // ---------------------------------------------------------------- voting

    /** Candidate list, or Yes / No for a confirmation or recall vote. Every choice ends in a Confirm. */
    public static Screen ballot(Ctx ctx, Player p) {
        ElectionView v = ctx.elections().view();
        List<Button> b = new ArrayList<>();
        String body;
        if ((v.confirmation() || v.phase() == ElectionPhase.RECALL_VOTE) && !v.candidates().isEmpty()) {
            ElectionView.Candidate only = v.candidates().get(0);
            body = v.phase() == ElectionPhase.RECALL_VOTE
                ? ctx.plain("screen.vote.recall-body", only.uuid().toString(), ctx.settings().get().leaderTitle())
                : ctx.plain("screen.vote.confirmation-body", only.uuid().toString(), only.statement());
            String yes = ctx.plain("menu.yes");
            String no = ctx.plain("menu.no");
            b.add(Button.of(yes, Material.LIME_WOOL, () -> ctx.open(p, voteConfirm(ctx, p, YES, yes))));
            b.add(Button.of(no, Material.RED_WOOL, () -> ctx.open(p, voteConfirm(ctx, p, NO, no))));
        } else {
            List<String> lines = new ArrayList<>();
            for (ElectionView.Candidate c : v.candidates()) {
                String name = ctx.plain("screen.vote.candidate", c.uuid().toString());
                b.add(Button.of(name, Material.PLAYER_HEAD,
                    () -> ctx.open(p, voteConfirm(ctx, p, c.uuid().toString(), name))));
                lines.add(ctx.plain("screen.vote.candidate-line", c.uuid().toString(), c.statement()));
            }
            body = String.join("\n", lines);
        }
        return new ListScreen(ctx.plain("screen.vote.title"), body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen voteConfirm(Ctx ctx, Player p, String choice, String choiceLabel) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.vote.title"),
            ctx.plain("screen.vote.confirm", UiText.strip(choiceLabel)),
            () -> ctx.act(p, () -> ctx.elections().vote(me, choice), () -> screen(ctx, p)),
            () -> ctx.open(p, ballot(ctx, p)));
    }

    // ---------------------------------------------------------------- recall petitions

    public static ConfirmScreen signConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        PetitionView pet = ctx.elections().petition();
        String leader = ctx.offices().leader().map(UUID::toString).orElse("");
        return ctx.confirm(ctx.plain("screen.elections.sign"),
            ctx.plain("screen.petition.sign-confirm", leader, String.valueOf(pet.signers().size()),
                String.valueOf(pet.needed())),
            () -> ctx.act(p, () -> ctx.elections().signPetition(me), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen startConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        String leader = ctx.offices().leader().map(UUID::toString).orElse("");
        return ctx.confirm(ctx.plain("screen.elections.start"),
            ctx.plain("screen.petition.start-confirm", leader, String.valueOf(ctx.elections().petition().needed())),
            () -> ctx.act(p, () -> ctx.elections().startPetition(me), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }
}
