package dev.universaladmin.vault;

/**
 * What really happened, as the economy plugin says afterwards.
 *
 * @param before   the balance before, as the economy plugin writes it
 * @param after    the balance after
 * @param expected what it should have been, {@code null} if it is
 * @param plugin   the economy plugin's name
 */
record MoneyChanged(String before, String after, String expected, String plugin) {
}
