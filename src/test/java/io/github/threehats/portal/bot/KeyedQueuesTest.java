package io.github.threehats.portal.bot;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyedQueuesTest {

    private final ExecutorService executor = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    @Test
    void aBlockedGuildDoesNotHoldUpAnotherGuild() throws Exception {
        KeyedQueues queues = new KeyedQueues(200, executor);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherDone = new CountDownLatch(1);

        for (int i = 0; i < 100; i++) {
            assertTrue(queues.offer("guild-a", () -> await(release)));
        }
        assertTrue(queues.offer("guild-b", otherDone::countDown));

        assertTrue(otherDone.await(5, TimeUnit.SECONDS));
        release.countDown();
    }

    @Test
    void runsTheTasksOfOneKeyInOrder() throws Exception {
        KeyedQueues queues = new KeyedQueues(200, executor);
        List<Integer> seen = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(100);

        for (int i = 0; i < 100; i++) {
            int n = i;
            queues.offer("guild-a", () -> { seen.add(n); done.countDown(); });
        }

        assertTrue(done.await(5, TimeUnit.SECONDS));
        assertEquals(IntStream.range(0, 100).boxed().toList(), seen);
    }

    @Test
    void aFullQueueRefusesTheTask() throws Exception {
        KeyedQueues queues = new KeyedQueues(2, executor);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);

        assertTrue(queues.offer("guild-a", () -> { started.countDown(); await(release); }));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(queues.offer("guild-a", () -> {}));
        assertTrue(queues.offer("guild-a", () -> {}));
        assertFalse(queues.offer("guild-a", () -> {}));
        assertTrue(queues.offer("guild-b", () -> {}));
        release.countDown();
    }

    @Test
    void aFailedTaskDoesNotStopTheQueue() throws Exception {
        KeyedQueues queues = new KeyedQueues(10, executor);
        CountDownLatch done = new CountDownLatch(1);

        queues.offer("guild-a", () -> { throw new IllegalStateException("relay down"); });
        queues.offer("guild-a", done::countDown);

        assertTrue(done.await(5, TimeUnit.SECONDS));
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** The executor only collects the worker, thus each task waits until the test runs it. */
    @Test
    void aFullQueueDropsTheOldestReplaceableTaskAndKeepsTheOthers() {
        List<Runnable> workers = new CopyOnWriteArrayList<>();
        KeyedQueues queues = new KeyedQueues(3, workers::add);
        List<String> ran = new CopyOnWriteArrayList<>();

        assertTrue(queues.offer("guild-a", () -> ran.add("start"), false));
        assertTrue(queues.offer("guild-a", () -> ran.add("turn 1"), true));
        assertTrue(queues.offer("guild-a", () -> ran.add("turn 2"), true));
        assertTrue(queues.offer("guild-a", () -> ran.add("turn 3"), true));
        assertTrue(queues.offer("guild-a", () -> ran.add("end"), false));
        workers.forEach(Runnable::run);

        assertEquals(List.of("start", "turn 3", "end"), ran);
    }

    @Test
    void aQueueThatIsFullOfTasksWithNoReplacementRefusesTheTask() {
        List<Runnable> workers = new CopyOnWriteArrayList<>();
        KeyedQueues queues = new KeyedQueues(2, workers::add);
        List<String> ran = new CopyOnWriteArrayList<>();

        assertTrue(queues.offer("guild-a", () -> ran.add("start"), false));
        assertTrue(queues.offer("guild-a", () -> ran.add("end"), false));
        assertFalse(queues.offer("guild-a", () -> ran.add("turn"), true));
        assertFalse(queues.offer("guild-a", () -> ran.add("start 2"), false));
        workers.forEach(Runnable::run);

        assertEquals(List.of("start", "end"), ran);
    }

    /** A lane that stays marked as running takes tasks and never runs them. */
    @Test
    void aTaskThatEndsWithAnErrorDoesNotStopTheLane() {
        KeyedQueues queues = new KeyedQueues(10, Runnable::run);
        List<String> ran = new CopyOnWriteArrayList<>();

        queues.offer("guild-a", () -> { throw new StackOverflowError(); });
        queues.offer("guild-a", () -> ran.add("next"));

        assertEquals(List.of("next"), ran);
    }
}
