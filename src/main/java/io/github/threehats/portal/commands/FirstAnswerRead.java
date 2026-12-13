package io.github.threehats.portal.commands;

import io.github.threehats.portal.relay.FoundryRelayClient;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * A relay read with a time limit, for a control that must open a form as its first answer.
 *
 * <p>Discord takes a modal only as the first answer to an interaction, and gives that answer
 * 3 seconds. A control that fills a select of its form from the relay cannot acknowledge
 * first. The read therefore runs on a worker thread, and the control waits for
 * {@link #WAIT_MILLIS} at most. A read that is late continues, thus a feed with a store has
 * the list for the next click.
 *
 * <p>All guilds share the worker threads. Three limits keep a relay that does not answer away
 * from the other guilds: each GET of a read ends after {@link #CALL_TIMEOUT}, one guild has
 * {@link #READS_PER_GUILD} reads at most at one time, and {@link #WAITING_READS} reads at most
 * wait for a thread. A read above a limit does not start, and its control gets the fallback.
 *
 * <p>A worker thread has no request context. The read must call the relay only, and must not
 * read the database.
 */
@ApplicationScoped
public class FirstAnswerRead {

    /** How long a control waits for the read. The link test and the form use the rest of the 3 seconds. */
    static final long WAIT_MILLIS = 1000;

    /** The limit of one GET of a read. A late read is of use only to fill a store for the next click. */
    static final Duration CALL_TIMEOUT = Duration.ofSeconds(5);

    /** Reads that run at the same time. A relay that does not answer holds a thread until the call timeout. */
    static final int READ_THREADS = 8;

    /** Reads of one guild that run or wait at the same time. */
    static final int READS_PER_GUILD = 2;

    /** Reads that wait for a thread. */
    static final int WAITING_READS = 8;

    Executor readers;
    long waitMillis = WAIT_MILLIS;
    Duration callTimeout = CALL_TIMEOUT;
    private ExecutorService ownReaders;
    private final Map<String, Integer> readsOfGuild = new ConcurrentHashMap<>();

    @PostConstruct
    void start() {
        AtomicInteger count = new AtomicInteger();
        ownReaders = new ThreadPoolExecutor(READ_THREADS, READ_THREADS, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(WAITING_READS), runnable -> {
                Thread thread = new Thread(runnable, "first-answer-read-" + count.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });
        readers = ownReaders;
    }

    @PreDestroy
    void stop() {
        if (ownReaders != null) {
            ownReaders.shutdownNow();
        }
    }

    /** A reader for a test, which needs no container. The threads are daemon threads. */
    static FirstAnswerRead of(long waitMillis) {
        FirstAnswerRead reader = new FirstAnswerRead();
        reader.start();
        reader.waitMillis = waitMillis;
        return reader;
    }

    /**
     * The answer of the read, or the fallback when the read is late, fails or cannot start.
     *
     * @param guildId  the guild of the control, which counts against {@link #READS_PER_GUILD}
     * @param read     a relay read with no database access
     * @param fallback the answer for a read that did not arrive in time
     */
    public <T> T orElse(String guildId, Supplier<T> read, T fallback) {
        String guild = guildId == null ? "" : guildId;
        if (!take(guild)) {
            return fallback;
        }
        CompletableFuture<T> answer;
        try {
            answer = CompletableFuture.supplyAsync(() -> {
                try {
                    return FoundryRelayClient.withCallTimeout(callTimeout, read);
                } finally {
                    release(guild);
                }
            }, readers);
        } catch (RejectedExecutionException e) {
            // Each thread is in use and the queue is full, or the bot stops.
            release(guild);
            return fallback;
        }
        try {
            T value = answer.get(waitMillis, TimeUnit.MILLISECONDS);
            return value == null ? fallback : value;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // The fallback is the answer. The read logs its own failure.
        }
        return fallback;
    }

    /** Counts one more read of the guild, or gives false when the guild is at its limit. */
    private boolean take(String guild) {
        boolean[] taken = new boolean[1];
        readsOfGuild.compute(guild, (key, reads) -> {
            int now = reads == null ? 0 : reads;
            taken[0] = now < READS_PER_GUILD;
            return taken[0] ? Integer.valueOf(now + 1) : reads;
        });
        return taken[0];
    }

    private void release(String guild) {
        readsOfGuild.computeIfPresent(guild, (key, reads) -> reads <= 1 ? null : Integer.valueOf(reads - 1));
    }
}
