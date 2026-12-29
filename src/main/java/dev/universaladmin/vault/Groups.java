package dev.universaladmin.vault;

import java.util.List;

/**
 * What the permission plugin says about a player's groups.
 *
 * @param primary the main group, {@code null} unless {@link State#KNOWN}
 * @param others  every other group the player is in
 * @param prefix  as set in the permission plugin, with its colour codes; {@code null} without one
 */
record Groups(State state, String primary, List<String> others, String prefix) {

    enum State {
        KNOWN,
        /** No permission plugin, or one that has no groups. */
        NO_PLUGIN,
        /** The permission plugin wants a name, and this player has never been on this server. */
        NO_PLAYER,
        FAILED,
        NO_ANSWER
    }

    static Groups unknown(State state) {
        return new Groups(state, null, List.of(), null);
    }
}
