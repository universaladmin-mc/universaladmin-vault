package dev.universaladmin.vault;

import dev.universaladmin.scheduler.TaskScheduler;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.bukkit.OfflinePlayer;

/** A server's main thread, a log and players, without a server. */
final class TestServer implements TaskScheduler {

    static final String MAIN = "Server thread";

    final List<String> log = new ArrayList<>();
    private final ExecutorService main = Executors.newSingleThreadExecutor(task -> new Thread(task, MAIN));

    static boolean onMainThread() {
        return Thread.currentThread().getName().equals(MAIN);
    }

    /** @param name {@code null} for somebody who has never been on this server */
    static OfflinePlayer player(UUID id, String name) {
        return (OfflinePlayer) Proxy.newProxyInstance(TestServer.class.getClassLoader(), new Class<?>[] {OfflinePlayer.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getName" -> name;
                    case "hashCode" -> id.hashCode();
                    case "equals" -> proxy == args[0];
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }

    Logger logger() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                synchronized (log) {
                    log.add(record.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    @Override
    public <T> CompletableFuture<T> supplyAsync(Supplier<T> task) {
        return CompletableFuture.supplyAsync(task);
    }

    @Override
    public CompletableFuture<Void> runAsync(Runnable task) {
        return CompletableFuture.runAsync(task);
    }

    @Override
    public void runOnMainThread(Runnable task) {
        main.execute(task);
    }

    @Override
    public void close() {
        main.shutdownNow();
    }

    static <T> T await(CompletableFuture<T> future) throws Exception {
        return future.get(20, TimeUnit.SECONDS);
    }
}
