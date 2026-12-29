package dev.universaladmin.vault;

import dev.universaladmin.action.Action;
import dev.universaladmin.action.ActionContext;
import dev.universaladmin.action.ActionId;
import dev.universaladmin.action.ActionResult;
import dev.universaladmin.action.ActionResult.FailureReason;
import dev.universaladmin.action.ActionValidator;
import dev.universaladmin.action.ValidationError;
import dev.universaladmin.localization.MessageKey;
import dev.universaladmin.scheduler.TaskScheduler;
import dev.universaladmin.vault.MoneyChanged.Balance;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;

/**
 * Gives, takes or sets money, in two steps:
 *
 * <ol>
 *   <li><b>Off the main thread</b> the economy plugin is asked about the
 *       account, and everything that speaks against the change is said there. A
 *       plugin that hangs or is broken shows itself here, where that stops
 *       nobody, and nothing has changed yet. One that reads accounts from a
 *       file or a database has this one in memory afterwards.
 *   <li><b>On the main thread</b> the balance is read again and changed, all in
 *       one go. Economy plugins expect their changes there: shops, votes and
 *       jobs make theirs on the main thread, and most plugins read a balance,
 *       add to it and write it back without locking anything. A deposit from
 *       another thread at the same moment would undo one of the two - money
 *       gone without a trace. One after the other nothing is lost, neither
 *       between two staff members nor between staff and a shop.
 * </ol>
 *
 * <p>Vault cannot set a balance, only add to it and take from it. Setting is
 * therefore adding or taking the difference, which is only right if nothing
 * happens in between - another reason for the second step.
 *
 * <p>The answer of the economy plugin is checked, and so is the balance
 * afterwards: there are plugins that report a success although a limit stopped
 * them. Staff and the audit log get the balance that is really there - or that
 * nobody knows it, if the plugin breaks off in the middle.
 */
final class ChangeMoneyAction implements Action<MoneyChange, MoneyChanged> {

    /** In a failure's metadata: the amount is large, ask staff and come back with {@link MoneyChange#confirmedAt}. */
    static final String CONFIRM = "vault.confirm";
    /** With {@link #CONFIRM}: the balance staff are shown, as a number. Missing if the player has no account yet. */
    static final String SEEN = "vault.seen";
    /** With {@link #CONFIRM}: the balance before and after, as text. */
    static final String BEFORE = "vault.before";
    static final String AFTER = "vault.after";

    private static final MessageKey NO_ECONOMY = MessageKey.of("vault.error.no-economy");

    /** What the settings say right now. */
    interface Rules {
        /** More than this at once has to be confirmed; 0 for never. */
        double confirmAbove();

        boolean debtAllowed();

        boolean reasonRequired();
    }

    private final MoneyKind kind;
    private final Accounts accounts;
    private final Rules rules;
    private final TaskScheduler scheduler;
    private final Function<UUID, OfflinePlayer> players;
    private final Logger logger;

    ChangeMoneyAction(MoneyKind kind, Accounts accounts, Rules rules, TaskScheduler scheduler,
            Function<UUID, OfflinePlayer> players, Logger logger) {
        this.kind = kind;
        this.accounts = accounts;
        this.rules = rules;
        this.scheduler = scheduler;
        this.players = players;
        this.logger = logger;
    }

    @Override
    public ActionId id() {
        return kind.action();
    }

    /** What is wrong with the request itself, whatever the balance is. */
    static ActionValidator<MoneyChange> validator(Rules rules) {
        return (context, change) -> {
            boolean mayBeNegative = change.kind() == MoneyKind.SET && rules.debtAllowed();
            if (change.amount().signum() < 0 && !mayBeNegative) {
                return invalid("vault.error.negative");
            }
            if (change.amount().signum() == 0 && change.kind() != MoneyKind.SET) {
                return invalid("vault.error.zero");
            }
            if (Amounts.tooLarge(change.amount())) {
                return invalid("vault.error.too-large");
            }
            if (Amounts.tooPrecise(change.amount())) {
                return invalid("vault.error.too-precise");
            }
            return rules.reasonRequired() && change.reason() == null ? invalid("vault.error.reason-required") : Optional.empty();
        };
    }

    private static Optional<ValidationError> invalid(String key) {
        return Optional.of(ValidationError.of(FailureReason.VALIDATION, MessageKey.of(key)));
    }

