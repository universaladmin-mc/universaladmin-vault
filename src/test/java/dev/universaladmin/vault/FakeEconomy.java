package dev.universaladmin.vault;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.milkbowl.vault.economy.AbstractEconomy;
import net.milkbowl.vault.economy.EconomyResponse;
import net.milkbowl.vault.economy.EconomyResponse.ResponseType;
import org.bukkit.OfflinePlayer;

/**
 * An economy plugin of the usual kind: it reads a balance, changes it and
 * writes it back without locking anything. The switches make it behave like
 * the less usual kinds.
 */
class FakeEconomy extends AbstractEconomy {

    final Map<UUID, Double> balances = new ConcurrentHashMap<>();
    /** What was called to change something, with the thread it came from. */
    final List<String> changes = new CopyOnWriteArrayList<>();
    final List<String> readers = new CopyOnWriteArrayList<>();
    volatile boolean enabled = true;
    volatile boolean allowsDebt;
    volatile double startingBalance;
    volatile double limit = Double.MAX_VALUE;
    /** Whether going over the limit is refused, or quietly cut off and called a success. */
    volatile boolean admitsLimit;
    volatile int decimals = 2;
    volatile Runnable beforeReading = () -> { };
    volatile Runnable beforeComparing = () -> { };
    volatile Runnable beforeWriting = () -> { };
    volatile Runnable afterWriting = () -> { };

    private EconomyResponse change(OfflinePlayer player, double difference) {
        changes.add((difference < 0 ? "withdraw " : "deposit ") + Math.abs(difference) + (TestServer.onMainThread() ? "" : " off the main thread"));
        double balance = balances.getOrDefault(player.getUniqueId(), 0.0);
        beforeWriting.run();
        double after = balance + difference;
        if (difference < 0 && after < 0 && !allowsDebt) {
            return new EconomyResponse(0, balance, ResponseType.FAILURE, "\u00a7cLoan was not permitted!");
        }
        if (after > limit && admitsLimit) {
            return new EconomyResponse(0, balance, ResponseType.FAILURE, "User goes over maximum money limit!");
        }
        after = Math.min(after, limit);
        balances.put(player.getUniqueId(), after);
        afterWriting.run();
        return new EconomyResponse(Math.abs(difference), after, ResponseType.SUCCESS, null);
    }

    @Override
    public EconomyResponse depositPlayer(OfflinePlayer player, double amount) {
        return change(player, amount);
    }

    @Override
    public EconomyResponse withdrawPlayer(OfflinePlayer player, double amount) {
        return change(player, -amount);
    }

    @Override
    public double getBalance(OfflinePlayer player) {
        readers.add(Thread.currentThread().getName());
        beforeReading.run();
        // EssentialsX does the same: asking for a balance opens an account.
        return balances.computeIfAbsent(player.getUniqueId(), id -> startingBalance);
    }

    @Override
    public boolean has(OfflinePlayer player, double amount) {
        beforeComparing.run();
        return balances.getOrDefault(player.getUniqueId(), 0.0) >= amount;
    }

    @Override
    public boolean hasAccount(OfflinePlayer player) {
        if (player.getName() == null) {
            throw new NullPointerException("accounts are kept by name");
        }
        return balances.containsKey(player.getUniqueId());
    }

    @Override
    public boolean createPlayerAccount(OfflinePlayer player) {
        return balances.putIfAbsent(player.getUniqueId(), startingBalance) == null;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public String getName() {
        return "FakeEconomy";
    }

    @Override
    public int fractionalDigits() {
        return decimals;
    }

    @Override
    public String format(double amount) {
        return "\u00a7a$" + String.format(Locale.ROOT, "%,.2f", amount);
    }

    // --- By name: what nothing should use any more -----------------------------

    @Override
    public double getBalance(String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public double getBalance(String player, String world) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean hasAccount(String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean hasAccount(String player, String world) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean has(String player, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean has(String player, String world, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse withdrawPlayer(String player, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse withdrawPlayer(String player, String world, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse depositPlayer(String player, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse depositPlayer(String player, String world, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean createPlayerAccount(String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public boolean createPlayerAccount(String player, String world) {
        throw new UnsupportedOperationException();
    }

    @Override
    public String currencyNamePlural() {
        return "";
    }

    @Override
    public String currencyNameSingular() {
        return "";
    }

    @Override
    public boolean hasBankSupport() {
        return false;
    }

    @Override
    public EconomyResponse createBank(String name, String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse deleteBank(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse bankBalance(String name) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse bankHas(String name, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse bankWithdraw(String name, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse bankDeposit(String name, double amount) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse isBankOwner(String name, String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public EconomyResponse isBankMember(String name, String player) {
        throw new UnsupportedOperationException();
    }

    @Override
    public List<String> getBanks() {
        return List.of();
    }
}
