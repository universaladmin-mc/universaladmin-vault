package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.action.ActionContext;
import dev.universaladmin.action.ActionExecutor;
import dev.universaladmin.action.ActionRegistry;
import dev.universaladmin.action.ActionResult;
import dev.universaladmin.action.Actor;
import dev.universaladmin.action.Source;
import dev.universaladmin.audit.AuditEvent;
import dev.universaladmin.audit.AuditService;
import dev.universaladmin.core.PlayerRef;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Logger;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The way staff take: through UniversalAdmin's pipeline, which writes the audit log. No money moves without an entry there. */
class AuditLogTest {

    private static final PlayerRef ALEX = new PlayerRef(UUID.randomUUID(), "Alex");
    private static final ChangeMoneyAction.Rules RULES = new ChangeMoneyAction.Rules() {
        @Override
        public double confirmAbove() {
            return 0;
        }

        @Override
        public boolean debtAllowed() {
            return false;
        }

        @Override
        public boolean reasonRequired() {
            return false;
        }
    };

    private final TestServer server = new TestServer();
    private final Logger logger = server.logger();
    private final List<AuditEvent> entries = new CopyOnWriteArrayList<>();
    private boolean moved;
    private FormatError formatError;
    private final FakeEconomy economy = new FakeEconomy() {
        @Override
        public String format(double amount) {
            if (moved && formatError != null) {
                throw formatError;
            }
            return shortened ? String.format(Locale.ROOT, "$%.1fM", amount / 1e6) : super.format(amount);
        }
    };
    private boolean shortened;
    private final Accounts accounts = new Accounts(new VaultServices() {
        @Override
        public Optional<Economy> economy() {
            return Optional.of(economy);
        }

        @Override
        public Optional<Permission> permission() {
            return Optional.empty();
        }

        @Override
        public Optional<Chat> chat() {
            return Optional.empty();
        }
    }, server, () -> Duration.ofSeconds(10), logger);

    /** What a plugin throws that was built for another version of something. */
    private static final class FormatError extends NoSuchMethodError {
    }

    @BeforeEach
    void start() {
        economy.balances.put(ALEX.id(), 100.0);
    }

    @AfterEach
    void stop() {
        accounts.close();
        server.close();
    }

    @Test
    void hasTheBalancesTheEconomyPluginGave() throws Exception {
        assertDone("vault.done.give", run(MoneyKind.GIVE, "50.50"));

        AuditEvent entry = onlyEntry();
        assertEquals("Gave Alex $50.50", entry.summary());
        assertEquals("event", entry.reason());
        assertEquals("$100.00", entry.oldValue());
        assertEquals("$150.50", entry.newValue());
        assertEquals("$50.50", entry.metadata().get(VaultModule.AMOUNT_TEXT));
        assertEquals("50.5", entry.metadata().get(VaultModule.AMOUNT));
        assertEquals("FakeEconomy", entry.metadata().get("economy"));
        assertNull(entry.metadata().get("expected"));
    }

    @Test
    void hasThemAsNumbersToo() throws Exception {
        economy.balances.put(ALEX.id(), 1_249_999.0);
        economy.limit = 1_200_000;
        shortened = true;

        assertDone("vault.done.set", run(MoneyKind.SET, "1150001"));
        AuditEvent entry = onlyEntry();
        assertEquals("$1.2M -> $1.2M", entry.oldValue() + " -> " + entry.newValue());
        assertEquals("1249999", entry.metadata().get("before"));
        assertEquals("1150001", entry.metadata().get("after"));

        entries.clear();
        assertDone("vault.done.differently", run(MoneyKind.GIVE, "50000.5"));
        assertEquals("1200000", onlyEntry().metadata().get("after"));
        assertEquals("1200001.5", onlyEntry().metadata().get("expected"));
    }

    @Test
    void hasAChangeNobodyCanReadBack() throws Exception {
        economy.afterWriting = this::nothingCanBeReadAnyMore;

        assertDone("vault.error.unclear", run(MoneyKind.GIVE, "5000"));

        assertEquals(5100, economy.balances.get(ALEX.id()));
        assertUnclear();
        assertTrue(server.log.getFirst().contains("called it SUCCESS"), server.log.toString());
    }

