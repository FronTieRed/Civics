package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.law.Law;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.time.Durations;
import dev.fosse.civics.ui.Button;
import dev.fosse.civics.ui.Field;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.Screen.InputScreen;
import dev.fosse.civics.ui.Screen.ListScreen;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The Leader's screens: appoint, dismiss, enact, repeal, resign, and with the economy module taxes, salaries, grant
 * and debtors ({@link TreasuryScreens}; Police may open this screen for the debtors list). Every action ends in a
 * Confirm.
 */
public final class GovernmentScreens {
    /**
     * Charter caps (spec section 2: max fine 200, max sentence 60 active minutes). Phase 1 has no justice, so they
     * are not configurable yet; they only bound the pickers.
     */
    static final int MAX_FINE = 200;
    static final int MAX_JAIL_MINUTES = 60;
    static final int FINE_STEP = 5;
    static final int JAIL_STEP = 5;

    private GovernmentScreens() {}

    public static ListScreen screen(Ctx ctx, Player p) {
        Settings s = ctx.settings().get();
        boolean leader = ctx.isLeader(p);
        String notLeader = ctx.plain("screen.reason.leader-only", s.leaderTitle());
        List<Button> b = new ArrayList<>();

        String police = ctx.plain("screen.gov.appoint-police");
        if (!leader) {
            b.add(Button.disabled(police, Material.IRON_SWORD, notLeader));
        } else if (ctx.offices().police().size() >= s.maxPolice()) {
            b.add(Button.disabled(police, Material.IRON_SWORD, ctx.plain("screen.reason.police-full")));
        } else {
            b.add(Button.of(police, Material.IRON_SWORD, () -> ctx.open(p, appointPicker(ctx, p, Office.POLICE))));
        }

        String judge = ctx.plain("screen.gov.appoint-judge");
        if (!leader) {
            b.add(Button.disabled(judge, Material.ANVIL, notLeader));
        } else if (ctx.offices().judge().isPresent()) {
            b.add(Button.disabled(judge, Material.ANVIL, ctx.plain("screen.reason.judge-taken")));
        } else {
            b.add(Button.of(judge, Material.ANVIL, () -> ctx.open(p, appointPicker(ctx, p, Office.JUDGE))));
        }

        String dismiss = ctx.plain("screen.gov.dismiss");
        if (!leader) {
            b.add(Button.disabled(dismiss, Material.SHEARS, notLeader));
        } else if (appointees(ctx).isEmpty()) {
            b.add(Button.disabled(dismiss, Material.SHEARS, ctx.plain("screen.reason.no-appointees")));
        } else {
            b.add(Button.of(dismiss, Material.SHEARS, () -> ctx.open(p, dismissPicker(ctx, p))));
        }

        String enact = ctx.plain("screen.gov.enact");
        b.add(leader ? Button.of(enact, Material.WRITABLE_BOOK, () -> ctx.open(p, enactInput(ctx, p)))
            : Button.disabled(enact, Material.WRITABLE_BOOK, notLeader));

        String repeal = ctx.plain("screen.gov.repeal");
        if (!leader) {
            b.add(Button.disabled(repeal, Material.FLINT_AND_STEEL, notLeader));
        } else if (LawScreens.current(ctx).isEmpty()) {
            b.add(Button.disabled(repeal, Material.FLINT_AND_STEEL, ctx.plain("screen.reason.no-laws")));
        } else {
            b.add(Button.of(repeal, Material.FLINT_AND_STEEL, () -> ctx.open(p, repealPicker(ctx, p))));
        }

        String resign = ctx.plain("screen.gov.resign");
        b.add(leader ? Button.of(resign, Material.IRON_DOOR, () -> ctx.open(p, resignConfirm(ctx, p)))
            : Button.disabled(resign, Material.IRON_DOOR, notLeader));

        if (ctx.economy()) {
            b.addAll(TreasuryScreens.governmentButtons(ctx, p));
        }

        return new ListScreen(ctx.plain("screen.gov.title"), ctx.plain("screen.gov.body", s.leaderTitle()), b,
            () -> MainMenu.open(ctx, p));
    }

    // ---------------------------------------------------------------- appoint and dismiss

    /** Eligible citizens (no alts) who hold no office; the Leader is never offered. */
    public static ListScreen appointPicker(Ctx ctx, Player p, Office office) {
        List<Button> b = new ArrayList<>();
        for (UUID u : ctx.citizenship().eligible()) {
            if (ctx.offices().officeOf(u).isPresent()) {
                continue;
            }
            b.add(Button.of(ctx.plain("screen.pick.player", u.toString()), Material.PLAYER_HEAD,
                () -> ctx.open(p, appointConfirm(ctx, p, u, office))));
        }
        String title = office == Office.POLICE ? ctx.plain("screen.gov.appoint-police")
            : ctx.plain("screen.gov.appoint-judge");
        String body = b.isEmpty() ? ctx.plain("screen.pick.nobody") : ctx.plain("screen.pick.body");
        return new ListScreen(title, body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen appointConfirm(Ctx ctx, Player p, UUID target, Office office) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.gov.appoint-title"),
            ctx.plain("screen.gov.appoint-confirm", target.toString(), ctx.officeName(office)),
            () -> ctx.act(p, () -> ctx.offices().appoint(me, target, office), () -> screen(ctx, p)),
            () -> ctx.open(p, appointPicker(ctx, p, office)));
    }

