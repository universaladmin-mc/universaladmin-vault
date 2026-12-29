package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.action.ActionResult;
import dev.universaladmin.core.PlayerRef;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ChangeMoneyActionTest {

    private static final PlayerRef ALEX = new PlayerRef(UUID.randomUUID(), "Alex");

    private final TestServer server = new TestServer();
    private final FakeEconomy economy = new FakeEconomy();
    private volatile Economy plugin = economy;
    private String name = "Alex";
    private Duration timeout = Duration.ofSeconds(10);
    private double confirmAbove;
    private boolean debtAllowed;
    private boolean reasonRequired;
    private final ChangeMoneyAction.Rules rules = new ChangeMoneyAction.Rules() {
        @Override
        public double confirmAbove() {
            return confirmAbove;
        }

        @Override
        public boolean debtAllowed() {
            return debtAllowed;
        }

        @Override
        public boolean reasonRequired() {
            return reasonRequired;
        }
    };
    private final Logger logger = server.logger();
    private final Accounts accounts = new Accounts(new VaultServices() {
        @Override
        public Optional<Economy> economy() {
            return Optional.ofNullable(plugin);
        }

        @Override
        public Optional<Permission> permission() {
            return Optional.empty();
        }

        @Override
        public Optional<Chat> chat() {
            return Optional.empty();
        }
    }, server, () -> timeout, logger);

    @AfterEach
    void stop() {
        accounts.close();
        server.close();
    }

    @Test
    void givesOnTheMainThreadAndAsksBeforehandElsewhere() throws Exception {
        has(100);

        assertDone("vault.done.give", run(MoneyKind.GIVE, "50.5"), "Alex", "$50.50", "$150.50");

        assertEquals(List.of("deposit 50.5"), economy.changes);
        assertFalse(economy.readers.getFirst().equals(TestServer.MAIN), economy.readers.toString());
        assertEquals(150.5, balance());
    }

    @Test
    void takesAndSetsWithTheDifference() throws Exception {
        has(100);

        assertDone("vault.done.take", run(MoneyKind.TAKE, "30"), "Alex", "$30.00", "$70.00");
        assertDone("vault.done.set", run(MoneyKind.SET, "500"), "Alex", "$500.00", "$500.00");
        assertDone("vault.done.set", run(MoneyKind.SET, "0"), "Alex", "$0.00", "$0.00");

        assertEquals(List.of("withdraw 30.0", "deposit 430.0", "withdraw 500.0"), economy.changes);
    }

    @Test
    void setsABalanceWithManyDecimals() throws Exception {
        has(1234567.891234567);
        assertDone("vault.done.set", run(MoneyKind.SET, "0"), "Alex", "$0.00", "$0.00");
        assertEquals(0, balance());

        has(1234567.891234567);
        assertDone("vault.done.set", run(MoneyKind.SET, "50"), "Alex", "$50.00", "$50.00");
        assertTrue(balance() >= 50, () -> "it is " + balance());
    }

    @Test
    void worksWithAPluginThatHasAHairLessThanItSays() throws Exception {
        InDecimals decimals = new InDecimals();
        plugin = decimals;
        Random random = new Random(1);
        for (int i = 0; i < 200; i++) {
            // What is left after many payments: more digits than a double can say.
            BigDecimal before = new BigDecimal(1e6 + 1e6 * random.nextDouble()).add(new BigDecimal(random.nextDouble()).movePointLeft(10));

            decimals.balance = before;
            assertDone("vault.done.set", run(MoneyKind.SET, "0"), "Alex", "$0", "$0");
            assertTrue(decimals.balance.signum() >= 0 && decimals.balance.doubleValue() < 1e-9, () -> before + " became " + decimals.balance);

            decimals.balance = before;
            assertDone("vault.done.set", run(MoneyKind.SET, "50"), "Alex", "$50", "$50");
        }
    }

    /** Like EssentialsX: keeps every decimal, answers with a double, and cuts off for the screen what is less than a cent. */
    private static final class InDecimals extends FakeEconomy {

        volatile BigDecimal balance = BigDecimal.ZERO;

        @Override
        public boolean hasAccount(OfflinePlayer player) {
            return true;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return balance.doubleValue();
        }

        @Override
        public boolean has(OfflinePlayer player, double amount) {
            return balance.compareTo(BigDecimal.valueOf(amount)) >= 0;
        }

        @Override
        public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
            if (!has(player, amount)) {
                return new EconomyResponse(0, getBalance(player), EconomyResponse.ResponseType.FAILURE, "Loan was not permitted!");
            }
            balance = balance.subtract(BigDecimal.valueOf(amount));
            return new EconomyResponse(amount, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }

        @Override
        public String format(double amount) {
            return "$" + BigDecimal.valueOf(amount).setScale(2, RoundingMode.FLOOR).stripTrailingZeros().toPlainString();
        }
    }

    @Test
    void doesNotNeedAPluginToKnowWhetherThereIsEnough() throws Exception {
        has(100);
        economy.beforeComparing = () -> {
            throw new AbstractMethodError("has");
        };

        assertDone("vault.done.set", run(MoneyKind.SET, "0"), "Alex", "$0.00", "$0.00");
        assertEquals(0, balance());
    }

    @Test
    void saysSoIfABalanceIsTooLargeToHitTheAmount() throws Exception {
        has(1e18); // The next smaller double is 128 less.

        ActionResult.Success<MoneyChanged> result = assertInstanceOf(ActionResult.Success.class, run(MoneyKind.SET, "50"));

        assertEquals("vault.done.differently", result.messageKey().value());
        assertEquals(50, result.value().expected().amount());
        assertEquals(balance(), result.value().after().amount());
    }

    @Test
    void manyAtOnceLoseNothing() throws Exception {
        has(0);
        economy.beforeWriting = () -> sleep(2); // Long enough to be overtaken, if anything could.

        List<CompletableFuture<ActionResult<MoneyChanged>>> running = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            running.add(start(MoneyChange.of(ALEX, i % 4 == 3 ? MoneyKind.TAKE : MoneyKind.GIVE, BigDecimal.TEN, null, false)));
            server.runOnMainThread(() -> economy.depositPlayer(TestServer.player(ALEX.id(), "Alex"), 1)); // a shop
        }
        int taken = 0;
        for (int i = 0; i < running.size(); i++) {
            if (i % 4 == 3 && TestServer.await(running.get(i)) instanceof ActionResult.Success) {
                taken++;
            } else {
                TestServer.await(running.get(i));
            }
        }
        TestServer.await(server.supplyOnMainThread(() -> null));

        assertEquals(30 * 10 - taken * 10 + 40, balance());
    }

    @Test
    void neverTakesMoreThanThereIs() throws Exception {
        has(20);

        assertRefused("vault.error.not-enough", run(MoneyKind.TAKE, "20.01"), "Alex", "$20.00");
        assertEquals(List.of(), economy.changes);

        assertDone("vault.done.take", run(MoneyKind.TAKE, "20"), "Alex", "$20.00", "$0.00");
    }

    @Test
    void notEvenIfItWasSpentInTheMeantime() throws Exception {
        has(20);
        AtomicBoolean asked = new AtomicBoolean();
        economy.beforeReading = () -> {
            if (TestServer.onMainThread() && asked.compareAndSet(false, true)) {
                economy.balances.put(ALEX.id(), 5.0);
            }
        };

        assertRefused("vault.error.not-enough", run(MoneyKind.TAKE, "20"), "Alex", "$5.00");
        assertEquals(5, balance());
    }

    @Test
    void takesEverythingFromABalanceWithNoise() throws Exception {
        has(0.1 + 0.7); // 0.7999999999999999

        assertDone("vault.done.take", run(MoneyKind.TAKE, "0.8"), "Alex", "$0.80", "$0.00");
        assertEquals(0, balance());
    }

    @Test
    void withDebtsAllowedTheEconomyPluginDecides() throws Exception {
        has(20);
        debtAllowed = true;

        assertRefused("vault.error.refused-because", run(MoneyKind.TAKE, "50"), "FakeEconomy", "Loan was not permitted!");
        assertEquals(20, balance());

        economy.allowsDebt = true;
        assertDone("vault.done.take", run(MoneyKind.TAKE, "50"), "Alex", "$50.00", "$-30.00");
        assertDone("vault.done.set", run(MoneyKind.SET, "-5"), "Alex", "$-5.00", "$-5.00");
    }

    @Test
    void aBalanceBelowZeroCanBeRaised() throws Exception {
        has(-50);

        assertDone("vault.done.give", run(MoneyKind.GIVE, "20"), "Alex", "$20.00", "$-30.00");
    }

    @Test
    void largeAmountsAreAskedAboutFirst() throws Exception {
        has(100);
        confirmAbove = 1000;

        ActionResult.Failure<MoneyChanged> question = assertRefused("vault.error.confirm", run(MoneyKind.GIVE, "1000.01"),
                "Alex", "$100.00", "$1,100.01", "$1,000.00");
        assertEquals(true, question.metadata().get(ChangeMoneyAction.CONFIRM));
        assertEquals(100.0, question.metadata().get(ChangeMoneyAction.SEEN));
        assertEquals("$1,100.01", question.metadata().get(ChangeMoneyAction.AFTER));
        assertEquals(List.of(), economy.changes);

        assertDone("vault.done.give", run(MoneyKind.GIVE, "1000"), "Alex", "$1,000.00", "$1,100.00");
        assertDone("vault.done.give",
                run(MoneyChange.of(ALEX, MoneyKind.GIVE, new BigDecimal(5000), null, true)), "Alex", "$5,000.00", "$6,100.00");
        // What counts is how much changes.
        assertDone("vault.done.set", run(MoneyKind.SET, "6500"), "Alex", "$6,500.00", "$6,500.00");
        assertRefused("vault.error.confirm", run(MoneyKind.SET, "0"), "Alex", "$6,500.00", "$0.00", "$1,000.00");
    }

    @Test
    void aConfirmedBalanceIsOnlySetWhileItIsStillTheOneConfirmed() throws Exception {
        has(100);
        MoneyChange set = MoneyChange.of(ALEX, MoneyKind.SET, new BigDecimal(5000), null, false).confirmedAt(100.0);
        economy.balances.put(ALEX.id(), 250.0);

        assertRefused("vault.error.changed-meanwhile", run(set), "Alex", "$250.00");
        assertEquals(250, balance());

        // Giving is right at any balance.
        assertDone("vault.done.give", run(MoneyChange.of(ALEX, MoneyKind.GIVE, BigDecimal.TEN, null, false).confirmedAt(100.0)),
                "Alex", "$10.00", "$260.00");
    }

    @Test
    void withoutAnAccountNobodyHasConfirmedABalance() throws Exception {
        confirmAbove = 1000;
        economy.startingBalance = 100;
        MoneyChange set = MoneyChange.of(ALEX, MoneyKind.SET, new BigDecimal(5000), null, false);

        ActionResult.Failure<MoneyChanged> question = assertRefused("vault.error.confirm", run(set), "Alex", "$0.00", "$5,000.00", "$1,000.00");
        assertTrue(question.metadata().containsKey(ChangeMoneyAction.CONFIRM));

        // The account comes with 100, and that is no change by somebody else.
        assertDone("vault.done.set", run(set.confirmedAt((Double) question.metadata().get(ChangeMoneyAction.SEEN))),
                "Alex", "$5,000.00", "$5,000.00");
    }

    @Test
    void saysSoIfThereIsNothingToSet() throws Exception {
        has(100);

        assertRefused("vault.error.has-that", run(MoneyKind.SET, "100"), "Alex", "$100.00");
    }

    @Test
    void passesOnWhyTheEconomyPluginRefuses() throws Exception {
        has(100);
        economy.limit = 1000;
        economy.admitsLimit = true;

        assertRefused("vault.error.refused-because", run(MoneyKind.GIVE, "950"), "FakeEconomy", "User goes over maximum money limit!");
        assertEquals(100, balance());
    }

    @Test
    void noticesASuccessThatIsNone() throws Exception {
        has(100);
        economy.limit = 1000;

        ActionResult.Success<MoneyChanged> result =
                assertDone("vault.done.differently", run(MoneyKind.GIVE, "950"), "Alex", "$1,000.00", "$1,050.00");

        assertEquals("$1,050.00", result.value().expected().text());
        assertEquals("$1,000.00", result.value().after().text());
        assertTrue(server.log.getFirst().contains("a limit of that plugin?"), server.log.toString());
    }

    @Test
    void anAnswerThatIsMissingIsNoSuccess() throws Exception {
        has(100);
        plugin = new FakeEconomy() {
            @Override
            public boolean hasAccount(OfflinePlayer player) {
                return true;
            }

            @Override
            public double getBalance(OfflinePlayer player) {
                return 100;
            }

            @Override
            public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
                return null;
            }

            @Override
            public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
                return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "");
            }
        };

        assertRefused("vault.error.refused", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        assertRefused("vault.error.refused", run(MoneyKind.TAKE, "5"), "FakeEconomy");
    }

    @Test
    void anErrorBeforeAnythingChangedIsReportedAsThat() throws Exception {
        has(100);
        economy.beforeWriting = () -> {
            throw new IllegalStateException("no connection");
        };

        assertRefused("vault.error.failed", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        assertEquals(1, server.log.size());
    }

    @Test
    void anErrorAfterTheChangeIsStillAChange() throws Exception {
        has(100);
        economy.afterWriting = () -> {
            throw new IllegalStateException("could not tell the scoreboard");
        };

        assertDone("vault.done.give", run(MoneyKind.GIVE, "5"), "Alex", "$5.00", "$105.00");
    }

    @Test
    void whatStaffAreSentToTheConsoleForIsThere() throws Exception {
        has(100);
        timeout = Duration.ofMillis(200);
        CountDownLatch once = new CountDownLatch(1);
        economy.beforeReading = () -> awaitQuietly(once);
        assertRefused("vault.error.no-answer", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        once.countDown();

        Runnable error = () -> {
            throw new IllegalStateException("no connection");
        };
        economy.beforeReading = error;
        assertRefused("vault.error.failed", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        assertRefused("vault.error.failed", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        assertEquals(2, server.log.size(), server.log.toString()); // One for each kind of problem.

        economy.beforeReading = () -> { };
        run(MoneyKind.GIVE, "5");
        economy.beforeReading = error;
        assertRefused("vault.error.failed", run(MoneyKind.GIVE, "5"), "FakeEconomy");
        assertEquals(3, server.log.size(), server.log.toString());
    }

    @Test
    void aHangingEconomyPluginNeverReachesTheMainThread() throws Exception {
        has(100);
        timeout = Duration.ofMillis(200);
        CountDownLatch forever = new CountDownLatch(1);
        economy.beforeReading = () -> awaitQuietly(forever);

        assertRefused("vault.error.no-answer", run(MoneyKind.GIVE, "5"), "FakeEconomy");

        assertFalse(economy.readers.contains(TestServer.MAIN));
        assertEquals(List.of(), economy.changes);
        assertTrue(server.log.getFirst().contains("did not answer in time"), server.log.toString());
        forever.countDown();
    }

    @Test
    void respectsTheDecimalsOfTheCurrency() throws Exception {
        has(100);
        assertRefused("vault.error.too-many-decimals", run(MoneyKind.GIVE, "0.125"), "2");
        economy.decimals = 0;
        assertRefused("vault.error.whole-numbers", run(MoneyKind.GIVE, "0.5"), "0");
        assertDone("vault.done.give", run(MoneyKind.GIVE, "5.00"), "Alex", "$5.00", "$105.00");
        economy.decimals = -1; // "as many as you like"
        assertDone("vault.done.give", run(MoneyKind.GIVE, "0.125"), "Alex", "$0.13", "$105.13");
    }

    @Test
    void opensAnAccountToGiveButNotToTake() throws Exception {
        assertRefused("vault.error.no-account", run(MoneyKind.TAKE, "5"), "Alex");
        assertTrue(economy.balances.isEmpty());

        economy.startingBalance = 100;
        assertDone("vault.done.set", run(MoneyKind.SET, "30"), "Alex", "$30.00", "$30.00");
        assertEquals(List.of("withdraw 70.0"), economy.changes);
    }

    /** Somebody who has only ever been on another server of the network. */
    @Test
    void opensNoAccountForSomebodyWithoutAName() throws Exception {
        name = null;
        ByName byName = new ByName();
        plugin = byName;

        confirmAbove = 1; // It is said at once, not after the question.
        for (MoneyKind kind : MoneyKind.values()) {
            assertRefused("vault.error.no-account", run(kind, "5"), "Alex");
        }
        confirmAbove = 0;
        byName.goneOnTheMainThread = true;
        assertRefused("vault.error.no-account", run(MoneyKind.GIVE, "5"), "Alex");

        assertEquals(Map.of(), byName.accounts);
    }

    /** Keeps accounts by name, and thinks nothing of a name that is missing. */
    private static final class ByName extends FakeEconomy {

        final Map<String, Double> accounts = new HashMap<>();
        volatile boolean goneOnTheMainThread;

        @Override
        public boolean hasAccount(OfflinePlayer player) {
            return goneOnTheMainThread && !TestServer.onMainThread() || accounts.containsKey(String.valueOf(player.getName()));
        }

        @Override
        public boolean createPlayerAccount(OfflinePlayer player) {
            return accounts.putIfAbsent(String.valueOf(player.getName()), 0.0) == null;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return accounts.getOrDefault(String.valueOf(player.getName()), 0.0);
        }

        @Override
        public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
            accounts.merge(String.valueOf(player.getName()), amount, Double::sum);
            return new EconomyResponse(amount, getBalance(player), EconomyResponse.ResponseType.SUCCESS, null);
        }
    }

    @Test
    void paysNothingToAnEconomyPluginThatWasReplacedInTheMeantime() throws Exception {
        has(100);
        FakeEconomy reloaded = new FakeEconomy();
        reloaded.balances.put(ALEX.id(), 100.0);
        List<Runnable> meanwhile = List.of(
                () -> plugin = reloaded,
                () -> plugin = null,
                () -> economy.enabled = false,
                accounts::close);

        for (Runnable change : meanwhile) {
            plugin = economy;
            economy.enabled = true;
            economy.beforeReading = () -> {
                if (!TestServer.onMainThread()) {
                    change.run();
                }
            };
            assertRefused("vault.error.replaced", run(MoneyKind.GIVE, "5"));
        }

        assertEquals(List.of(), economy.changes);
        assertEquals(List.of(), reloaded.changes);
    }

    @Test
    void aBalanceThatIsNoNumberIsLeftAlone() throws Exception {
        has(Double.NaN);

        assertRefused("vault.error.failed", run(MoneyKind.SET, "5"), "FakeEconomy");
        assertEquals(List.of(), economy.changes);
    }

    @Test
    void withoutAnEconomyPluginThereIsNothingToChange() throws Exception {
        economy.enabled = false;
        assertRefused("vault.error.no-economy", run(MoneyKind.GIVE, "5"));
        plugin = null;
        assertRefused("vault.error.no-economy", run(MoneyKind.GIVE, "5"));
    }

    @Test
    void checksTheRequestBeforeTheEconomyPluginHearsOfIt() {
        assertEquals("vault.error.negative", problem(MoneyKind.GIVE, "-5", "why"));
        assertEquals("vault.error.negative", problem(MoneyKind.TAKE, "-5", "why"));
        assertEquals("vault.error.negative", problem(MoneyKind.SET, "-5", "why"));
        assertEquals("vault.error.zero", problem(MoneyKind.GIVE, "0", "why"));
        assertEquals("vault.error.zero", problem(MoneyKind.TAKE, "0.00", "why"));
        assertEquals("ok", problem(MoneyKind.SET, "0", null));
        assertEquals("vault.error.too-precise", problem(MoneyKind.SET, "1234567890.1234567", null));
        assertEquals("ok", problem(MoneyKind.GIVE, "999999999999999", null));
        assertEquals("vault.error.too-large", problem(MoneyKind.GIVE, "1000000000000000", null));
        assertEquals("vault.error.too-large", problem(MoneyKind.TAKE, "1E+39", null));

        debtAllowed = true;
        assertEquals("ok", problem(MoneyKind.SET, "-5", null));
        assertEquals("vault.error.negative", problem(MoneyKind.TAKE, "-5", null));

        reasonRequired = true;
        assertEquals("vault.error.reason-required", problem(MoneyKind.GIVE, "5", " "));
        assertEquals("ok", problem(MoneyKind.GIVE, "5", "event"));
    }

    // --- Helpers ----------------------------------------------------------------

    private String problem(MoneyKind kind, String amount, String reason) {
        return ChangeMoneyAction.validator(rules).validate(null, MoneyChange.of(ALEX, kind, new BigDecimal(amount), reason, false))
                .map(error -> error.messageKey().value()).orElse("ok");
    }

    private void has(double balance) {
        economy.balances.put(ALEX.id(), balance);
    }

    private double balance() {
        return economy.balances.get(ALEX.id());
    }

    private ActionResult<MoneyChanged> run(MoneyKind kind, String amount) throws Exception {
        return run(MoneyChange.of(ALEX, kind, new BigDecimal(amount), null, false));
    }

    private ActionResult<MoneyChanged> run(MoneyChange change) throws Exception {
        return TestServer.await(start(change));
    }

    private CompletableFuture<ActionResult<MoneyChanged>> start(MoneyChange change) {
        return new ChangeMoneyAction(change.kind(), accounts, rules, server, id -> TestServer.player(id, name), logger)
                .execute(null, change);
    }

    private static ActionResult.Success<MoneyChanged> assertDone(String key, ActionResult<MoneyChanged> result, Object... args) {
        ActionResult.Success<MoneyChanged> success = assertInstanceOf(ActionResult.Success.class, result, result.toString());
        assertEquals(key, success.messageKey().value());
        assertEquals(List.of(args), success.messageArgs());
        return success;
    }

    private static ActionResult.Failure<MoneyChanged> assertRefused(String key, ActionResult<MoneyChanged> result, Object... args) {
        ActionResult.Failure<MoneyChanged> failure = assertInstanceOf(ActionResult.Failure.class, result, result.toString());
        assertEquals(key, failure.messageKey().value());
        assertEquals(List.of(args), failure.messageArgs());
        return failure;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
