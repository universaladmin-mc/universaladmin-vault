package dev.universaladmin.vault;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.universaladmin.core.PlayerRef;
import dev.universaladmin.status.Nicks;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AccountsTest {

    private static final UUID ALEX = UUID.randomUUID();
    private static final OfflinePlayer PLAYER = TestServer.player(ALEX, "Alex");

    @TempDir
    private Path folder;

    private final TestServer server = new TestServer();
    private final FakeEconomy economy = new FakeEconomy();
    private Economy plugin = economy;
    private Permission permission;
    private Chat chat;
    private Duration timeout = Duration.ofSeconds(10);
    private final Accounts accounts = new Accounts(new VaultServices() {
        @Override
        public Optional<Economy> economy() {
            return Optional.ofNullable(plugin);
        }

        @Override
        public Optional<Permission> permission() {
            return Optional.ofNullable(permission);
        }

        @Override
        public Optional<Chat> chat() {
            return Optional.ofNullable(chat);
        }
    }, server, () -> timeout, server.logger());

    @AfterEach
    void stop() {
        accounts.close();
        server.close();
    }

    @Test
    void readsABalanceWithoutTheColoursOfThePlugin() throws Exception {
        economy.balances.put(ALEX, 1234.5);

        assertEquals(Money.known(1234.5, "$1,234.50"), money());
    }

    @Test
    void lookingOpensNoAccount() throws Exception {
        assertEquals(Money.State.NO_ACCOUNT, money().state());
        assertTrue(economy.balances.isEmpty());
        assertTrue(economy.readers.isEmpty());
    }

    @Test
    void somebodyWithoutANameHereHasNoAccountAndIsNoError() throws Exception {
        OfflinePlayer neverHere = TestServer.player(UUID.randomUUID(), null);

        assertEquals(Money.State.NO_ACCOUNT, TestServer.await(accounts.money(neverHere)).state());
        permission = new FakePermission();
        assertEquals(Groups.State.NO_PLAYER, TestServer.await(accounts.groups(neverHere, null)).state());
        assertEquals(List.of(), server.log);
    }

    @Test
    void saysWhyThereIsNoBalance() throws Exception {
        economy.balances.put(ALEX, 1.0);
        economy.enabled = false;
        assertEquals(Money.State.NO_PLUGIN, money().state());
        plugin = null;
        assertEquals(Money.State.NO_PLUGIN, money().state());

        plugin = economy;
        economy.enabled = true;
        economy.beforeReading = () -> {
            throw new NoClassDefFoundError("gone");
        };
        assertEquals(Money.State.FAILED, money().state());
        assertEquals(Money.State.FAILED, money().state());
        assertEquals(1, server.log.size(), "one line in the log, not one per look");

        economy.beforeReading = () -> { };
        assertEquals(Money.State.KNOWN, money().state());
        economy.balances.put(ALEX, Double.POSITIVE_INFINITY);
        assertEquals(Money.State.FAILED, money().state());
        assertEquals(2, server.log.size(), "it had worked in between");
    }

    @Test
    void aHangingPluginMakesNobodyWaitLongerThanTheTimeLimit() throws Exception {
        timeout = Duration.ofMillis(200);
        CountDownLatch forever = new CountDownLatch(1);
        FakeEconomy hanging = new FakeEconomy() {
            @Override
            public boolean hasAccount(OfflinePlayer player) {
                try {
                    forever.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }
        };
        plugin = hanging;

        long start = System.nanoTime();
        List<CompletableFuture<Money>> many = IntStream.range(0, 100)
                .mapToObj(i -> accounts.money(TestServer.player(UUID.randomUUID(), "Player" + i))).toList();
        for (CompletableFuture<Money> answer : many) {
            assertEquals(Money.State.NO_ANSWER, TestServer.await(answer).state());
        }

        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(3)) < 0);
        // Groups have threads of their own.
        permission = new FakePermission();
        assertEquals("admin", TestServer.await(accounts.groups(PLAYER, "world")).primary());
        forever.countDown();
    }

    @Test
    void asksOncePerPlayerHoweverManyLook() throws Exception {
        economy.balances.put(ALEX, 5.0);
        CountDownLatch go = new CountDownLatch(1);
        economy.beforeReading = () -> {
            try {
                go.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        CompletableFuture<Money> first = accounts.money(PLAYER);
        CompletableFuture<Money> second = accounts.money(PLAYER);
        assertSame(first, second);
        // After a change the answer on its way is an old one.
        accounts.changed(ALEX);
        CompletableFuture<Money> third = accounts.money(PLAYER);
        go.countDown();

        assertEquals("$5.00", TestServer.await(third).text());
        TestServer.await(first);
        assertEquals(2, economy.readers.size());
    }

    @Test
    void switchingOffDoesNotCloseTheFileAPluginIsReading() throws Exception {
        Path file = Files.write(folder.resolve("accounts.db"), new byte[64]);
        CountDownLatch reading = new CountDownLatch(2);
        AtomicBoolean goOn = new AtomicBoolean(true);
        try (FileChannel database = FileChannel.open(file)) {
            economy.balances.put(ALEX, 5.0);
            economy.beforeReading = () -> {
                reading.countDown();
                while (goOn.get()) {
                    read(database);
                }
            };
            CompletableFuture<Money> answer = accounts.money(PLAYER);
            UUID other = UUID.randomUUID();
            economy.balances.put(other, 6.0);
            accounts.money(TestServer.player(other, "Other"));
            UUID waiting = UUID.randomUUID();
            economy.balances.put(waiting, 7.0);
            accounts.money(TestServer.player(waiting, "Waiting"));
            reading.await();

            accounts.close();
            Thread.sleep(50);
            goOn.set(false);

            assertEquals("$5.00", TestServer.await(answer).text());
            assertTrue(database.isOpen(), "an interrupted thread closes the channel it reads from, for everybody");
            Thread.sleep(50);
            assertEquals(2, economy.readers.size(), "whoever was still waiting is not asked any more");
        }
    }

    private static void read(FileChannel database) {
        try {
            database.read(ByteBuffer.allocate(8), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void aPluginThatInsistsOnTheMainThreadIsAskedThere() throws Exception {
        economy.balances.put(ALEX, 5.0);
        economy.beforeReading = () -> {
            if (!TestServer.onMainThread()) {
                throw new IllegalStateException("BalanceLookupEvent may only be triggered synchronously.");
            }
        };

        assertEquals("$5.00", money().text());
        assertEquals("$5.00", money().text());

        assertEquals(List.of(TestServer.MAIN, TestServer.MAIN), economy.readers.subList(1, 3), "the second time at once");
        assertEquals(List.of(), server.log);
    }

    @Test
    void readsGroupsAndPrefix() throws Exception {
        permission = new FakePermission();
        chat = prefix("&c[Admin] ");

        assertEquals(new Groups(Groups.State.KNOWN, "admin", List.of("builder", "vip"), "&c[Admin] "), groups());
    }

    @Test
    void somebodyHiddenIsLookedUpLikeSomebodyOffline() {
        Player boss = player("Boss", "nether", true, false);
        PlayerRef asBoss = new PlayerRef(UUID.randomUUID(), "Boss");
        String offline = MoneyGui.world(player("Helper", "world", false, false), null, asBoss, Optional.empty(), "world");

        assertEquals("nether", MoneyGui.world(player("Admin", "world", true, false), boss, asBoss, Optional.empty(), "world"));
        assertEquals("nether", MoneyGui.world(null, boss, asBoss, Optional.empty(), "world"), "the console sees everybody");
        assertEquals("world", offline);
        assertEquals(offline, MoneyGui.world(player("Helper", "world", false, false), boss, asBoss, Optional.empty(), "world"));
    }

    /** By the name everybody sees they are here, by the one behind it they are not. */
    @Test
    void soIsSomebodyCalledByTheNameBehindTheirNick() {
        Player boss = player("Falke", "nether", true, false);
        PlayerRef asBoss = new PlayerRef(UUID.randomUUID(), "Boss");
        PlayerRef asFalke = new PlayerRef(asBoss.id(), "Falke");
        Optional<Nicks.Nick> nick = Optional.of(new Nicks.Nick(asBoss.id(), "Falke", "Boss", null, null));
        Player helper = player("Helper", "world", true, false);

        assertEquals("world", MoneyGui.world(helper, boss, asBoss, nick, "world"));
        assertEquals("nether", MoneyGui.world(helper, boss, asFalke, nick, "world"));
        assertEquals("nether", MoneyGui.world(player("Admin", "world", true, true), boss, asBoss, nick, "world"));
        assertEquals("nether", MoneyGui.world(boss, boss, asBoss, nick, "world"), "it is themselves");
        assertEquals("nether", MoneyGui.world(null, boss, asBoss, nick, "world"), "the console sees everybody");
    }

    private static Player player(String name, String world, boolean seesOthers, boolean seesNames) {
        World in = (World) Proxy.newProxyInstance(AccountsTest.class.getClassLoader(), new Class<?>[] {World.class}, (proxy, method, args) -> world);
        return (Player) Proxy.newProxyInstance(AccountsTest.class.getClassLoader(), new Class<?>[] {Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getWorld" -> in;
                    case "canSee" -> seesOthers;
                    case "hasPermission" -> seesNames && args[0].equals("universaladmin.nick.see");
                    case "equals" -> proxy == args[0];
                    case "toString" -> name;
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    void groupsAreWorthShowingWithoutAPrefix() throws Exception {
        permission = new FakePermission();
        assertNull(groups().prefix());

        chat = prefix("  ");
        assertNull(groups().prefix());

        chat = prefix(null);
        assertEquals("admin", groups().primary());
        assertNull(groups().prefix());
    }

    @Test
    void withoutAPermissionPluginWithGroupsThereAreNone() throws Exception {
        assertEquals(Groups.State.NO_PLUGIN, groups().state());

        FakePermission superPerms = new FakePermission();
        superPerms.groups = false;
        permission = superPerms;
        assertEquals(Groups.State.NO_PLUGIN, groups().state());
    }

    @Test
    void somebodyWithoutAMainGroupIsShownWithTheOthers() throws Exception {
        FakePermission without = new FakePermission();
        without.primary = null;
        permission = without;

        assertEquals("builder", groups().primary());
        assertEquals(List.of("Admin", "vip"), groups().others());
    }

    // --- Helpers ----------------------------------------------------------------

    private Money money() throws Exception {
        return TestServer.await(accounts.money(PLAYER));
    }

    private Groups groups() throws Exception {
        return TestServer.await(accounts.groups(PLAYER, "world"));
    }

    /** A chat plugin that knows a prefix; {@code null} for one that throws. */
    private Chat prefix(String prefix) {
        return new FakeChat(new FakePermission(), prefix);
    }

    static class FakePermission extends Permission {

        boolean groups = true;
        String primary = "admin";

        @Override
        public String getName() {
            return "FakePermission";
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public boolean hasSuperPermsCompat() {
            return true;
        }

        @Override
        public boolean hasGroupSupport() {
            return groups;
        }

        @Override
        public String getPrimaryGroup(String world, OfflinePlayer player) {
            return primary;
        }

        @Override
        public String[] getPlayerGroups(String world, OfflinePlayer player) {
            return new String[] {"builder", "Admin", "vip", null, "vip"};
        }

        @Override
        public boolean playerHas(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerAdd(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean playerRemove(String world, String player, String permission) {
            return false;
        }

        @Override
        public boolean groupHas(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean groupAdd(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean groupRemove(String world, String group, String permission) {
            return false;
        }

        @Override
        public boolean playerInGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerAddGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public boolean playerRemoveGroup(String world, String player, String group) {
            return false;
        }

        @Override
        public String[] getPlayerGroups(String world, String player) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String getPrimaryGroup(String world, String player) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String[] getGroups() {
            return new String[0];
        }
    }
}
