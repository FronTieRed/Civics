package dev.fosse.civics.core.office;

import dev.fosse.civics.core.Outcome;
import dev.fosse.civics.core.Settings;
import dev.fosse.civics.core.citizen.CitizenshipService;
import dev.fosse.civics.core.notify.Notifier;
import dev.fosse.civics.storage.Database;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Leader, Police and Judge state. Powers are checked here, never against permission groups. Group changes are made
 * only after the transaction that caused them commits.
 */
public final class OfficeService {
    private final Database db;
    private final Clock clock;
    private final Supplier<Settings> settings;
    private final CitizenshipService citizenship;
    private final Notifier notifier;
    private final GroupSync sync;

    public OfficeService(Database db, Clock clock, Settings settings, CitizenshipService citizenship,
                         Notifier notifier, GroupSync sync) {
        this(db, clock, () -> settings, citizenship, notifier, sync);
    }

    public OfficeService(Database db, Clock clock, Supplier<Settings> settings, CitizenshipService citizenship,
                         Notifier notifier, GroupSync sync) {
        this.db = db;
        this.clock = clock;
        this.settings = settings;
        this.citizenship = citizenship;
        this.notifier = notifier;
        this.sync = sync;
        citizenship.onLeave(this::onCitizenLeft);
    }

    public Optional<UUID> leader() {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT leader FROM government WHERE id = 1");
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getString(1) != null) {
                    return Optional.of(UUID.fromString(rs.getString(1)));
                }
                return Optional.<UUID>empty();
            }
        });
    }

    public List<UUID> police() {
        return holdersOf(Office.POLICE);
    }

    public Optional<UUID> judge() {
        return holdersOf(Office.JUDGE).stream().findFirst();
    }

    public Optional<Office> officeOf(UUID player) {
        if (leader().filter(player::equals).isPresent()) {
            return Optional.of(Office.LEADER);
        }
        return appointedOffice(player);
    }

    public Map<UUID, Office> holders() {
        return db.tx(c -> {
            Map<UUID, Office> out = new LinkedHashMap<>();
            leader().ifPresent(l -> out.put(l, Office.LEADER));
            try (PreparedStatement ps = c.prepareStatement("SELECT uuid, office FROM offices ORDER BY rowid");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.put(UUID.fromString(rs.getString(1)), Office.valueOf(rs.getString(2)));
                }
            }
            return out;
        });
    }

    public Outcome appoint(UUID leader, UUID target, Office office) {
        if (office == Office.LEADER) {
            throw new IllegalArgumentException("The Leader is elected, not appointed");
        }
        return db.tx(c -> {
            if (!leader().filter(leader::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            if (leader.equals(target)) {
                return Outcome.fail("office.self");
            }
            if (!citizenship.isCitizen(target)) {
                return Outcome.fail("office.not-citizen", target.toString());
            }
            if (citizenship.isAlt(target)) {
                return Outcome.fail("office.is-alt", target.toString());
            }
            if (officeOf(target).isPresent()) {
                return Outcome.fail("office.already-holds", target.toString());
            }
            if (office == Office.POLICE && police().size() >= settings.get().maxPolice()) {
                return Outcome.fail("office.police-full");
            }
            if (office == Office.JUDGE && judge().isPresent()) {
                return Outcome.fail("office.judge-taken");
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO offices(uuid, office) VALUES(?, ?)")) {
                ps.setString(1, target.toString());
                ps.setString(2, office.name());
                ps.executeUpdate();
            }
            db.afterCommit(() -> sync.set(target, office, true));
            String name = office.name().toLowerCase(java.util.Locale.ROOT);
            notifier.tell(target, "office.appointed", name);
            notifier.announce("office.appointed-announce", target.toString(), name);
            return Outcome.ok("office.appointed-done", target.toString(), name);
        });
    }

    public Outcome dismiss(UUID leader, UUID target) {
        return db.tx(c -> {
            if (!leader().filter(leader::equals).isPresent()) {
                return Outcome.fail("office.not-leader");
            }
            Optional<Office> held = appointedOffice(target);
            if (held.isEmpty()) {
                return Outcome.fail("office.dismiss-not-holder", target.toString());
            }
            removeAppointed(target, held.get());
            String name = held.get().name().toLowerCase(java.util.Locale.ROOT);
            notifier.tell(target, "office.dismissed", name);
            notifier.announce("office.dismissed-announce", target.toString(), name);
            return Outcome.ok("office.dismissed-done", target.toString(), name);
        });
    }

    /** Make {@code winner} Leader. Any Police/Judge seat they held is vacated (G9). */
    public void installLeader(UUID winner, Instant termEnds) {
        db.run(c -> {
            Optional<UUID> previous = leader();
            appointedOffice(winner).ifPresent(o -> removeAppointed(winner, o));
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE government SET leader = ?, term_ends_at = ? WHERE id = 1")) {
                ps.setString(1, winner.toString());
                ps.setLong(2, termEnds.toEpochMilli());
                ps.executeUpdate();
            }
            if (previous.isPresent() && !previous.get().equals(winner)) {
                UUID former = previous.get();
                db.afterCommit(() -> sync.set(former, Office.LEADER, false));
            }
            db.afterCommit(() -> sync.set(winner, Office.LEADER, true));
        });
    }

    public void vacateLeader() {
        db.run(c -> {
            Optional<UUID> previous = leader();
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE government SET leader = NULL, term_ends_at = NULL WHERE id = 1")) {
                ps.executeUpdate();
            }
            previous.ifPresent(p -> db.afterCommit(() -> sync.set(p, Office.LEADER, false)));
        });
    }

    private void onCitizenLeft(UUID player) {
        appointedOffice(player).ifPresent(o -> removeAppointed(player, o));
    }

    private Optional<Office> appointedOffice(UUID player) {
        return db.tx(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT office FROM offices WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(Office.valueOf(rs.getString(1))) : Optional.<Office>empty();
                }
            }
        });
    }

    private void removeAppointed(UUID player, Office office) {
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM offices WHERE uuid = ?")) {
                ps.setString(1, player.toString());
                ps.executeUpdate();
            }
            db.afterCommit(() -> sync.set(player, office, false));
        });
    }

    private List<UUID> holdersOf(Office office) {
        return db.tx(c -> {
            List<UUID> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT uuid FROM offices WHERE office = ? ORDER BY rowid")) {
                ps.setString(1, office.name());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(UUID.fromString(rs.getString(1)));
                    }
                }
            }
            return out;
        });
    }
}
