package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.core.PlayerRef;
import java.math.BigDecimal;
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
    @ValueSource(strings = {"1.000", "1,000", "12.345", "-1.000", "1.000.000", "1,000,000", "1.000,50", "1,000.50", "1 000", "1'000"})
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
        assertEquals("vault.error.too-precise", Amounts.parse("1234567890123456").problem().value());
        assertEquals("vault.error.too-precise", Amounts.parse("0.1234567890123456").problem().value());
        // Zeros at the end are no digits worth storing.
        assertTrue(Amounts.parse("5000000000000000000").valid());
        assertEquals("vault.error.not-a-number", Amounts.parse(null).problem().value());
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
    void aChangeCountsTheDifferenceFromTheExactBalance() {
        PlayerRef player = new PlayerRef(UUID.randomUUID(), "Alex");

        assertEquals("5", Amounts.plain(MoneyChange.of(player, MoneyKind.GIVE, new BigDecimal("5"), null, false).difference(7)));
        assertEquals("-5", Amounts.plain(MoneyChange.of(player, MoneyKind.TAKE, new BigDecimal("5"), null, false).difference(7)));
        assertEquals("0.7", Amounts.plain(MoneyChange.of(player, MoneyKind.SET, BigDecimal.ONE, null, false).difference(0.1 + 0.2)));
    }

    @Test
    void aReasonIsNeverBlankAndNeverEndless() {
        PlayerRef player = new PlayerRef(UUID.randomUUID(), "Alex");

        assertNull(MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, "  ", false).reason());
        assertEquals("event", MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, " event ", false).reason());
        assertEquals(255, MoneyChange.of(player, MoneyKind.GIVE, BigDecimal.ONE, "x".repeat(300), false).reason().length());
    }
}
