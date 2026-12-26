package fr.hardel.leafs.global;

import fr.hardel.leafs.Leafs;
import net.minecraft.util.thread.BlockableEventLoop;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

public final class GlobalScheduler {
    static final int TASKS_PER_DRAIN = 1024;
    private final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    private final AtomicInteger waiting = new AtomicInteger();
    private final Consumer<Runnable> runner;
    private final Runnable wake;
    private int remaining = TASKS_PER_DRAIN;
    private boolean draining;

    public GlobalScheduler(Consumer<Runnable> runner, Runnable wake) {
        this.runner = runner;
        this.wake = wake;
    }

    public void resetBudget() {
        remaining = TASKS_PER_DRAIN;
    }

    public void run(Runnable task) {
        tasks.add(task);
        waiting.incrementAndGet();
        wake.run();
    }

    public boolean drain() {
        if (draining) {
            return false;
        }

        draining = true;
        try {
            return runQueued();
        } finally {
            draining = false;
        }
    }

    public void drainAll() {
        boolean ran = true;
        while (ran) {
            resetBudget();
            ran = drain();
        }
    }

    private boolean runQueued() {
        int budget = Math.min(remaining, waiting.get());
        boolean ran = false;
        Runnable task;
        while (budget-- > 0 && (task = tasks.poll()) != null) {
            waiting.decrementAndGet();
            remaining--;
            ran = true;
            runOrReport(task);
        }

        return ran;
    }

    private void runOrReport(Runnable task) {
        try {
            runner.accept(task);
        } catch (Exception exception) {
            Leafs.LOGGER.error("Global task failed", exception);
            if (BlockableEventLoop.isNonRecoverable(exception)) {
                throw exception;
            }
        }
    }
}
