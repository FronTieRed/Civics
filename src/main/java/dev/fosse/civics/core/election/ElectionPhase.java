package dev.fosse.civics.core.election;

/** Phases of the election state machine (spec section 4.1). The transient RESULT state is not stored. */
public enum ElectionPhase {
    NONE, NOMINATIONS, VOTING, VOTING_EXTENDED, RUNOFF, RECALL_VOTE, IDLE_NO_CANDIDATES, TERM;

    /** True while ballots can be cast. */
    public boolean isVoting() {
        return this == VOTING || this == VOTING_EXTENDED || this == RUNOFF || this == RECALL_VOTE;
    }

    /** True from nominations until the result: candidates are bound to the election (G7). */
    public boolean isContested() {
        return this == NOMINATIONS || this == VOTING || this == VOTING_EXTENDED || this == RUNOFF;
    }
}
