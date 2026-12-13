package io.github.threehats.portal.bot;

import org.jboss.logging.Logger;

import java.util.ArrayDeque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * One bounded queue for each key, with one worker that runs its tasks in order.
 *
 * <p>The workers of two keys run on separate threads of the executor, thus a slow or full
 * queue does not hold up another key.
 */
public final class KeyedQueues {

    private static final Logger log = Logger.getLogger(KeyedQueues.class);

    private final int capacity;
    private final Executor executor;
    private final Map<String, Lane> lanes = new ConcurrentHashMap<>();

    private record Waiting(Runnable task, boolean replaceable) {}

    private static final class Lane {
        final ArrayDeque<Waiting> tasks = new ArrayDeque<>();
        boolean running;
    }

    public KeyedQueues(int capacity, Executor executor) {
        this.capacity = capacity;
        this.executor = executor;
    }

    /** Adds the task to the queue of the key. Returns false when that queue is full. */
    public boolean offer(String key, Runnable task) {
        return offer(key, task, false);
    }

    /**
     * Adds the task to the queue of the key.
     *
     * <p>A full queue drops the oldest replaceable task that waits, and takes the new task
     * in its place. Thus the newest state of the key is not lost, and a task that is not
     * replaceable stays until it runs.
     *
     * @param replaceable true when a later task of the key makes this task of no use
     * @return false when the queue is full and no replaceable task waits in it
     */
    public boolean offer(String key, Runnable task, boolean replaceable) {
        Lane lane = lanes.computeIfAbsent(key, k -> new Lane());
        synchronized (lane) {
            if (lane.tasks.size() >= capacity && !dropOldestReplaceable(lane.tasks)) return false;
            lane.tasks.add(new Waiting(task, replaceable));
            if (lane.running) return true;
            lane.running = true;
        }
        try {
            executor.execute(() -> drain(lane));
        } catch (RejectedExecutionException e) {
            synchronized (lane) {
                lane.tasks.clear();
                lane.running = false;
            }
            return false;
        }
        return true;
    }

    /** Removes the oldest replaceable task. False when the queue has none. */
    private static boolean dropOldestReplaceable(ArrayDeque<Waiting> tasks) {
        for (Iterator<Waiting> it = tasks.iterator(); it.hasNext(); ) {
            if (it.next().replaceable()) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    private void drain(Lane lane) {
        while (true) {
            Runnable next;
            synchronized (lane) {
                Waiting waiting = lane.tasks.poll();
                if (waiting == null) {
                    lane.running = false;
                    return;
                }
                next = waiting.task();
            }
            try {
                next.run();
            } catch (RuntimeException e) {
                log.warnf("A queued task failed: %s", e.getMessage());
            } catch (Error e) {
                // The lane must not stay marked as running, or no later task of the key runs.
                log.errorf(e, "A queued task ended with an Error");
            }
        }
    }
}