    @Override
    public CompletableFuture<ActionResult<MoneyChanged>> execute(ActionContext context, MoneyChange change) {
        Optional<Economy> found = accounts.economy();
        if (found.isEmpty()) {
            return CompletableFuture.completedFuture(ActionResult.failure(FailureReason.FEATURE_DISABLED, NO_ECONOMY));
        }
        Economy economy = found.get();
        return scheduler.supplyOnMainThread(() -> players.apply(change.player().id()))
                .thenCompose(player -> accounts.ask(economy, asked -> check(asked, player, change))
                        .exceptionally(error -> Optional.of(notChanged(economy, error)))
                        .thenCompose(objection -> objection.isPresent()
                                ? CompletableFuture.completedFuture(objection.get())
                                : scheduler.supplyOnMainThread(() -> change(economy, player, change))));
    }

    // --- Off the main thread ---------------------------------------------------

    private Optional<ActionResult<MoneyChanged>> check(Economy economy, OfflinePlayer player, MoneyChange change) {
        if (!economy.isEnabled()) {
            return Optional.of(ActionResult.failure(FailureReason.FEATURE_DISABLED, NO_ECONOMY));
        }
        int decimals = economy.fractionalDigits();
        if (decimals >= 0 && Amounts.decimals(change.amount()) > decimals) {
            return refused(decimals == 0 ? "vault.error.whole-numbers" : "vault.error.too-many-decimals", String.valueOf(decimals));
        }
        String name = change.player().name();
        boolean account = Accounts.hasAccount(economy, player);
        if (!account && (kind == MoneyKind.TAKE || !canOpenAccount(player))) {
            return refused("vault.error.no-account", name);
        }
        double balance = account ? balance(economy, player) : 0;
        Optional<ActionResult<MoneyChanged>> objection = objection(economy, change, balance);
        if (objection.isPresent()) {
            return objection;
        }
        double limit = rules.confirmAbove();
        double difference = Math.abs(change.difference(balance));
        if (change.confirmed() || limit <= 0 || difference <= limit || Amounts.same(difference, limit)) {
            return Optional.empty();
        }
        String before = Accounts.format(economy, balance);
        String after = Accounts.format(economy, change.expected(balance));
        Map<String, Object> question = new HashMap<>(Map.of(CONFIRM, true, BEFORE, before, AFTER, after));
        if (account) {
            question.put(SEEN, balance);
        }
        return Optional.of(ActionResult.failure(FailureReason.VALIDATION, (String) null, MessageKey.of("vault.error.confirm"),
                question, name, before, after, Accounts.format(economy, limit)));
    }

    // --- Both ------------------------------------------------------------------

    /** What speaks against the change at this balance. Asked twice: it may be another one by the time it is changed. */
    private Optional<ActionResult<MoneyChanged>> objection(Economy economy, MoneyChange change, double balance) {
        String name = change.player().name();
        if (change.seen() != null && !Amounts.same(change.seen(), balance)) {
            return refused("vault.error.changed-meanwhile", name, Accounts.format(economy, balance));
        }
        if (kind == MoneyKind.SET && Amounts.same(change.expected(balance), balance)) {
            return refused("vault.error.has-that", name, Accounts.format(economy, balance));
        }
        if (change.difference(balance) < 0 && change.expected(balance) < 0 && !rules.debtAllowed()) {
            return refused("vault.error.not-enough", name, Accounts.format(economy, balance));
        }
        return Optional.empty();
    }

    /** An economy plugin that keeps accounts by name would open one for "null", and pay the money into that. */
    private static boolean canOpenAccount(OfflinePlayer player) {
        return player.getName() != null;
    }

    private static double balance(Economy economy, OfflinePlayer player) {
        double balance = economy.getBalance(player);
        if (!Double.isFinite(balance)) {
            throw new IllegalStateException("the balance is " + balance);
        }
        return balance;
    }

    // --- On the main thread ----------------------------------------------------

    private ActionResult<MoneyChanged> change(Economy economy, OfflinePlayer player, MoneyChange change) {
        Balance before;
        double rounding;
        double difference;
        try {
            // Reloaded since it was asked: money for the old one ends up in accounts nobody saves any more.
            if (accounts.economy().orElse(null) != economy || !economy.isEnabled()) {
                return refusal("vault.error.replaced");
            }
            if (!Accounts.hasAccount(economy, player)
                    && !(canOpenAccount(player) && (economy.createPlayerAccount(player) || economy.hasAccount(player)))) {
                return refusal("vault.error.no-account", change.player().name());
            }
            before = Balance.of(economy, balance(economy, player));
            rounding = roundingOf(economy);
            Optional<ActionResult<MoneyChanged>> objection = objection(economy, change, before.amount());
            if (objection.isPresent()) {
                return objection.get();
            }
            difference = change.difference(before.amount());
            if (difference < 0 && !has(economy, player, before.amount())) {
                difference = change.difference(Math.nextDown(before.amount()));
            }
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            return notChanged(economy, e);
        }

        // From here on the money may have moved, whatever is thrown: nothing gets past the audit log.
        EconomyResponse response = null;
        Throwable thrown = null;
        try {
            response = difference > 0 ? economy.depositPlayer(player, difference) : economy.withdrawPlayer(player, -difference);
        } catch (Throwable e) {
            thrown = e;
        }
        accounts.changed(player.getUniqueId());
        if (thrown instanceof VirtualMachineError) {
            return unclear(economy, change, before, response, thrown);
        }
        try {
            return outcome(economy, player, change, before, rounding, response, thrown);
        } catch (Throwable e) {
            return unclear(economy, change, before, response, thrown == null || e instanceof VirtualMachineError ? e : thrown);
        }
    }

