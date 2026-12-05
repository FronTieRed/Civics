package dev.fosse.civics.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.fosse.civics.core.admin.Locations.Kind;
import dev.fosse.civics.core.bank.InventoryPort;
import dev.fosse.civics.core.bank.JournalEntry;
import dev.fosse.civics.core.election.ElectionPhase;
import dev.fosse.civics.core.election.ElectionService.PetitionView;
import dev.fosse.civics.core.election.ElectionView;
import dev.fosse.civics.core.law.Law;
import dev.fosse.civics.core.money.Ledger;
import dev.fosse.civics.core.notify.RecordType;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.ui.Screen.TextScreen;
import dev.fosse.civics.ui.UiText;
import dev.fosse.civics.ui.screens.AdminScreens;
import dev.fosse.civics.ui.screens.BankScreens;
import dev.fosse.civics.ui.screens.CitizenshipScreens;
import dev.fosse.civics.ui.screens.Ctx;
import dev.fosse.civics.ui.screens.ElectionScreens;
import dev.fosse.civics.ui.screens.GovernmentScreens;
import dev.fosse.civics.ui.screens.InboxScreens;
import dev.fosse.civics.ui.screens.LawScreens;
import dev.fosse.civics.ui.screens.MainMenu;
import dev.fosse.civics.ui.screens.Money;
import dev.fosse.civics.ui.screens.RecordScreens;
import dev.fosse.civics.ui.screens.TreasuryScreens;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The {@code /civics} command tree (alias {@code /civ}). Every subcommand opens the same screen or confirmation a
 * menu click would; a subcommand with a missing argument opens that action's picker, so Bedrock players (who get no
 * dynamic suggestions) reach everything through enums and menus. A command that finishes an irreversible action
 * still opens its Confirm. The console gets text for the read-only commands and "players only" for the rest.
 *
 * <p>The money commands (E§8, E§9) exist only while the economy module is on when the tree is built: with it off they
 * are not registered at all. Deposit and withdraw are refused away from a bank, as the menu greys them out.
 */
public final class CivicsCommand {
    public static final String ROOT = "civics";
    public static final String ALIAS = "civ";
    static final String PLAYER_ARG = "player";
    static final String NUMBER_ARG = "number";
    static final String AMOUNT_ARG = "amount";
    static final String DIAMONDS_ARG = "diamonds";
    static final String REASON_ARG = "reason";
    static final String ID_ARG = "id";
    static final String RATE_ARG = "rate";

    private final Ctx ctx;
    private final ArgumentType<PlayerSelectorArgumentResolver> playerArgument;

    private CivicsCommand(Ctx ctx, ArgumentType<PlayerSelectorArgumentResolver> playerArgument) {
        this.ctx = ctx;
        this.playerArgument = playerArgument;
    }

    /** The command tree with Paper's native player selector argument. */
    public static LiteralCommandNode<CommandSourceStack> build(Ctx ctx) {
        return build(ctx, ArgumentTypes.player());
    }

    /** Test seam: the real selector argument cannot be parsed without a running server. */
    static LiteralCommandNode<CommandSourceStack> build(Ctx ctx, ArgumentType<PlayerSelectorArgumentResolver> arg) {
        return new CivicsCommand(ctx, arg).tree();
    }