    @Test
    void hasAChangeThatBrokeOffSomewhere() throws Exception {
        economy.beforeWriting = () -> {
            nothingCanBeReadAnyMore();
            throw new IllegalStateException("connection lost");
        };

        assertDone("vault.error.unclear", run(MoneyKind.GIVE, "5000"));

        assertUnclear();
    }

    @Test
    void doesNotMissAnythingAPluginThrowsAfterwards() throws Exception {
        List<Throwable> undeclared = List.of(new SQLException("disk full"), new AssertionError("scoreboard"), new NoClassDefFoundError("gone"));
        for (Throwable thrown : undeclared) {
            economy.balances.put(ALEX.id(), 100.0);
            entries.clear();
            economy.afterWriting = () -> AuditLogTest.<RuntimeException>sneak(thrown);

            assertDone("vault.done.give", run(MoneyKind.GIVE, "5000"));

            assertEquals("$5,100.00", onlyEntry().newValue());
        }
    }

    @Test
    void hasPlainNumbersIfThePluginCannotWriteThem() throws Exception {
        formatError = new FormatError();
        economy.afterWriting = () -> moved = true;

        assertDone("vault.done.give", run(MoneyKind.GIVE, "5000"));

        assertEquals("$100.00", onlyEntry().oldValue());
        assertEquals("5100", onlyEntry().newValue());
        assertEquals("Gave Alex 5000", onlyEntry().summary());
    }

    @Test
    void aServerThatIsOutOfMemoryFindsItInTheLog() throws Exception {
        economy.afterWriting = () -> {
            throw new OutOfMemoryError("heap");
        };

        ActionResult.Failure<MoneyChanged> failure = assertInstanceOf(ActionResult.Failure.class, run(MoneyKind.GIVE, "5000"));

        assertEquals(ActionResult.FailureReason.INTERNAL_ERROR, failure.reason());
        assertEquals("Nobody knows whether 'give 5000' has reached Alex: FakeEconomy threw an error. Before, it was 100.", server.log.getFirst());
    }

    @Test
    void doesNotHaveWhatWasRefused() throws Exception {
        assertInstanceOf(ActionResult.Failure.class, run(MoneyKind.TAKE, "500"));

        assertEquals(List.of(), entries);
    }

    // --- Helpers ----------------------------------------------------------------

    private void nothingCanBeReadAnyMore() {
        economy.beforeReading = () -> {
            throw new IllegalStateException("connection lost");
        };
    }

    private void assertUnclear() {
        assertEquals("$100.00", onlyEntry().oldValue());
        assertNull(onlyEntry().newValue());
        assertEquals("100", onlyEntry().metadata().get("before"));
        assertEquals("unclear", onlyEntry().metadata().get("after"));
    }

    private AuditEvent onlyEntry() {
        assertEquals(1, entries.size(), entries.toString());
        return entries.getFirst();
    }

    private static void assertDone(String key, ActionResult<MoneyChanged> result) {
        ActionResult.Success<MoneyChanged> success = assertInstanceOf(ActionResult.Success.class, result, result.toString());
        assertEquals(key, success.messageKey().value());
    }

    private ActionResult<MoneyChanged> run(MoneyKind kind, String amount) throws Exception {
        AuditService log = (AuditService) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {AuditService.class},
                (proxy, method, args) -> {
                    entries.add((AuditEvent) args[0]);
                    return CompletableFuture.completedFuture(null);
                });
        ActionRegistry registry = new ActionRegistry();
        registry.register(VaultModule.definition(
                new ChangeMoneyAction(kind, accounts, RULES, server, id -> TestServer.player(id, "Alex"), logger), kind, RULES, accounts));
        return TestServer.await(new ActionExecutor(registry, log, logger).execute(kind.action(),
                new ActionContext(Actor.console(), Source.COMMAND), MoneyChange.of(ALEX, kind, new BigDecimal(amount), "event", false)));
    }

    /** Throws what the compiler would not let through, as plugins written in Kotlin do. */
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> void sneak(Throwable thrown) throws E {
        throw (E) thrown;
    }
}
