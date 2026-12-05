package dev.fosse.civics.ui.screens;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.admin.Locations;
import dev.fosse.civics.core.admin.PauseService;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.election.ElectionService;
import dev.fosse.civics.core.law.LawBookPages;
import dev.fosse.civics.core.law.LawService;
import dev.fosse.civics.core.notify.StoredNotifier;
import dev.fosse.civics.core.office.Office;
import dev.fosse.civics.core.office.OfficeService;
import dev.fosse.civics.core.player.PlayerDirectory;
import dev.fosse.civics.platform.Messages;
import dev.fosse.civics.ui.Menus;
import dev.fosse.civics.ui.Screen;
import dev.fosse.civics.ui.Screen.ConfirmScreen;
import dev.fosse.civics.ui.UiText;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import org.bukkit.entity.Player;

/**
 * Everything a screen needs: the services, the text and the menus. Every string a screen shows and every chat
 * line it sends goes through {@link #plain} / {@link #tell}, which replace each player UUID inside an argument
 * with that player's latest name (services pass players as UUID strings; spec 3.7).
 *
 * @param reload re-reads the configuration ({@code /civics admin reload}); a no-op in tests
 * @param money  the economy services; null while the economy module is disabled
 */
public record Ctx(Supplier<Settings> settings, Clock clock, CitizenshipService citizenship, OfficeService offices,
                  ElectionService elections, LawService laws, PauseService pause, Locations locations,
                  PlayerDirectory directory, StoredNotifier notifier, Messages messages, Menus menus,
                  Runnable reload, Money money) {

    public static final String ADMIN_PERMISSION = "civics.admin";
    /** Most pages a text screen gets (a written book holds 100). */
    static final int MAX_PAGES = LawBookPages.MAX_PAGES;

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    // ---------------------------------------------------------------- text

    /** Every UUID inside each argument replaced by the player's latest name. */
    public List<String> names(List<String> args) {
        return directory.names(args);
    }

    /** Legacy text for a screen (titles, labels, bodies, pages), names resolved. */
    public String plain(String key, String... args) {
        return plain(key, List.of(args));
    }

    public String plain(String key, List<String> args) {
        return messages.plain(key, names(args));
    }

    /** A chat line to the player, names resolved; section signs in arguments are dropped (Task 5 ruling). */
    public void tell(Player player, String key, String... args) {
        List<String> safe = names(List.of(args)).stream().map(a -> a.replace("§", "")).toList();
        player.sendMessage(messages.component(key, safe));
    }

    public void tell(Player player, Outcome outcome) {
        tell(player, outcome.key(), outcome.args().toArray(String[]::new));
    }

    /** A time in the configured display zone. */
    public String when(Instant at) {
        return at == null ? UiText.strip(this.plain("screen.no-time")) : WHEN.withZone(settings.get().displayZone()).format(at);
    }

    public String officeName(Office office) {
        return switch (office) {
            case LEADER -> settings.get().leaderTitle();
            case POLICE -> UiText.strip(this.plain("screen.office.police"));
            case JUDGE -> UiText.strip(this.plain("screen.office.judge"));
        };
    }

    /** An amount with the currency name: "1 Credit", "12 Credits". */
    public String amount(long units) {
        Settings.Economy e = settings.get().economy();
        return units + " " + (units == 1 ? e.currencySingular() : e.currencyPlural());
    }

    /** Basis points as a percentage with two decimals: 500 → "5.00%". */
    public static String percent(int bp) {
        return String.format(Locale.ROOT, "%d.%02d%%", bp / 100, bp % 100);
    }

    /** True when the economy module is on: the money bundle exists and the configuration still enables it. */
    public boolean economy() {
        return money != null && settings.get().economyEnabled();
    }

    // ---------------------------------------------------------------- flow

    public void open(Player player, Screen screen) {
        menus.open(player, screen);
    }

    /** Runs a service call, tells its outcome, then opens the next screen. */
    public void act(Player player, Supplier<Outcome> call, Supplier<? extends Screen> next) {
        tell(player, call.get());
        open(player, next.get());
    }

    /** A confirm screen with the default Yes / No words. */
    public ConfirmScreen confirm(String title, String body, Runnable yes, Runnable no) {
        return new ConfirmScreen(title, body, null, null, yes, no);
    }

    public boolean isLeader(Player player) {
        return offices.leader().filter(player.getUniqueId()::equals).isPresent();
    }

    public boolean isPolice(Player player) {
        return offices.police().contains(player.getUniqueId());
    }

    public static boolean isAdmin(Player player) {
        return player.hasPermission(ADMIN_PERMISSION);
    }

    /**
     * Packs entries (one or more lines each) into pages of at most {@link LawBookPages#PAGE_CHARS} characters. An
     * entry is never split across pages unless it is longer than a page on its own; then it gets pages of its own,
     * split at word boundaries by {@link LawBookPages#split}, so the Java book (which cuts off overflow) and the
     * Bedrock form show the same text. Never returns an empty list: {@code empty} is the only page then.
     */
    public List<String> pages(List<String> entries, String empty) {
        List<String> pages = new ArrayList<>();
        StringBuilder page = new StringBuilder();
        for (String e : entries) {
            if (e.length() > LawBookPages.PAGE_CHARS) {
                if (!page.isEmpty()) {
                    pages.add(page.toString());
                    page.setLength(0);
                }
                pages.addAll(LawBookPages.split(e));
                continue;
            }
            if (!page.isEmpty() && page.length() + 2 + e.length() > LawBookPages.PAGE_CHARS) {
                pages.add(page.toString());
                page.setLength(0);
            }
            if (!page.isEmpty()) {
                page.append("\n\n");
            }
            page.append(e);
        }
        if (!page.isEmpty()) {
            pages.add(page.toString());
        }
        if (pages.isEmpty()) {
            pages.add(empty);
        }
        if (pages.size() > MAX_PAGES) {
            List<String> cut = new ArrayList<>(pages.subList(0, MAX_PAGES - 1));
            cut.add(this.plain("screen.more"));
            return cut;
        }
        return pages;
    }
}