    private static List<Map.Entry<UUID, Office>> appointees(Ctx ctx) {
        return ctx.offices().holders().entrySet().stream().filter(e -> e.getValue() != Office.LEADER).toList();
    }

    public static ListScreen dismissPicker(Ctx ctx, Player p) {
        List<Button> b = new ArrayList<>();
        for (Map.Entry<UUID, Office> e : appointees(ctx)) {
            UUID u = e.getKey();
            b.add(Button.of(ctx.plain("screen.pick.holder", u.toString(), ctx.officeName(e.getValue())),
                Material.PLAYER_HEAD, () -> ctx.open(p, dismissConfirm(ctx, p, u, e.getValue()))));
        }
        String body = b.isEmpty() ? ctx.plain("screen.pick.nobody") : ctx.plain("screen.pick.body");
        return new ListScreen(ctx.plain("screen.gov.dismiss"), body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen dismissConfirm(Ctx ctx, Player p, UUID target, Office office) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.gov.dismiss"),
            ctx.plain("screen.gov.dismiss-confirm", target.toString(), ctx.officeName(office)),
            () -> ctx.act(p, () -> ctx.offices().dismiss(me, target), () -> screen(ctx, p)),
            () -> ctx.open(p, dismissPicker(ctx, p)));
    }

    // ---------------------------------------------------------------- laws

    /** Title, text, max fine, max jail: in that order. */
    public static InputScreen enactInput(Ctx ctx, Player p) {
        Settings s = ctx.settings().get();
        List<Field> fields = List.of(
            new Field.TextField(ctx.plain("screen.gov.law-title"), ctx.plain("screen.gov.law-title-hint"),
                s.lawTitleMax(), false),
            new Field.TextField(ctx.plain("screen.gov.law-text"), ctx.plain("screen.gov.law-text-hint"),
                s.lawTextMax(), true),
            new Field.NumberField(ctx.plain("screen.gov.law-fine"), 0, MAX_FINE, FINE_STEP, 0),
            new Field.NumberField(ctx.plain("screen.gov.law-jail"), 0, MAX_JAIL_MINUTES, JAIL_STEP, 0));
        return new InputScreen(ctx.plain("screen.gov.enact"), fields,
            v -> ctx.open(p, enactConfirm(ctx, p, (String) v.get(0), (String) v.get(1), (Integer) v.get(2),
                (Integer) v.get(3))),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen enactConfirm(Ctx ctx, Player p, String title, String text, int maxFine,
                                             int maxJail) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.gov.enact"),
            ctx.plain("screen.gov.enact-confirm", title, String.valueOf(maxFine), String.valueOf(maxJail),
                Durations.format(ctx.settings().get().lawNotice())),
            () -> ctx.act(p, () -> ctx.laws().enact(me, title, text, maxFine, maxJail), () -> screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }

    public static ListScreen repealPicker(Ctx ctx, Player p) {
        List<Button> b = new ArrayList<>();
        for (Law law : LawScreens.current(ctx)) {
            b.add(Button.of(LawScreens.label(ctx, law), Material.BOOK,
                () -> ctx.open(p, repealConfirm(ctx, p, law))));
        }
        String body = b.isEmpty() ? ctx.plain("screen.laws.empty") : ctx.plain("screen.gov.repeal-body");
        return new ListScreen(ctx.plain("screen.gov.repeal"), body, b, () -> ctx.open(p, screen(ctx, p)));
    }

    public static ConfirmScreen repealConfirm(Ctx ctx, Player p, Law law) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.gov.repeal"),
            ctx.plain("screen.gov.repeal-confirm", String.valueOf(law.number()), law.title()),
            () -> ctx.act(p, () -> ctx.laws().repeal(me, law.number()), () -> screen(ctx, p)),
            () -> ctx.open(p, repealPicker(ctx, p)));
    }

    // ---------------------------------------------------------------- resign

    public static ConfirmScreen resignConfirm(Ctx ctx, Player p) {
        UUID me = p.getUniqueId();
        return ctx.confirm(ctx.plain("screen.gov.resign"),
            ctx.plain("screen.gov.resign-confirm", ctx.settings().get().leaderTitle()),
            () -> ctx.act(p, () -> ctx.elections().resign(me), () -> MainMenu.screen(ctx, p)),
            () -> ctx.open(p, screen(ctx, p)));
    }
}
