package dev.universaladmin.vault;

import net.milkbowl.vault.economy.Economy;

/**
 * What really happened, as the economy plugin says afterwards.
 *
 * @param before   the balance before
 * @param after    the balance after, {@code null} if nobody knows because the economy plugin threw an error
 * @param expected what it should have been, {@code null} if it is, or if nobody knows
 * @param plugin   the economy plugin's name
 */
record MoneyChanged(Balance before, Balance after, Balance expected, String plugin) {

    /** @param text as the economy plugin writes it, which may be a rounded "$1.2M" - so the number is kept, too */
    record Balance(double amount, String text) {

        static Balance of(Economy economy, double amount) {
            return new Balance(amount, Accounts.format(economy, amount));
        }

        /** For the audit log: "1249999". */
        String plain() {
            return Amounts.plain(Amounts.exact(amount));
        }
    }

    /** Whether the money may have moved or not. */
    boolean unclear() {
        return after == null;
    }
}
