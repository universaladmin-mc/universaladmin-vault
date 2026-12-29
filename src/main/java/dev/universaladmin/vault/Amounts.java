package dev.universaladmin.vault;

import dev.universaladmin.localization.MessageKey;
import java.math.BigDecimal;
import java.math.MathContext;
import java.util.regex.Pattern;

/**
 * Amounts of money as staff type them, and the arithmetic between them and the
 * {@code double} Vault speaks. A comma and a point both separate decimals. What
 * could be read in two ways is refused: "1.000" is a thousand to one half of
 * the world and one to the other, and money is no place to guess.
 */
final class Amounts {

    /** What a double holds exactly. */
    static final int DIGITS = 15;
    /** From here on a double cannot tell one cent from the next. */
    private static final BigDecimal TOO_LARGE = BigDecimal.TEN.pow(DIGITS);

    private static final int MAX_LENGTH = 40;
    private static final MathContext EXACT = new MathContext(DIGITS);
    private static final Pattern NUMBER = Pattern.compile("[+-]?\\d+([.,]\\d+)?");
    /** One separator with three digits behind it and one to three before: thousands or decimals? 0.125 can only be decimals. */
    private static final Pattern EITHER = Pattern.compile("[+-]?[1-9]\\d{0,2}[.,]\\d{3}");
    /** With the spaces that programs write there, too: they do not break a line. */
    private static final Pattern GROUPED = Pattern.compile("[+-]?\\d{1,3}([.,' \u00a0\u2009\u202f]\\d{3})+([.,]\\d+)?");

    private Amounts() {
    }

    /** @param value the amount, or {@code null} if {@code problem} says what is wrong with the text */
    record Parsed(BigDecimal value, MessageKey problem) {

        boolean valid() {
            return problem == null;
        }

        private static Parsed problem(String key) {
            return new Parsed(null, MessageKey.of(key));
        }
    }

    static Parsed parse(String typed) {
        String text = typed == null ? "" : typed.strip();
        if (text.length() > MAX_LENGTH) {
            return Parsed.problem("vault.error.not-a-number");
        }
        boolean number = NUMBER.matcher(text).matches();
        if (EITHER.matcher(text).matches() || !number && grouped(text)) {
            return Parsed.problem("vault.error.thousands");
        }
        if (!number) {
            return Parsed.problem("vault.error.not-a-number");
        }
        BigDecimal value = new BigDecimal(text.replace(',', '.'));
        if (tooLarge(value)) {
            return Parsed.problem("vault.error.too-large");
        }
        return tooPrecise(value) ? Parsed.problem("vault.error.too-precise") : new Parsed(value, null);
    }

    /** Whether something separates the thousands: "10 000". Then it is one amount, not "10" and a word behind it. */
    static boolean grouped(String text) {
        return GROUPED.matcher(text).matches();
    }

    /** Even if it ends in zeros: added to a balance, the cents would be gone. */
    static boolean tooLarge(BigDecimal value) {
        return value.abs().compareTo(TOO_LARGE) >= 0;
    }

    /** More digits than an economy plugin can store: it would become another amount. */
    static boolean tooPrecise(BigDecimal value) {
        return value.stripTrailingZeros().precision() > DIGITS;
    }

    static int decimals(BigDecimal value) {
        return Math.max(0, value.stripTrailingZeros().scale());
    }

    /** A balance without the noise at the end of a double: 0.30000000000000004 is 0.3. */
    static BigDecimal exact(double balance) {
        return new BigDecimal(balance).round(EXACT);
    }

    /** Whether two balances differ by nothing but that noise. It grows with the balance: at a billion it is in the seventh decimal. */
    static boolean same(double one, double other) {
        return within(one, other, 0);
    }

    static boolean within(double one, double other, double tolerance) {
        return Math.abs(one - other) <= tolerance + 1e-9 + 1e-15 * Math.max(Math.abs(one), Math.abs(other));
    }

    /** For the audit log: "1250.5", never "1.2505E+3". */
    static String plain(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }
}