    /**
     * Whether the balance is really there: EssentialsX keeps more decimals than a double has, so it may own a hair less
     * than it says, and refuses to take all of that. What is left over then is less than any plugin shows.
     */
    private static boolean has(Economy economy, OfflinePlayer player, double balance) {
        try {
            return economy.has(player, balance);
        } catch (RuntimeException | LinkageError e) {
            return true; // Nothing needs this answer. If the plugin is broken, the change itself shows it.
        }
    }

    private ActionResult<MoneyChanged> outcome(Economy economy, OfflinePlayer player, MoneyChange change,
            Balance before, double rounding, EconomyResponse response, Throwable thrown) {
        String name = change.player().name();
        boolean accepted = response != null && response.transactionSuccess();
        double expected = change.expected(before.amount());
        double after = balance(economy, player);
        if (accepted && Amounts.same(after, before.amount()) && Amounts.within(response.balance, expected, rounding)) {
            after = response.balance; // It has the money, and writes it down a moment later.
        }
        if (!accepted && Amounts.same(after, before.amount())) {
            if (thrown != null) {
                return notChanged(economy, thrown);
            }
            String why = response == null ? "" : Accounts.withoutColors(response.errorMessage);
            return why.isEmpty() ? refusal("vault.error.refused", Accounts.name(economy))
                    : refusal("vault.error.refused-because", Accounts.name(economy), why);
        }

        Balance now = Balance.of(economy, after);
        if (!Amounts.within(after, expected, rounding)) {
            MoneyChanged changed = new MoneyChanged(before, now, Balance.of(economy, expected), Accounts.name(economy));
            logger.log(Level.WARNING, "After '" + asked(change) + "' " + name + " should have " + expected + ", but "
                    + changed.plugin() + " says " + after + " - a limit of that plugin?", thrown);
            return ActionResult.success(changed, MessageKey.of("vault.done.differently"), name, now.text(), changed.expected().text());
        }
        return ActionResult.success(new MoneyChanged(before, now, null, Accounts.name(economy)),
                MessageKey.of("vault.done." + kind.word()), name, Accounts.format(economy, change.amount().doubleValue()), now.text());
    }

    /**
     * The economy plugin cannot say what the player has now. For the audit log that is a change: an entry too many can
     * be looked into, money without an entry cannot. A server that is out of memory has to know, so that error goes on.
     */
    private ActionResult<MoneyChanged> unclear(Economy economy, MoneyChange change, Balance before, EconomyResponse response, Throwable error) {
        String name = change.player().name();
        logger.log(Level.WARNING, "Nobody knows whether '" + asked(change) + "' has reached " + name + ": " + Accounts.name(economy)
                + (response == null ? " threw an error" : " called it " + response.type + ", but cannot say what is there now")
                + ". Before, it was " + before.plain() + ".", error);
        if (error instanceof VirtualMachineError outOfMemory) {
            throw outOfMemory;
        }
        return ActionResult.success(new MoneyChanged(before, null, null, Accounts.name(economy)), MessageKey.of("vault.error.unclear"), name);
    }

    private String asked(MoneyChange change) {
        return kind.word() + " " + Amounts.plain(change.amount());
    }

    /** Half of the smallest amount there is: as much as a rounding economy plugin may be off. */
    private static double roundingOf(Economy economy) {
        int decimals = economy.fractionalDigits();
        return decimals < 0 ? 0.005 : 0.5 * Math.pow(10, -decimals);
    }

    // --- Answers ---------------------------------------------------------------

    /** The economy plugin threw an error or did not answer, before anything was changed. */
    private ActionResult<MoneyChanged> notChanged(Economy economy, Throwable error) {
        boolean noAnswer = Accounts.cause(error) instanceof TimeoutException;
        accounts.report(Accounts.name(economy), error);
        return refusal(noAnswer ? "vault.error.no-answer" : "vault.error.failed", Accounts.name(economy));
    }

    private static Optional<ActionResult<MoneyChanged>> refused(String key, Object... args) {
        return Optional.of(refusal(key, args));
    }

    private static <R> ActionResult<R> refusal(String key, Object... args) {
        return ActionResult.failure(FailureReason.CONFLICT, MessageKey.of(key), args);
    }
}
