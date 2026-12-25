package fr.hardel.leafs.global;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class GlobalSchedulerTest {
    private final GlobalScheduler scheduler = new GlobalScheduler(Runnable::run);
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
}
