package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.localization.LocaleScope;
import dev.universaladmin.settings.SettingKey;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.MessageFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class VaultTextsTest {

    private final VaultTexts texts = new VaultTexts(new TestMessages());

    @Test
    void bothLanguagesHaveTheSameTextsWithTheSameValues() {
        Map<String, String> english = TestMessages.bundled("en_US");
        Map<String, String> german = TestMessages.bundled("de_DE");

        assertEquals(english.keySet(), german.keySet());
        english.forEach((key, text) -> {
            assertEquals(placeholders(text), placeholders(german.get(key)), key);
            for (String either : List.of(text, german.get(key))) {
                // A single apostrophe would swallow the value behind it; without a value two of them are shown.
                assertFalse(MessageFormat.format(either, "a", "b", "c", "d").contains("{"), key);
                assertFalse(placeholders(either).isEmpty() && either.contains("''"), key);
            }
        });
    }

    @Test
    void everyTextTheCodeNamesExists() throws IOException {
        Set<String> known = TestMessages.bundled("en_US").keySet();
        Pattern key = Pattern.compile("\"(vault\\.[a-z.-]+[a-z])\"");
        Set<String> notTexts = Set.of(ChangeMoneyAction.CONFIRM, ChangeMoneyAction.SEEN, ChangeMoneyAction.BEFORE, ChangeMoneyAction.AFTER,
                VaultSettings.CONFIRM_ABOVE.configPath(), VaultSettings.REQUIRE_REASON.configPath(),
                VaultSettings.ALLOW_DEBT.configPath(), VaultSettings.TIMEOUT.configPath());
        Set<String> missing = new TreeSet<>();
        try (Stream<Path> sources = Files.walk(Path.of("src/main/java"))) {
            for (Path source : sources.filter(path -> path.toString().endsWith(".java")).toList()) {
                Matcher matcher = key.matcher(Files.readString(source));
                while (matcher.find()) {
                    if (!known.contains(matcher.group(1)) && !notTexts.contains(matcher.group(1))) {
                        missing.add(matcher.group(1));
                    }
                }
            }
        }
        for (MoneyKind kind : MoneyKind.values()) {
            for (String prefix : List.of("vault.done.", "vault.gui.button.", "vault.gui.form.", "vault.gui.form.amount-", "vault.gui.history.")) {
                assertTrue(known.contains(prefix + kind.word()), prefix + kind.word());
            }
            assertTrue(known.contains("vault.gui.button." + kind.word() + "-hint"));
            assertTrue(known.contains("audit.entry.vault." + kind.word() + ".title"));
            assertTrue(known.contains("audit.entry.vault." + kind.word() + ".text"));
        }
        for (SettingKey<?> setting : List.of(VaultSettings.CONFIRM_ABOVE, VaultSettings.REQUIRE_REASON, VaultSettings.ALLOW_DEBT,
                VaultSettings.TIMEOUT)) {
            assertTrue(known.contains("settings.entry." + setting.configPath() + ".name"), setting.configPath());
            assertTrue(known.contains("settings.entry." + setting.configPath() + ".description"), setting.configPath());
        }
        assertEquals(Set.of(), missing);
    }

    /** The button of a form is 150 pixels wide. The game moves what does not fit back and forth, so nobody can read it at once. */
    @Test
    void theButtonsOfFormsShowTheirWholeText() {
        for (String locale : List.of("en_US", "de_DE")) {
            for (MoneyKind kind : MoneyKind.values()) {
                String text = plain(MiniMessage.miniMessage().deserialize(TestMessages.bundled(locale).get("vault.gui.button." + kind.word())));
                assertTrue(width(text) <= 146, locale + " " + text + ": " + width(text));
            }
        }
    }

    /** Of the letters in the game's font, in pixels with the gap behind them. */
    private static int width(String text) {
        return text.chars().map(letter -> switch (letter) {
            case 'i', '!', ',', '.', ':', ';', '|', '\'' -> 2;
            case 'l' -> 3;
            case 't', 'I', ' ' -> 4;
            case 'f', 'k', '(', ')', '"', '*', '<', '>' -> 5;
            default -> 6;
        }).sum();
    }

    @Test
    void thereIsSomethingToSayInEveryState() {
        assertEquals("Balance: $5.00", plain(texts.balance(Money.known(5, "$5.00"))));
        for (Money.State state : Money.State.values()) {
            assertFalse(plain(texts.balance(new Money(state, 0, "x"))).contains("missing"), state.name());
        }
        for (Groups.State state : Groups.State.values()) {
            assertFalse(plain(texts.groups(Groups.unknown(state)).getFirst()).contains("missing"), state.name());
        }
        LocaleScope.run("de_DE", () -> assertEquals("Kontostand: $5.00", plain(texts.balance(Money.known(5, "$5.00")))));
    }

    @Test
    void listsAFewGroupsAndCountsTheRest() {
        List<Component> few = texts.groups(new Groups(Groups.State.KNOWN, "admin", List.of("a", "b"), "&c[Admin]"));
        List<Component> many = texts.groups(new Groups(Groups.State.KNOWN, "admin", List.of("a", "b", "c", "d", "e", "f", "g"), null));

        assertEquals(List.of("Group: admin", "Also in: a, b", "Prefix: [Admin]"), few.stream().map(VaultTextsTest::plain).toList());
        assertEquals(List.of("Group: admin", "Also in: a, b, c, d, e and 2 more"), many.stream().map(VaultTextsTest::plain).toList());
        assertEquals(List.of("Group: none"),
                texts.groups(new Groups(Groups.State.KNOWN, null, List.of(), null)).stream().map(VaultTextsTest::plain).toList());
    }

    @Test
    void showsAPrefixInAnyNotation() {
        assertEquals(NamedTextColor.RED, Prefixes.render("&c[Admin]").color());
        assertEquals(TextColor.color(0x12ab34), Prefixes.render("&#12ab34[Admin]").color());
        assertEquals(TextColor.color(0x12ab34), Prefixes.render("&x&1&2&a&b&3&4[Admin]").color());
        assertEquals(NamedTextColor.RED, Prefixes.render("<red>[Admin]").color());
        assertEquals("[Rock & Roll]", plain(Prefixes.render("[Rock & Roll]")));
        // Nothing to click, and nothing lost either.
        assertEquals("<click:run_command:/op me>[Admin]", plain(Prefixes.render("<click:run_command:/op me>[Admin]")));
    }

    @Test
    void readsTheRestOfTheCommand() {
        assertEquals(Optional.of(new MoneyCommand.Typed(MoneyKind.GIVE, "5", "won the event", false)),
                MoneyCommand.Typed.of(List.of("give", "5", "won", "the", "event")));
        assertEquals(Optional.of(new MoneyCommand.Typed(MoneyKind.TAKE, "5", "", true)), MoneyCommand.Typed.of(List.of("TAKE", "5", "confirm")));
        assertEquals(Optional.of(new MoneyCommand.Typed(MoneyKind.SET, "5", "event", true)),
                MoneyCommand.Typed.of(List.of("set", "5", "event", "Confirm")));
        assertEquals(Optional.empty(), MoneyCommand.Typed.of(List.of("give")));
        assertEquals(Optional.empty(), MoneyCommand.Typed.of(List.of("pay", "5")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"set 10 000", "give 5 000 000", "give 5 000 000 lottery", "take 1 250.50 fee", "take 1 250,50", "set 10 000 confirm",
            "set -5 000"})
    void aSpaceDoesNotTurnTenThousandIntoTen(String typed) {
        MoneyCommand.Typed change = MoneyCommand.Typed.of(List.of(typed.split(" "))).orElseThrow();

        assertEquals("vault.error.thousands", Amounts.parse(change.amount()).problem().value(), change.toString());
    }

    @ParameterizedTest
    @CsvSource({"give 5 20 kills, 5, 20 kills", "give 5 1000 kills, 5, 1000 kills", "give 5000 100 kills, 5000, 100 kills",
            "give 5 100th visit, 5, 100th visit", "give 1.5 100 kills, 1.5, 100 kills"})
    void aReasonMayStartWithANumber(String typed, String amount, String reason) {
        MoneyCommand.Typed change = MoneyCommand.Typed.of(List.of(typed.split(" "))).orElseThrow();

        assertEquals(amount, change.amount());
        assertEquals(reason, change.reason());
    }

    @Test
    void comparesVersions() {
        assertTrue(ApiVersion.compare("2.2", VaultPlugin.REQUIRED_API) < 0);
        assertEquals(0, ApiVersion.compare("2.3.0", VaultPlugin.REQUIRED_API));
        assertTrue(ApiVersion.compare("2.10", VaultPlugin.REQUIRED_API) > 0);
    }

    private static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }

    private static Set<String> placeholders(String text) {
        Set<String> result = new TreeSet<>();
        Matcher matcher = Pattern.compile("\\{\\d+}").matcher(text);
        while (matcher.find()) {
            result.add(matcher.group());
        }
        return result;
    }
}
