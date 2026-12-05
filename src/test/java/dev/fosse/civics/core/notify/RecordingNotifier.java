package dev.fosse.civics.core.notify;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Test helper: remembers everything it is asked to deliver. */
public class RecordingNotifier implements Notifier {
    public record Tell(UUID to, String key, List<String> args) {}
    public record Announcement(String key, List<String> args) {}
    public record Recorded(RecordType type, UUID actor, String key, List<String> args) {}

    public final List<Tell> tells = new ArrayList<>();
    public final List<Announcement> announcements = new ArrayList<>();
    public final List<Recorded> records = new ArrayList<>();

    @Override public void tell(UUID to, String key, String... args) { tells.add(new Tell(to, key, List.of(args))); }
    @Override public void announce(String key, String... args) { announcements.add(new Announcement(key, List.of(args))); }
    @Override public void record(RecordType type, UUID actor, String key, String... args) {
        records.add(new Recorded(type, actor, key, List.of(args)));
    }

    public List<String> announcedKeys() { return announcements.stream().map(Announcement::key).toList(); }
    public List<String> toldKeys() { return tells.stream().map(Tell::key).toList(); }
    public List<String> recordedKeys() { return records.stream().map(Recorded::key).toList(); }
}
