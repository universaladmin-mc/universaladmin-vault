package dev.universaladmin.vault;

import dev.universaladmin.scheduler.TaskScheduler;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.OfflinePlayer;

/**
 * Looks up balances and groups. Every answer comes within
 * {@code vault.timeout}, and one that is not there is an answer, too: the
 * futures of {@link #money} and {@link #groups} never fail.
 *
 * <p><b>Reading happens off the main thread</b>, see {@link ProviderCalls}. For
 * groups there is no choice: LuckPerms refuses to look up an offline player on
 * the main thread. An economy plugin that insists on the main thread instead
 * (it calls a synchronous event while answering) is asked there from then on.
 * Changing a balance is another matter, see {@link ChangeMoneyAction}.
 */
final class Accounts implements AutoCloseable {

    private static final Pattern COLOR_CODES = Pattern.compile("(?i)\u00a7[0-9a-fk-orx]");

    private final VaultServices services;
    private final TaskScheduler scheduler;
    private final Logger logger;
    private final ProviderCalls economyCalls;
    private final ProviderCalls permissionCalls;
    /** One question per player at a time, however many look at them. */
    private final Map<UUID, CompletableFuture<Money>> asked = new ConcurrentHashMap<>();
    /** Economy plugins (by class) that only answer on the main thread. */
    private final Set<String> mainThreadOnly = ConcurrentHashMap.newKeySet();
    /** What is in the log already, by plugin and kind of problem - it is written again once the plugin has worked in between. */
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    Accounts(VaultServices services, TaskScheduler scheduler, Supplier<Duration> timeout, Logger logger) {
        this.services = services;
        this.scheduler = scheduler;
        this.logger = logger;
        this.economyCalls = new ProviderCalls("economy", timeout);
        this.permissionCalls = new ProviderCalls("groups", timeout);
    }

    /** Empty after {@link #close}, too: an answer that comes later must not change anything any more. */
    Optional<Economy> economy() {
        return closed ? Optional.empty() : services.economy();
    }

    CompletableFuture<Money> money(OfflinePlayer player) {
        CompletableFuture<Money> running = asked.get(player.getUniqueId());
        if (running != null) {
            return running;
        }
        Optional<Economy> economy = services.economy();
        if (economy.isEmpty()) {
            return CompletableFuture.completedFuture(Money.unknown(Money.State.NO_PLUGIN));
        }
        CompletableFuture<Money> answer = ask(economy.get(), plugin -> read(plugin, player)).handle((money, error) -> {
            if (error == null) {
                return money;
            }
            return Money.unknown(report(name(economy.get()), error) ? Money.State.NO_ANSWER : Money.State.FAILED);
        });
        asked.put(player.getUniqueId(), answer);
        answer.whenComplete((money, error) -> asked.remove(player.getUniqueId(), answer));
        return answer;
    }

    /** The balance has changed: whoever asks from now on is not given an answer that was on its way before. */
    void changed(UUID player) {
        asked.remove(player);
    }

    private static Money read(Economy economy, OfflinePlayer player) {
        if (!economy.isEnabled()) {
            return Money.unknown(Money.State.NO_PLUGIN);
        }
        // Asked first: getBalance creates an account in some plugins (EssentialsX), and looking must not leave a trace.
        if (!hasAccount(economy, player)) {
            return Money.unknown(Money.State.NO_ACCOUNT);
        }
        double balance = economy.getBalance(player);
        if (!Double.isFinite(balance)) {
            throw new IllegalStateException("the balance is " + balance);
        }
        return Money.known(balance, format(economy, balance));
    }

    /**
     * Whether {@code economy} knows the player. Somebody who has only ever been on another server of the network has no
     * name here, and plugins that keep accounts by name throw at that - they have no account, and nothing is broken.
     */
    static boolean hasAccount(Economy economy, OfflinePlayer player) {
        try {
            return economy.hasAccount(player);
        } catch (RuntimeException e) {
            if (player.getName() == null) {
                return false;
            }
            throw e;
        }
    }

    /** Asks {@code economy} on a thread where it may take its time; fails if it throws or does not answer. */
    <T> CompletableFuture<T> ask(Economy economy, Function<Economy, T> question) {
        return answer(economy, question).whenComplete((answer, error) -> {
            if (error == null) {
                worksAgain(name(economy));
            }
        });
    }

    private <T> CompletableFuture<T> answer(Economy economy, Function<Economy, T> question) {
        String type = economy.getClass().getName();
        if (mainThreadOnly.contains(type)) {
            return scheduler.supplyOnMainThread(() -> question.apply(economy));
        }
        return economyCalls.ask(() -> question.apply(economy)).exceptionallyCompose(error -> {
            if (!insistsOnMainThread(cause(error))) {
                return CompletableFuture.failedFuture(cause(error));
            }
            mainThreadOnly.add(type);
            return scheduler.supplyOnMainThread(() -> question.apply(economy));
        });
    }

