package dev.universaladmin.vault;

import dev.universaladmin.core.PlayerRef;
import java.math.BigDecimal;

/**
 * What to do to whose balance.
 *
 * @param reason    for the audit log, {@code null} without one
 * @param confirmed whether staff were asked about a large amount and said yes
 * @param seen      the balance staff said yes to: if it is another one by now, nothing happens. {@code null} if they
 *                  were not asked, if there was no account yet, and for giving and taking, which are right whatever the
 *                  balance is.
 */
record MoneyChange(PlayerRef player, MoneyKind kind, BigDecimal amount, String reason, boolean confirmed, Double seen) {

    /** As long as an input field of a form lets it be. */
    static final int REASON_LENGTH = 255;

    MoneyChange {
        reason = reason == null || reason.isBlank() ? null : reason.strip();
        if (reason != null && reason.length() > REASON_LENGTH) {
            reason = reason.substring(0, REASON_LENGTH);
        }
    }

    static MoneyChange of(PlayerRef player, MoneyKind kind, BigDecimal amount, String reason, boolean confirmed) {
        return new MoneyChange(player, kind, amount, reason, confirmed, null);
    }

    /** @param seen {@code null} without an account: what it starts with is up to the economy plugin */
    MoneyChange confirmedAt(Double seen) {
        return new MoneyChange(player, kind, amount, reason, true, kind == MoneyKind.SET ? seen : null);
    }

    /** What the balance has to be afterwards if it is {@code balance} now. */
    double expected(double balance) {
        return kind == MoneyKind.SET ? amount.doubleValue() : balance + difference(balance);
    }

    /** How much is added to {@code balance} for that; less than zero if it is taken away. */
    double difference(double balance) {
        double wanted = amount.doubleValue();
        return switch (kind) {
            case GIVE -> wanted;
            // Somebody with 0.7999999999999999 has 0.80 on every screen, and that can be taken from them.
            case TAKE -> Amounts.same(wanted, balance) ? -Math.min(wanted, balance) : -wanted;
            case SET -> differenceTo(amount, balance);
        };
    }

    /**
     * Counted in decimals, as economy plugins that are exact about money keep it. What is left over is rounded up: some
     * plugins cut decimals off, and would show 49.9999999999 as 49.99.
     */
    private static double differenceTo(BigDecimal amount, double balance) {
        BigDecimal exact = amount.subtract(BigDecimal.valueOf(balance));
        double difference = exact.doubleValue();
        return BigDecimal.valueOf(difference).compareTo(exact) < 0 ? Math.nextUp(difference) : difference;
    }
}
