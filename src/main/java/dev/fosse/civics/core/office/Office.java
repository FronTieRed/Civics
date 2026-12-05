package dev.fosse.civics.core.office;

import java.util.Locale;

/** The three offices; each has a LuckPerms group. */
public enum Office {
    LEADER, POLICE, JUDGE;

    public String groupName() {
        return "civics_" + name().toLowerCase(Locale.ROOT);
    }
}
