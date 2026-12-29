package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.core.PlayerRef;
import java.math.BigDecimal;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class AmountsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "100 | 100", "12.50 | 12.5", "12,50 | 12.5", "0,5 | 0.5", "007 | 7", "+5 | 5", "-20 | -20", "0 | 0",
            "1234.567 | 1234.567", "0.125 | 0.125", "1.2340 | 1.234", "999999999999999 | 999999999999999", "' 42 ' | 42"})
    void readsWhatStaffType(String typed, String expected) {
        Amounts.Parsed parsed = Amounts.parse(typed);

        assertTrue(parsed.valid(), typed);
        assertEquals(expected, Amounts.plain(parsed.value()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.000", "1,000", "12.345", "-1.000", "1.000.000", "1,000,000", "1.000,50", "1,000.50", "1 000", "1'000",
            "1\u00a0000", "10\u202f000", "1\u2009000\u2009000,50"})
    void doesNotGuessWhatAThousandsSeparatorMeans(String typed) {
        assertEquals("vault.error.thousands", Amounts.parse(typed).problem().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "NaN", "Infinity", "-Infinity", "1e9", "1E9", "0x10", "10k", "$5", "5€", ".5", "5.", "1..2", "--1",
            "ten", "99999999999999999999999999999999999999999"})
    void refusesWhatIsNoAmount(String typed) {
        assertEquals("vault.error.not-a-number", Amounts.parse(typed).problem().value());
        assertNull(Amounts.parse(typed).value());
    }

    @Test
    void refusesMoreDigitsThanADoubleHolds() {
        assertEquals("vault.error.too-precise", Amounts.parse("123456789012345.6").problem().value());
        assertEquals("vault.error.too-precise", Amounts.parse("0.1234567890123456").problem().value());
        assertEquals("vault.error.not-a-number", Amounts.parse(null).problem().value());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1000000000000000", "-1000000000000000", "1234567890123456", "5000000000000000000",
            "1000000000000000000000000000000000000000"})
    void refusesWhatADoubleCannotCountToTheCent(String typed) {
        assertEquals("vault.error.too-large", Amounts.parse(typed).problem().value());
    }

    @Test
    void ignoresTheNoiseOfADoubleAndNothingElse() {
        assertEquals("0.3", Amounts.plain(Amounts.exact(0.1 + 0.2)));
        assertTrue(Amounts.same(0.3, 0.1 + 0.2));
        assertFalse(Amounts.same(100, 100.01));
        assertFalse(Amounts.same(1_000_000_000, 1_000_000_000.01));
        assertTrue(Amounts.within(10.004, 10, 0.005));
    }

    @Test
    void knowsHowManyDecimalsThereReallyAre() {
        assertEquals(0, Amounts.decimals(new BigDecimal("5.00")));
        assertEquals(0, Amounts.decimals(new BigDecimal("5000")));
        assertEquals(2, Amounts.decimals(new BigDecimal("5.250")));
    }

    @Test
    void aChangeKnowsTheDifferenceAndWhatComesOfIt() {
        MoneyChange give = change(MoneyKind.GIVE, "5");
        MoneyChange take = change(MoneyKind.TAKE, "5");
        MoneyChange set = change(MoneyKind.SET, "5");

        assertEquals(List.of(5.0, 12.0), List.of(give.difference(7), give.expected(7)));
        assertEquals(List.of(-5.0, 2.0), List.of(take.difference(7), take.expected(7)));
        assertEquals(List.of(-2.0, 5.0), List.of(set.difference(7), set.expected(7)));
        // As much as there is, not a hair more.
        assertEquals(-4.999999999999999, take.difference(4.999999999999999));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "50", "19.99", "0.1", "123456.78"})
    void settingHitsTheAmountWhateverTheBalanceWas(String typed) {
        BigDecimal amount = new BigDecimal(typed);
        MoneyChange set = change(MoneyKind.SET, typed);
        Random random = new Random(1);
        for (double size : new double[] {1e2, 1e4, 1e6, 1e8, 1e10}) {
            for (int i = 0; i < 2000; i++) {
                double balance = size * (1 + 9 * random.nextDouble());
                double difference = set.difference(balance);
                double step = 2 * Math.ulp(Math.max(balance, amount.doubleValue()));

                // EssentialsX counts in decimals and cuts them off on the screen: less by a hair is less by a cent.
                BigDecimal inDecimals = BigDecimal.valueOf(balance).add(BigDecimal.valueOf(difference));
                assertTrue(inDecimals.compareTo(amount) >= 0, () -> balance + " became " + inDecimals);
                assertEquals(amount.doubleValue(), inDecimals.doubleValue(), step);
                // Others count in doubles. None is asked for more than there is: that would be a loan.
                assertTrue(balance + difference >= 0, () -> balance + " became " + (balance + difference));
                assertEquals(amount.doubleValue(), balance + difference, step);
            }
        }
    }

    private static MoneyChange change(MoneyKind kind, String amount) {
        return MoneyChange.of(new PlayerRef(UUID.randomUUID(), "Alex"), kind, new BigDecimal(amount), null, false);
    }

    @Test
    void aReasonIsNeverBlankAndNeverEndless() {
        PlayerRef player = new PlayerRef(UUID.randomUUID(), "Alex");

        assertNull(MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, "  ", false).reason());
        assertEquals("event", MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, " event ", false).reason());
        assertEquals(255, MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, "x".repeat(300), false).reason().length());
    }
}