    /** Paper's "... may only be triggered synchronously" and "Asynchronous ...!". */
    private static boolean insistsOnMainThread(Throwable error) {
        return error instanceof IllegalStateException && error.getMessage() != null
                && error.getMessage().toLowerCase(Locale.ROOT).contains("synchronous");
    }

    /** @param world groups can be given out for single worlds: the one that counts */
    CompletableFuture<Groups> groups(OfflinePlayer player, String world) {
        Optional<Permission> permission = services.permission();
        if (permission.isEmpty()) {
            return CompletableFuture.completedFuture(Groups.unknown(Groups.State.NO_PLUGIN));
        }
        Optional<Chat> chat = services.chat();
        return permissionCalls.ask(() -> read(permission.get(), chat.orElse(null), player, world)).handle((groups, error) -> {
            if (error == null) {
                worksAgain(permission.get().getName());
                return groups;
            }
            return Groups.unknown(report(permission.get().getName(), error) ? Groups.State.NO_ANSWER : Groups.State.FAILED);
        });
    }

    private static Groups read(Permission permission, Chat chat, OfflinePlayer player, String world) {
        // Vault brings one of its own for servers without a permission plugin. It has no groups.
        if (!permission.isEnabled() || !permission.hasGroupSupport()) {
            return Groups.unknown(Groups.State.NO_PLUGIN);
        }
        if (player.getName() == null) {
            return Groups.unknown(Groups.State.NO_PLAYER);
        }
        String primary = permission.getPrimaryGroup(world, player);
        List<String> others = new ArrayList<>();
        String[] all = permission.getPlayerGroups(world, player);
        for (String group : all == null ? new String[0] : all) {
            if (group != null && !group.equalsIgnoreCase(primary) && !others.contains(group)) {
                others.add(group);
            }
        }
        if (primary == null || primary.isBlank()) {
            primary = others.isEmpty() ? null : others.removeFirst();
        }
        return new Groups(Groups.State.KNOWN, primary, List.copyOf(others), prefix(chat, player, world));
    }

    private static String prefix(Chat chat, OfflinePlayer player, String world) {
        if (chat == null) {
            return null;
        }
        try {
            String prefix = chat.getPlayerPrefix(world, player);
            return prefix == null || prefix.isBlank() ? null : prefix;
        } catch (RuntimeException e) {
            return null; // The group is worth showing without it.
        }
    }

    /** {@code amount} as the economy plugin writes it, a plain number if there is none (any more). */
    String text(BigDecimal amount) {
        return economy().map(economy -> format(economy, amount.doubleValue())).orElseGet(() -> Amounts.plain(amount));
    }

    /** {@code amount} as {@code economy} writes it, without its colours. Never fails: the amount may have changed already. */
    static String format(Economy economy, double amount) {
        String plain = withoutColors(textOrNull(() -> economy.format(amount))); // A plain number is still an answer.
        return plain.isEmpty() ? Amounts.plain(Amounts.exact(amount)) : plain;
    }

    static String withoutColors(String text) {
        return text == null ? "" : COLOR_CODES.matcher(text).replaceAll("").strip();
    }

    static String name(Economy economy) {
        String name = textOrNull(economy::getName);
        return name == null || name.isBlank() ? "The economy plugin" : name;
    }

    /** What {@code text} says, {@code null} if it throws anything - also what it does not declare, as Kotlin plugins may. */
    private static String textOrNull(Supplier<String> text) {
        try {
            return text.get();
        } catch (VirtualMachineError e) {
            throw e;
        } catch (Throwable e) {
            return null;
        }
    }

    /**
     * Writes to the log what is wrong with {@code plugin}, once and not at every look: the menus point there.
     *
     * @return whether it did not answer in time - otherwise it threw an error
     */
    boolean report(String plugin, Throwable error) {
        Throwable cause = cause(error);
        boolean noAnswer = cause instanceof TimeoutException;
        if (reported.add(plugin + (noAnswer ? " is silent" : " is broken"))) {
            if (noAnswer) {
                logger.warning(plugin + " did not answer in time (vault.timeout). Balances and groups are not shown until it does. "
                        + "If it uses a database, check the connection.");
            } else {
                logger.log(Level.WARNING, plugin + " threw an error when it was asked about a player. "
                        + "That is a problem of " + plugin + " - further ones are not logged until it works again.", cause);
            }
        }
        return noAnswer;
    }

    private void worksAgain(String plugin) {
        reported.removeIf(problem -> problem.startsWith(plugin));
    }

    static Throwable cause(Throwable error) {
        return error instanceof CompletionException && error.getCause() != null ? error.getCause() : error;
    }

    @Override
    public void close() {
        closed = true;
        economyCalls.close();
        permissionCalls.close();
    }
}
