package fr.hardel.leafs.global;

import fr.hardel.TestThreads;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GlobalSchedulerTest {
    private final GlobalScheduler scheduler = new GlobalScheduler(Runnable::run, () -> { });
    private final List<String> executed = new ArrayList<>();

    @Test
    void throwingTaskDoesNotStopTheDrain() {
        scheduler.run(() -> {
            throw new IllegalStateException("boom");
        });

        scheduler.run(() -> executed.add("survivor"));
        scheduler.drain();
        assertEquals(List.of("survivor"), executed);
    }

    @Test
    void anErrorLeavesTheDrainLikeVanilla() {
        scheduler.run(() -> {
            throw new StackOverflowError("deep");
        });

        scheduler.run(() -> executed.add("after"));
        assertThrows(StackOverflowError.class, scheduler::drain);
        assertEquals(List.of(), executed);
    }

    @Test
    void aTaskThatPumpsWhileItWaitsNeverRunsTheTasksBehindIt() {
        scheduler.run(() -> {
            executed.add("write air");
            scheduler.drain();
            executed.add("air written");
        });

        scheduler.run(() -> executed.add("write portal"));
        scheduler.drain();
        assertEquals(List.of("write air", "air written", "write portal"), executed);
    }

    @Test
    void tasksQueuedDuringADrainWaitForTheNext() {
        scheduler.run(() -> scheduler.run(() -> executed.add("requeued")));
        scheduler.drain();
        assertEquals(List.of(), executed);
        scheduler.drain();
        assertEquals(List.of("requeued"), executed);
    }

    @Test
    void aTaskWakesTheParkedServer() {
        CountDownLatch ran = new CountDownLatch(1);
        AtomicReference<GlobalScheduler> woken = new AtomicReference<>();
        Thread server = new Thread(() -> {
            while (ran.getCount() > 0) {
                woken.get().drain();
                LockSupport.park();
            }
        });

        woken.set(new GlobalScheduler(Runnable::run, () -> LockSupport.unpark(server)));
        server.start();
        TestThreads.awaitParked(server);
        woken.get().run(ran::countDown);
        TestThreads.await(ran);
        LockSupport.unpark(server);
    }

    @Test
    void theServerIsWokenAfterTheTaskIsQueued() {
        AtomicReference<GlobalScheduler> woken = new AtomicReference<>();
        woken.set(new GlobalScheduler(Runnable::run, () -> woken.get().drain()));
        woken.get().run(() -> executed.add("seen by the wake"));
        assertEquals(List.of("seen by the wake"), executed);
    }

    @Test
    void aDrainStopsAtItsBudgetAndResumesAfterBudgetReset() {
        queueOneMoreThanABudget();
        assertTrue(scheduler.drain());
        assertEquals(GlobalScheduler.TASKS_PER_DRAIN, executed.size());
        assertFalse(scheduler.drain(), "a second drain in the same tick stops at the budget");
        assertEquals(GlobalScheduler.TASKS_PER_DRAIN, executed.size());

        scheduler.resetBudget();
        assertTrue(scheduler.drain());
        assertEquals(GlobalScheduler.TASKS_PER_DRAIN + 1, executed.size());
        assertFalse(scheduler.drain());
    }

    @Test
    void drainingEverythingIgnoresTheBudgetAndRunsWhatTheTasksQueue() {
        queueOneMoreThanABudget();
        scheduler.run(() -> scheduler.run(() -> executed.add("requeued")));
        scheduler.drainAll();
        assertEquals(GlobalScheduler.TASKS_PER_DRAIN + 2, executed.size());
        assertEquals("requeued", executed.getLast());
    }

    private void queueOneMoreThanABudget() {
        for (int task = 0; task <= GlobalScheduler.TASKS_PER_DRAIN; task++) {
            scheduler.run(() -> executed.add("queued"));
        }
    }
}
