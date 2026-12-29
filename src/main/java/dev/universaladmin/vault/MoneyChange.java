package dev.universaladmin.vault;

import dev.universaladmin.core.PlayerRef;
import java.math.BigDecimal;

/**
 * What to do to whose balance.
 *
 * @param reason    for the audit log, {@code null} without one
 * @param confirmed whether staff were asked about a large amount and said yes
 * @param seen      the balance staff said yes to: if it is another one by now, nothing happens. {@code null} if they
 *                  were not asked, and for giving and taking, which are right whatever the balance is.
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

    MoneyChange confirmedAt(double balance) {
        return new MoneyChange(player, kind, amount, reason, true, kind == MoneyKind.SET ? balance : null);
    }

    /** How much is added to {@code balance}; less than zero if it is taken away. */
    BigDecimal difference(double balance) {
        return switch (kind) {
            case GIVE -> amount;
            case TAKE -> amount.negate();
            case SET -> amount.subtract(Amounts.exact(balance));
        };
    }
}
