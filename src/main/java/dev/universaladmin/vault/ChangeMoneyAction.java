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
import java.math.BigDecimal;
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
 * them. Staff and the audit log get the balance that is really there.
 */
final class ChangeMoneyAction implements Action<MoneyChange, MoneyChanged> {

    /** In a failure's metadata: the amount is large, ask staff and come back with {@link MoneyChange#confirmedAt} this balance. */
    static final String CONFIRM = "vault.confirm";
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
        if (!account && kind == MoneyKind.TAKE) {
            return refused("vault.error.no-account", name);
        }
        double balance = account ? balance(economy, player) : 0;
        Optional<ActionResult<MoneyChanged>> objection = objection(economy, change, balance);
        if (objection.isPresent()) {
            return objection;
        }
        BigDecimal difference = change.difference(balance);
        if (change.confirmed() || rules.confirmAbove() <= 0 || Math.abs(difference.doubleValue()) <= rules.confirmAbove()) {
            return Optional.empty();
        }
        String before = Accounts.format(economy, balance);
        String after = Accounts.format(economy, Amounts.exact(balance).add(difference).doubleValue());
        return Optional.of(ActionResult.failure(FailureReason.VALIDATION, (String) null, MessageKey.of("vault.error.confirm"),
                Map.of(CONFIRM, balance, BEFORE, before, AFTER, after),
                name, before, after, Accounts.format(economy, rules.confirmAbove())));
    }

    // --- Both ------------------------------------------------------------------

    /** What speaks against the change at this balance. Asked twice: it may be another one by the time it is changed. */
    private Optional<ActionResult<MoneyChanged>> objection(Economy economy, MoneyChange change, double balance) {
        String name = change.player().name();
        if (change.seen() != null && !Amounts.same(change.seen(), balance)) {
            return refused("vault.error.changed-meanwhile", name, Accounts.format(economy, balance));
        }
        BigDecimal difference = change.difference(balance);
        if (kind == MoneyKind.SET && Amounts.same(difference.doubleValue(), 0)) {
            return refused("vault.error.has-that", name, Accounts.format(economy, balance));
        }
        double after = Amounts.exact(balance).add(difference).doubleValue();
        if (difference.signum() < 0 && after < 0 && !Amounts.same(after, 0) && !rules.debtAllowed()) {
            return refused("vault.error.not-enough", name, Accounts.format(economy, balance));
        }
        return Optional.empty();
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
        double before;
        try {
            if (!Accounts.hasAccount(economy, player) && !economy.createPlayerAccount(player) && !economy.hasAccount(player)) {
                return this.<MoneyChanged>refusal("vault.error.no-account", change.player().name());
            }
            before = balance(economy, player);
            Optional<ActionResult<MoneyChanged>> objection = objection(economy, change, before);
            if (objection.isPresent()) {
                return objection.get();
            }
        } catch (RuntimeException | LinkageError e) {
            return notChanged(economy, e);
        }

        double difference = change.difference(before).doubleValue();
        EconomyResponse response = null;
        Throwable thrown = null;
        try {
            response = difference > 0
                    ? economy.depositPlayer(player, difference)
                    : economy.withdrawPlayer(player, everythingOr(-difference, before));
        } catch (RuntimeException | LinkageError e) {
            thrown = e;
        } finally {
            accounts.changed(player.getUniqueId());
        }
        return outcome(economy, player, change, before, before + difference, response, thrown);
    }

    /** Somebody with 0.7999999999999999 has 0.80 on every screen, and that can be taken from them. */
    private static double everythingOr(double amount, double balance) {
        return Amounts.same(amount, balance) ? balance : amount;
    }

    private ActionResult<MoneyChanged> outcome(Economy economy, OfflinePlayer player, MoneyChange change,
            double before, double expected, EconomyResponse response, Throwable thrown) {
        String name = change.player().name();
        boolean accepted = response != null && response.transactionSuccess();
        double tolerance;
        double after;
        try {
            tolerance = roundingOf(economy);
            after = balance(economy, player);
        } catch (RuntimeException | LinkageError e) {
            logger.log(Level.WARNING, Accounts.name(economy) + " could not say what " + name + " has after a change ("
                    + kind.word() + " " + Amounts.plain(change.amount()) + ")", thrown == null ? e : thrown);
            return refusal("vault.error.unclear", name);
        }
        if (accepted && Amounts.same(after, before) && Amounts.within(response.balance, expected, tolerance)) {
            after = response.balance; // It has the money, and writes it down a moment later.
        }
        if (!accepted && Amounts.same(after, before)) {
            if (thrown != null) {
                return notChanged(economy, thrown);
            }
            String why = response == null ? "" : Accounts.withoutColors(response.errorMessage);
            return why.isEmpty() ? refusal("vault.error.refused", Accounts.name(economy))
                    : refusal("vault.error.refused-because", Accounts.name(economy), why);
        }

        String afterText = Accounts.format(economy, after);
        boolean asExpected = Amounts.within(after, expected, tolerance);
        MoneyChanged changed = new MoneyChanged(Accounts.format(economy, before), afterText,
                asExpected ? null : Accounts.format(economy, expected), Accounts.name(economy));
        if (!asExpected) {
            logger.log(Level.WARNING, "After '" + kind.word() + " " + Amounts.plain(change.amount()) + "' " + name + " should have "
                    + expected + ", but " + changed.plugin() + " says " + after + " - a limit of that plugin?", thrown);
            return ActionResult.success(changed, MessageKey.of("vault.done.differently"), name, afterText, changed.expected());
        }
        return ActionResult.success(changed, MessageKey.of("vault.done." + kind.word()), name,
                Accounts.format(economy, change.amount().doubleValue()), afterText);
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
