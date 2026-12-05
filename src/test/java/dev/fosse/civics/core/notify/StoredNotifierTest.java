package dev.fosse.civics.core.notify;

import static org.junit.jupiter.api.Assertions.*;

import dev.fosse.civics.FakeClock;
import dev.fosse.civics.storage.Database;
import dev.fosse.civics.storage.TestDb;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class StoredNotifierTest {
    static final UUID A = UUID.randomUUID();
    static final UUID B = UUID.randomUUID();

    static final class FakeOnline implements OnlineView {
        final Set<UUID> here = new HashSet<>();
        final List<UUID> sentTo = new ArrayList<>();
        void set(UUID... u) { here.clear(); here.addAll(Arrays.asList(u)); }
        List<UUID> sentTo() { return sentTo; }
        @Override public Set<UUID> online() { return here; }
        @Override public void send(UUID to, String key, List<String> args) { sentTo.add(to); }
    }

    Database db;
    FakeClock clock;
    FakeOnline online;
    Collection<UUID> citizens;
    StoredNotifier notifier;

    @BeforeEach void setUp() {
        db = TestDb.fresh();
        clock = new FakeClock();
        online = new FakeOnline();
        citizens = List.of();
        notifier = new StoredNotifier(db, clock, online, () -> citizens);
    }

    @Test void tellStoresWhenOffline() {
        notifier.tell(A, "x.y", "1");
        assertEquals(1, notifier.unread(A).size());
        assertEquals(List.of("1"), notifier.unread(A).get(0).args());
        assertTrue(online.sentTo.isEmpty());
    }

    @Test void tellSendsWhenOnline() {
        online.set(A);
        notifier.tell(A, "x.y", "1");
        assertEquals(List.of(A), online.sentTo());
        assertEquals(0, notifier.unread(A).size());
    }

    @Test void announceReachesOnlineAndStoresForOfflineCitizens() {
        online.set(A);
        citizens = List.of(A, B);
        notifier.announce("law.enacted", "3");
        assertEquals(List.of(A), online.sentTo());
        assertEquals(1, notifier.unread(B).size());
        assertEquals(0, notifier.unread(A).size());
    }

    @Test void aRolledBackTransactionSendsAndStoresNothing() {
        online.set(A);
        citizens = List.of(A, B);
        assertThrows(IllegalStateException.class, () -> db.run(c -> {
            notifier.announce("law.enacted", "3");
            notifier.tell(A, "x.y");
            notifier.tell(B, "x.y");
            throw new java.sql.SQLException("boom");
        }));
        assertEquals(List.of(), online.sentTo());
        assertEquals(0, notifier.unread(A).size());
        assertEquals(0, notifier.unread(B).size());
    }

    @Test void onlineMessagesAreSentOnlyAfterTheCommit() {
        online.set(A);
        citizens = List.of(A, B);
        db.run(c -> {
            notifier.tell(A, "x.y");
            notifier.announce("law.enacted", "3");
            assertEquals(List.of(), online.sentTo(), "nothing is sent while the transaction is open");
            assertEquals(1, (int) dev.fosse.civics.storage.TestDb.count(c,
                "SELECT COUNT(*) FROM inbox WHERE uuid = '" + B + "'"), "the inbox row is part of the transaction");
        });
        assertEquals(List.of(A, A), online.sentTo());
        assertEquals(1, notifier.unread(B).size());
    }

    @Test void nestedTransactionsSendOnlyAfterTheOutermostCommit() {
        online.set(A);
        db.run(outer -> {
            db.run(inner -> notifier.tell(A, "x.y"));
            assertEquals(List.of(), online.sentTo());
        });
        assertEquals(List.of(A), online.sentTo());
    }

    @Test void argsRoundTripIncludingEmptyListAndEmptyStrings() {
        notifier.tell(A, "a.b");
        notifier.tell(A, "a.c", "");
        notifier.tell(A, "a.d", "", "x", "");
        List<InboxEntry> e = notifier.unread(A);
        assertEquals(List.of(), e.get(0).args());
        assertEquals(List.of(""), e.get(1).args());
        assertEquals(List.of("", "x", ""), e.get(2).args());
    }

    @Test void markReadClearsUnread() {
        notifier.tell(A, "x.y");
        notifier.markRead(A);
        assertEquals(0, notifier.unread(A).size());
    }

    @Test void purgeDropsOnlyOldReadEntries() {
        notifier.tell(A, "old.read");
        notifier.tell(B, "old.unread");
        notifier.markRead(A);
        clock.advance(Duration.ofDays(31));
        notifier.tell(A, "new.unread");
        notifier.purge(Duration.ofDays(30));
        int oldRead = db.tx(c -> TestDb.count(c, "SELECT COUNT(*) FROM inbox WHERE key='old.read'"));
        assertEquals(0, oldRead);
        assertEquals(1, notifier.unread(B).size());
        assertEquals(1, notifier.unread(A).size());
    }

    @Test void recordsAreStoredAndPaged() {
        notifier.record(RecordType.LAW, A, "law.enacted", "1");
        notifier.record(RecordType.LAW, null, "law.repealed", "2");
        notifier.record(RecordType.ELECTION, A, "election.won");
        List<RecordEntry> laws = notifier.records(RecordType.LAW, 10, 0);
        assertEquals(2, laws.size());
        assertEquals("law.repealed", laws.get(0).key());
        assertNull(laws.get(0).actor());
        assertEquals(A, laws.get(1).actor());
        assertEquals(1, notifier.records(RecordType.LAW, 1, 1).size());
        assertEquals(List.of("1"), laws.get(1).args());
    }
}