    /** Registers {@code /civics} and {@code /civ} when Paper fires the commands lifecycle event. */
    public static void register(Plugin plugin, Ctx ctx) {
        LiteralCommandNode<CommandSourceStack> node = build(ctx);
        String description = UiText.strip(ctx.plain("command.description"));
        plugin.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
            event -> event.registrar().register(node, description, List.of(ALIAS)));
    }

    // ---------------------------------------------------------------- the tree

    @FunctionalInterface
    private interface PlayerAction {
        void run(Player player, CommandContext<CommandSourceStack> c) throws CommandSyntaxException;
    }

    @FunctionalInterface
    private interface SenderAction {
        void run(CommandSender sender, CommandContext<CommandSourceStack> c) throws CommandSyntaxException;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lit(String name) {
        return Commands.literal(name);
    }

    private LiteralCommandNode<CommandSourceStack> tree() {
        LiteralArgumentBuilder<CommandSourceStack> root = lit(ROOT)
            .executes(players(p -> MainMenu.open(ctx, p)))
            .then(lit("help").executes(anyone((s, c) -> help(s))))
            .then(lit("status").executes(anyone((s, c) -> status(s))))
            .then(citizen())
            .then(election())
            .then(lit("laws").executes(anyone((s, c) -> laws(s))))
            .then(lit("law")
                .executes(anyone((s, c) -> {
                    if (s instanceof Player p) {
                        ctx.open(p, LawScreens.screen(ctx, p));
                    } else {
                        say(s, "command.law-usage");
                    }
                }))
                .then(Commands.argument(NUMBER_ARG, IntegerArgumentType.integer(1))
                    .executes(anyone((s, c) -> law(s, IntegerArgumentType.getInteger(c, NUMBER_ARG))))))
            .then(gov())
            .then(records())
            .then(lit("inbox").executes(players(p -> InboxScreens.open(ctx, p))))
            .then(admin());
        if (ctx.economy()) {
            money(root);
        }
        return root.build();
    }

    private LiteralArgumentBuilder<CommandSourceStack> citizen() {
        return lit("citizen")
            .executes(players(p -> ctx.open(p, CitizenshipScreens.screen(ctx, p))))
            .then(lit("join").executes(players(p -> ctx.act(p, () -> ctx.citizenship().join(p.getUniqueId()),
                () -> CitizenshipScreens.screen(ctx, p)))))
            .then(lit("leave").executes(players(p -> ctx.open(p, CitizenshipScreens.leaveConfirm(ctx, p)))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> election() {
        return lit("election")
            .executes(players(p -> ctx.open(p, ElectionScreens.screen(ctx, p))))
            .then(lit("status").executes(anyone((s, c) -> text(s, ElectionScreens.status(ctx, asPlayer(s))))))
            .then(lit("stand").executes(players(p -> ctx.open(p, ElectionScreens.standInput(ctx, p)))))
            .then(lit("withdraw").executes(players(p -> ctx.open(p, ElectionScreens.withdrawConfirm(ctx, p)))))
            .then(lit("vote").executes(players(this::vote)))
            .then(lit("results").executes(anyone((s, c) -> text(s, ElectionScreens.results(ctx, asPlayer(s))))))
            .then(lit("recall")
                .executes(players(p -> ctx.open(p, ElectionScreens.screen(ctx, p))))
                .then(lit("start").executes(players(p -> ctx.open(p, ElectionScreens.startConfirm(ctx, p)))))
                .then(lit("sign").executes(players(p -> ctx.open(p, ElectionScreens.signConfirm(ctx, p))))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> gov() {
        LiteralArgumentBuilder<CommandSourceStack> gov = lit("gov")
            .executes(players(p -> ctx.open(p, GovernmentScreens.screen(ctx, p))))
            .then(lit("appoint")
                .executes(players(p -> ctx.open(p, GovernmentScreens.screen(ctx, p))))
                .then(appoint("police", Office.POLICE))
                .then(appoint("judge", Office.JUDGE)))
            .then(lit("dismiss")
                .executes(players(leaderOnly(p -> ctx.open(p, GovernmentScreens.dismissPicker(ctx, p)))))
                .then(Commands.argument(PLAYER_ARG, playerArgument)
                    .executes(players(leaderOnly(this::dismiss)))))
            .then(lit("law")
                .executes(players(p -> ctx.open(p, GovernmentScreens.screen(ctx, p))))
                .then(lit("enact").executes(players(leaderOnly(
                    (p, c) -> ctx.open(p, GovernmentScreens.enactInput(ctx, p))))))
                .then(lit("repeal")
                    .executes(players(leaderOnly((p, c) -> ctx.open(p, GovernmentScreens.repealPicker(ctx, p)))))
                    .then(Commands.argument(NUMBER_ARG, IntegerArgumentType.integer(1))
                        .executes(players(leaderOnly(this::repeal))))))
            .then(lit("resign").executes(players(leaderOnly(
                (p, c) -> ctx.open(p, GovernmentScreens.resignConfirm(ctx, p))))));
        if (ctx.economy()) {
            govMoney(gov);
        }
        return gov;
    }

    // ---------------------------------------------------------------- money (E§8, E§9)

    /** Adds every money literal; called only while the economy module is on. */
    private void money(LiteralArgumentBuilder<CommandSourceStack> root) {
        root.then(lit("balance").executes(players(p ->
                ctx.tell(p, "screen.bank.balance-line", ctx.amount(balance(p.getUniqueId()))))))
            .then(lit("pay")
                .executes(players(p -> ctx.open(p, BankScreens.payPicker(ctx, p))))
                .then(Commands.argument(PLAYER_ARG, playerArgument)
                    .executes(players((p, c) -> {
                        UUID target = target(p, c);
                        if (target != null && payable(p, target)) {
                            BankScreens.payInput(ctx, p, target);
                        }
                    }))
                    .then(Commands.argument(AMOUNT_ARG, IntegerArgumentType.integer(1))
                        .executes(players(this::pay)))))
            .then(lit("deposit")
                .executes(players(p -> BankScreens.depositInput(ctx, p)))
                .then(Commands.argument(DIAMONDS_ARG, IntegerArgumentType.integer(1))
                    .executes(players((p, c) -> deposit(p, IntegerArgumentType.getInteger(c, DIAMONDS_ARG))))))
            .then(lit("withdraw")
                .executes(players(p -> BankScreens.withdrawInput(ctx, p)))
                .then(Commands.argument(DIAMONDS_ARG, IntegerArgumentType.integer(1))
                    .executes(players((p, c) -> withdraw(p, IntegerArgumentType.getInteger(c, DIAMONDS_ARG))))))
            .then(lit("debt").executes(players(p -> ctx.open(p, BankScreens.debtScreen(ctx, p)))))
            .then(lit("repay")
                .executes(players(p -> BankScreens.repayInput(ctx, p)))
                .then(Commands.argument(AMOUNT_ARG, IntegerArgumentType.integer(1))
                    .executes(players((p, c) -> repay(p, IntegerArgumentType.getInteger(c, AMOUNT_ARG))))))
            .then(lit("treasury").executes(anyone((s, c) -> text(s, TreasuryScreens.treasury(ctx, asPlayer(s))))))
            .then(lit("ledger").executes(anyone((s, c) -> text(s, TreasuryScreens.ledger(ctx, asPlayer(s))))))
            .then(lit("debtors").executes(players(p -> ctx.open(p, TreasuryScreens.debtors(ctx, p)))));
    }

    /** The Leader's money commands under {@code gov}: tax, salary, grant. */
    private void govMoney(LiteralArgumentBuilder<CommandSourceStack> gov) {
        gov.then(lit("tax").executes(players(leaderOnly(p -> ctx.open(p, TreasuryScreens.taxInput(ctx, p))))))
            .then(lit("salary").executes(players(leaderOnly(p -> ctx.open(p, TreasuryScreens.salaryInput(ctx, p))))))
            .then(lit("grant")
                .executes(players(leaderOnly(p -> ctx.open(p, TreasuryScreens.grantPicker(ctx, p)))))
                .then(Commands.argument(PLAYER_ARG, playerArgument)
                    .executes(players(leaderOnly((p, c) -> grant(p, c, 1))))
                    .then(Commands.argument(AMOUNT_ARG, IntegerArgumentType.integer(1))
                        .executes(players(leaderOnly((p, c) ->
                            grant(p, c, IntegerArgumentType.getInteger(c, AMOUNT_ARG))))))));
    }

    /** The admin money commands (E§8): bank blocks, balances, disputed bank actions, the exchange rate. */
    private void adminMoney(LiteralArgumentBuilder<CommandSourceStack> admin,
                            LiteralArgumentBuilder<CommandSourceStack> set) {
        set.then(lit("bank").executes(players(p -> AdminScreens.setBank(ctx, p, true))));
        admin.then(lit("unset")
                .executes(players(p -> ctx.open(p, AdminScreens.screen(ctx, p))))
                .then(lit("bank").executes(players(p -> AdminScreens.setBank(ctx, p, false)))))
            .then(lit("balance")
                .executes(players(p -> ctx.open(p, AdminScreens.adjustTargets(ctx, p))))
                .then(adjust(lit("treasury").executes(anyone((s, c) -> showBalance(s, Ledger.TREASURY))),
                    c -> Ledger.TREASURY))
                .then(adjust(Commands.argument(PLAYER_ARG, playerArgument).executes(anyone((s, c) -> {
                    UUID target = target(s, c);
                    if (target != null) {
                        showBalance(s, Ledger.account(target));
                    }
                })), c -> {
                    UUID target = target(c.getSource().getSender(), c);
                    return target == null ? null : Ledger.account(target);
                })))
            .then(lit("journal")
                .executes(players(p -> ctx.open(p, AdminScreens.disputedList(ctx, p))))
                .then(Commands.argument(ID_ARG, LongArgumentType.longArg(1))
                    .executes(players((p, c) -> disputed(p, c).ifPresent(e ->
                        ctx.open(p, AdminScreens.disputedChoice(ctx, p, e)))))
                    .then(lit("complete").executes(players((p, c) -> disputed(p, c).ifPresent(e ->
                        ctx.open(p, AdminScreens.resolveConfirm(ctx, p, e, true))))))
                    .then(lit("void").executes(players((p, c) -> disputed(p, c).ifPresent(e ->
                        ctx.open(p, AdminScreens.resolveConfirm(ctx, p, e, false))))))))
            .then(lit("rate")
                .executes(anyone((s, c) -> say(s, "admin.rate-usage", String.valueOf(ctx.money().bank().rate()))))
                .then(Commands.argument(RATE_ARG, LongArgumentType.longArg(1))
                    .executes(players((p, c) ->
                        ctx.open(p, AdminScreens.rateConfirm(ctx, p, LongArgumentType.getLong(c, RATE_ARG)))))));
    }

    @FunctionalInterface
    private interface AccountArg {
        String resolve(CommandContext<CommandSourceStack> c) throws CommandSyntaxException;
    }

    /** {@code <account> <±amount> [reason]}: without a reason the adjustment screen opens for the account. */
    private <T extends com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, T>> T adjust(T account,
                                                                                                    AccountArg which) {
        return account.then(Commands.argument(AMOUNT_ARG, LongArgumentType.longArg())
            .executes(players((p, c) -> {
                String acc = which.resolve(c);
                if (acc != null) {
                    ctx.open(p, AdminScreens.adjustInput(ctx, p, acc));
                }
            }))
            .then(Commands.argument(REASON_ARG, StringArgumentType.greedyString())
                .executes(players((p, c) -> {
                    String acc = which.resolve(c);
                    long delta = LongArgumentType.getLong(c, AMOUNT_ARG);
                    if (acc == null) {
                        return;
                    }
                    if (delta == 0) {
                        ctx.tell(p, "admin.bad-amount");
                        return;
                    }
                    ctx.open(p, AdminScreens.adjustConfirm(ctx, p, acc, delta,
                        StringArgumentType.getString(c, REASON_ARG)));
                }))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> appoint(String name, Office office) {
        return lit(name)
            .executes(players(leaderOnly((p, c) -> ctx.open(p, GovernmentScreens.appointPicker(ctx, p, office)))))
            .then(Commands.argument(PLAYER_ARG, playerArgument).executes(players(leaderOnly((p, c) -> {
                UUID target = target(p, c);
                if (target != null) {
                    ctx.open(p, GovernmentScreens.appointConfirm(ctx, p, target, office));
                }
            }))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> records() {
        return lit("records")
            .executes(anyone((s, c) -> {
                if (s instanceof Player p) {
                    ctx.open(p, RecordScreens.screen(ctx, p));
                } else {
                    say(s, "command.records-usage");
                }
            }))
            .then(record("laws", RecordType.LAW, "screen.record.laws"))
            .then(record("elections", RecordType.ELECTION, "screen.record.elections"))
            .then(record("admin", RecordType.ADMIN, "screen.record.admin"));
    }

    private LiteralArgumentBuilder<CommandSourceStack> record(String name, RecordType type, String titleKey) {
        return lit(name).executes(anyone((s, c) ->
            text(s, RecordScreens.text(ctx, asPlayer(s), type, ctx.plain(titleKey)))));
    }

    private LiteralArgumentBuilder<CommandSourceStack> admin() {
        LiteralArgumentBuilder<CommandSourceStack> set = lit("set")
            .executes(players(p -> ctx.open(p, AdminScreens.screen(ctx, p))))
            .then(lit("townhall").executes(players(p ->
                AdminScreens.setLocation(ctx, p, Kind.TOWN_HALL))))
            .then(lit("lectern").executes(players(p ->
                AdminScreens.setLocation(ctx, p, Kind.LAW_LECTERN))));
        LiteralArgumentBuilder<CommandSourceStack> admin = lit("admin")
            .requires(src -> src.getSender().hasPermission(Ctx.ADMIN_PERMISSION))
            .executes(players(p -> ctx.open(p, AdminScreens.screen(ctx, p))));
        if (ctx.economy()) {
            adminMoney(admin, set); // before set is added: a builder's children are copied when it is added
        }
        return admin
            .then(set)
            .then(lit("election")
                .executes(players(p -> ctx.open(p, AdminScreens.screen(ctx, p))))
                .then(lit("open").executes(players(this::openFirst))))
            .then(lit("alt")
                .executes(players(p -> ctx.open(p, AdminScreens.altPicker(ctx, p))))
                .then(Commands.argument(PLAYER_ARG, playerArgument)
                    .executes(players((p, c) -> {
                        UUID target = target(p, c);
                        if (target != null) {
                            ctx.open(p, AdminScreens.altInput(ctx, p, target));
                        }
                    }))
                    .then(lit("on").executes(players((p, c) -> alt(p, c, true))))
                    .then(lit("off").executes(players((p, c) -> alt(p, c, false))))))
            .then(lit("pause").executes(players(p -> {
                if (ctx.pause().paused()) {
                    ctx.tell(p, "admin.already-paused");
                } else {
                    ctx.open(p, AdminScreens.pauseConfirm(ctx, p));
                }
            })))
            .then(lit("resume").executes(players(p -> {
                if (ctx.pause().paused()) {
                    ctx.open(p, AdminScreens.pauseConfirm(ctx, p));
                } else {
                    ctx.tell(p, "admin.not-paused");
                }
            })))
            .then(lit("reload").executes(anyone((s, c) -> reload(s))));
    }

    // ---------------------------------------------------------------- executors

    /** A command that needs a player: the console is told so. */
    private Command<CommandSourceStack> players(PlayerAction action) {
        return c -> {
            if (c.getSource().getSender() instanceof Player p) {
                action.run(p, c);
            } else {
                say(c.getSource().getSender(), "command.players-only");
            }
            return Command.SINGLE_SUCCESS;
        };
    }

    private Command<CommandSourceStack> players(Consumer<Player> action) {
        return players((p, c) -> action.accept(p));
    }

    /** A read-only command: players and the console both get an answer. */
    private Command<CommandSourceStack> anyone(SenderAction action) {
        return c -> {
            action.run(c.getSource().getSender(), c);
            return Command.SINGLE_SUCCESS;
        };
    }

    /** Government commands are the Leader's; anyone else is told so (the menu shows the same reason). */
    private PlayerAction leaderOnly(Consumer<Player> action) {
        return leaderOnly((p, c) -> action.accept(p));
    }

    private PlayerAction leaderOnly(PlayerAction action) {
        return (p, c) -> {
            if (ctx.isLeader(p)) {
                action.run(p, c);
            } else {
                ctx.tell(p, "office.not-leader");
            }
        };
    }

    /** Exactly one online player, or a message and {@code null}. */
    private UUID target(CommandSender who, CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        List<Player> found = c.getArgument(PLAYER_ARG, PlayerSelectorArgumentResolver.class).resolve(c.getSource());
        if (found.size() != 1) {
            say(who, "command.one-player");
            return null;
        }
        return found.get(0).getUniqueId();
    }

    private static Player asPlayer(CommandSender sender) {
        return sender instanceof Player p ? p : null;
    }

    // ---------------------------------------------------------------- command bodies

    private void vote(Player p) {
        if (!ctx.elections().view().phase().isVoting()) {
            ctx.tell(p, "screen.reason.no-vote");
        } else if (ctx.elections().hasVoted(p.getUniqueId())) {
            ctx.tell(p, "screen.reason.already-voted");
        } else {
            ctx.open(p, ElectionScreens.ballot(ctx, p));
        }
    }

    private void dismiss(Player p, CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        UUID target = target(p, c);
        if (target == null) {
            return;
        }
        Optional<Office> office = ctx.offices().officeOf(target).filter(o -> o != Office.LEADER);
        if (office.isEmpty()) {
            ctx.tell(p, "office.dismiss-not-holder", target.toString());
            return;
        }
        ctx.open(p, GovernmentScreens.dismissConfirm(ctx, p, target, office.get()));
    }

    private void repeal(Player p, CommandContext<CommandSourceStack> c) {
        int number = IntegerArgumentType.getInteger(c, NUMBER_ARG);
        Optional<Law> law = ctx.laws().get(number).filter(l -> l.repealedAt() == null);
        if (law.isEmpty()) {
            ctx.tell(p, "law.unknown", String.valueOf(number));
            return;
        }
        ctx.open(p, GovernmentScreens.repealConfirm(ctx, p, law.get()));
    }

    private void openFirst(Player p) {
        if (ctx.elections().view().phase() != ElectionPhase.NONE) {
            ctx.tell(p, "election.already-started");
        } else {
            ctx.open(p, AdminScreens.openFirstConfirm(ctx, p));
        }
    }

    private void alt(Player p, CommandContext<CommandSourceStack> c, boolean on) throws CommandSyntaxException {
        UUID target = target(p, c);
        if (target != null) {
            ctx.open(p, AdminScreens.altConfirm(ctx, p, target, on));
        }
    }

    // ---------------------------------------------------------------- money command bodies

    private long balance(UUID player) {
        return ctx.money().ledger().balance(Ledger.account(player));
    }

    /** Not oneself, and some money to pay with; told otherwise. */
    private boolean payable(Player p, UUID target) {
        if (target.equals(p.getUniqueId())) {
            ctx.tell(p, "money.pay-self");
            return false;
        }
        if (balance(p.getUniqueId()) < 1) {
            ctx.tell(p, "money.insufficient");
            return false;
        }
        return true;
    }

    private void pay(Player p, CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        UUID target = target(p, c);
        if (target == null || !payable(p, target)) {
            return;
        }
        int amount = IntegerArgumentType.getInteger(c, AMOUNT_ARG);
        if (amount > balance(p.getUniqueId())) {
            ctx.tell(p, "money.insufficient");
            return;
        }
        ctx.open(p, BankScreens.payConfirm(ctx, p, target, amount));
    }

    /** At a bank, nothing pending, and the diamonds held; then the Confirm (which re-checks everything). */
    private void deposit(Player p, int diamonds) {
        if (!BankScreens.atBank(ctx, p)) {
            return;
        }
        if (ctx.money().inventory().apply(p).plainDiamonds() < diamonds) {
            ctx.tell(p, "bank.no-diamonds");
            return;
        }
        ctx.open(p, BankScreens.depositConfirm(ctx, p, diamonds));
    }

    /** At a bank, nothing pending, room in the inventory and money for units plus fee; then the Confirm. */
    private void withdraw(Player p, int diamonds) {
        if (!BankScreens.atBank(ctx, p)) {
            return;
        }
        Money m = ctx.money();
        InventoryPort inv = m.inventory().apply(p);
        if (inv.roomForDiamonds() < diamonds) {
            ctx.tell(p, "bank.inventory-full");
            return;
        }
        if (m.bank().quoteWithdraw(diamonds).total() > balance(p.getUniqueId())) {
            ctx.tell(p, "bank.insufficient");
            return;
        }
        ctx.open(p, BankScreens.withdrawConfirm(ctx, p, diamonds));
    }

    private void repay(Player p, int amount) {
        UUID me = p.getUniqueId();
        if (ctx.money().debts().owed(me) < 1) {
            ctx.tell(p, "money.no-debt");
        } else if (balance(me) < 1) {
            ctx.tell(p, "money.insufficient");
        } else {
            ctx.open(p, BankScreens.repayConfirm(ctx, p, amount));
        }
    }

    private void grant(Player p, CommandContext<CommandSourceStack> c, int amount) throws CommandSyntaxException {
        UUID target = target(p, c);
        if (target == null) {
            return;
        }
        if (target.equals(p.getUniqueId()) && !ctx.settings().get().economy().leaderSelfGrant()) {
            ctx.tell(p, "grant.self-forbidden");
            return;
        }
        TreasuryScreens.grantInput(ctx, p, target, amount);
    }

    /** Admins may read any balance (E§3); reading is not logged. */
    private void showBalance(CommandSender s, String account) {
        String name = Ledger.TREASURY.equals(account) ? ctx.plain("screen.admin.adjust-treasury") : account;
        say(s, "admin.balance-line", UiText.strip(name), ctx.amount(ctx.money().ledger().balance(account)));
    }

    /** The DISPUTED bank action of the id argument, or a message and empty. */
    private Optional<JournalEntry> disputed(Player p, CommandContext<CommandSourceStack> c) {
        long id = LongArgumentType.getLong(c, ID_ARG);
        Optional<JournalEntry> e = ctx.money().bank().disputed().stream().filter(j -> j.id() == id).findFirst();
        if (e.isEmpty()) {
            ctx.tell(p, "bank.not-disputed", String.valueOf(id));
        }
        return e;
    }

    private void reload(CommandSender s) {
        try {
            ctx.reload().run();
            say(s, "command.reloaded");
        } catch (RuntimeException e) {
            say(s, "command.reload-failed", String.valueOf(e.getMessage()));
        }
    }

    private void law(CommandSender s, int number) {
        Optional<Law> law = ctx.laws().get(number).filter(l -> l.repealedAt() == null);
        if (law.isEmpty()) {
            say(s, "law.unknown", String.valueOf(number));
            return;
        }
        if (s instanceof Player p) {
            ctx.open(p, LawScreens.text(ctx, p, law.get()));
        } else {
            text(s, LawScreens.text(ctx, null, law.get()));
        }
    }

    private void laws(CommandSender s) {
        if (s instanceof Player p) {
            ctx.open(p, LawScreens.screen(ctx, p));
            return;
        }
        List<Law> shown = LawScreens.current(ctx);
        if (shown.isEmpty()) {
            send(s, ctx.plain("screen.laws.empty"));
        }
        for (Law law : shown) {
            send(s, LawScreens.label(ctx, law));
        }
    }

    private void help(CommandSender s) {
        List<String> lines = new ArrayList<>(List.of(
            ctx.plain("command.help.header"), ctx.plain("command.help.menu"), ctx.plain("command.help.status"),
            ctx.plain("command.help.citizen"), ctx.plain("command.help.election"), ctx.plain("command.help.recall"),
            ctx.plain("command.help.laws"), ctx.plain("command.help.gov"), ctx.plain("command.help.records"),
            ctx.plain("command.help.inbox")));
        if (ctx.economy()) {
            lines.addAll(List.of(ctx.plain("command.help.money"), ctx.plain("command.help.treasury"),
                ctx.plain("command.help.gov-money")));
        }
        if (s.hasPermission(Ctx.ADMIN_PERMISSION)) {
            lines.add(ctx.plain("command.help.admin"));
        }
        lines.forEach(l -> send(s, l));
    }

    /** One short summary: citizen, office, the election phase with its deadline, unread inbox entries. */
    private void status(CommandSender s) {
        List<String> lines = new ArrayList<>();
        lines.add(ctx.plain("command.status.header"));
        ElectionView v = ctx.elections().view();
        if (s instanceof Player p) {
            UUID me = p.getUniqueId();
            lines.add(ctx.citizenship().isCitizen(me) ? ctx.plain("screen.status.citizen")
                : ctx.plain("screen.status.not-citizen"));
            ctx.offices().officeOf(me).ifPresentOrElse(
                o -> lines.add(ctx.plain("screen.status.office", ctx.officeName(o))),
                () -> lines.add(ctx.plain("screen.status.no-office")));
        }
        lines.add(ctx.plain("screen.elections.status-phase", ElectionScreens.phaseName(ctx, v.phase()),
            ctx.when(v.deadline())));
        ctx.offices().leader().ifPresent(l -> lines.add(
            ctx.plain("screen.elections.status-leader", ctx.settings().get().leaderTitle(), l.toString())));
        PetitionView pet = ctx.elections().petition();
        if (pet.open()) {
            lines.add(ctx.plain("screen.elections.status-petition", String.valueOf(pet.signers().size()),
                String.valueOf(pet.needed()), ""));
        }
        if (s instanceof Player p) {
            lines.add(ctx.plain("command.status.inbox", String.valueOf(ctx.notifier().unread(p.getUniqueId()).size())));
        }
        lines.forEach(l -> send(s, l));
    }

    // ---------------------------------------------------------------- output

    /** A message from messages_en.yml to a player (chat) or the console (legacy text). */
    private void say(CommandSender s, String key, String... args) {
        if (s instanceof Player p) {
            ctx.tell(p, key, args);
        } else {
            send(s, ctx.plain(key, args));
        }
    }

    private static void send(CommandSender s, String legacy) {
        s.sendMessage(UiText.legacy(legacy));
    }

    /** The console's view of a text screen: title, then every page. */
    private void text(CommandSender s, TextScreen screen) {
        if (s instanceof Player p) {
            ctx.open(p, screen);
            return;
        }
        send(s, screen.title());
        screen.pages().forEach(page -> send(s, page));
    }
}
