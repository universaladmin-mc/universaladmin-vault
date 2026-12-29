package dev.universaladmin.vault;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Asks another plugin something on a thread of its own, and stops waiting when
 * the time is up.
 *
 * <p>Vault's methods answer in the thread that calls them, and what a plugin
 * does until it has the answer is its own business: read a file, ask a database
 * on another machine. So nothing is asked on the main thread. UniversalAdmin's
 * background threads are not the place either: a plugin that hangs would hold
 * them, and with them every other database query. These few threads can hang
 * without anybody noticing - then everybody else is told right away that there
 * is no answer instead of queueing up behind them.
 */
final class ProviderCalls implements AutoCloseable {

    private static final int THREADS = 2;
    private static final int WAITING = 50;

    private final ThreadPoolExecutor threads;
    private final Supplier<Duration> timeout;

    ProviderCalls(String name, Supplier<Duration> timeout) {
        AtomicInteger number = new AtomicInteger();
        this.threads = new ThreadPoolExecutor(THREADS, THREADS, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(WAITING), task -> {
            Thread thread = new Thread(task, "UniversalAdmin Vault - " + name + " " + number.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        this.threads.allowCoreThreadTimeOut(true);
        this.timeout = timeout;
    }

    /** Fails with a {@link TimeoutException} if there is no answer in time, otherwise with what {@code question} threw. */
    <T> CompletableFuture<T> ask(Supplier<T> question) {
        CompletableFuture<T> answer = new CompletableFuture<>();
        try {
            threads.execute(() -> {
                if (answer.isDone()) {
                    return; // Waited too long in the queue, nobody is interested any more.
                }
                try {
                    answer.complete(question.get());
                } catch (Throwable e) {
                    answer.completeExceptionally(e);
                }
            });
        } catch (RejectedExecutionException e) {
            answer.completeExceptionally(new TimeoutException("too many questions are waiting already"));
        }
        return answer.orTimeout(timeout.get().toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * Whoever is being asked may finish answering. Interrupting them would be worse than waiting: a plugin that is
     * reading its database file at that moment ({@code FileChannel}) finds it closed for good afterwards.
     */
    @Override
    public void close() {
        threads.shutdown();
        threads.getQueue().clear();
    }
}
