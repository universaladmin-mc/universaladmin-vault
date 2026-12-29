package dev.universaladmin.vault;

/**
 * What the economy plugin says about a player's money - or why there is
 * nothing to say.
 *
 * @param balance 0 unless {@link State#KNOWN}
 * @param text    the balance as the economy plugin writes it, {@code null} unless known
 */
record Money(State state, double balance, String text) {

    enum State {
        KNOWN,
        /** The economy plugin does not know the player. Looking never makes it create an account. */
        NO_ACCOUNT,
        /** Vault is there, but no economy plugin behind it. */
        NO_PLUGIN,
        /** It threw an error, or answered something that is no number. */
        FAILED,
        /** Not within {@code vault.timeout}. */
        NO_ANSWER
    }

    static Money known(double balance, String text) {
        return new Money(State.KNOWN, balance, text);
    }

    static Money unknown(State state) {
        return new Money(state, 0, null);
    }

    /** Whether the economy plugin works, so that there is something to change. */
    boolean changeable() {
        return state == State.KNOWN || state == State.NO_ACCOUNT;
    }
}
