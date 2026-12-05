package dev.fosse.civics.core.election;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * What players may see of the current election. Never carries per-choice counts (G8): totals are only
 * available through {@link ElectionService#results} once a round has closed.
 *
 * @param deadline when the current phase ends (the term end while in TERM); null in NONE
 * @param candidates the ballot (runoff: only the tied leaders); empty outside nominations and voting
 * @param confirmation true when the vote is YES/NO on a single candidate
 * @param rollSize voters on the roll fixed when nominations opened
 * @param votesCast ballots cast in the current round
 */
public record ElectionView(ElectionPhase phase, Instant deadline, List<Candidate> candidates, boolean confirmation,
                           int rollSize, int votesCast) {
    public ElectionView {
        candidates = List.copyOf(candidates);
    }

    public record Candidate(UUID uuid, String statement) {}
}
