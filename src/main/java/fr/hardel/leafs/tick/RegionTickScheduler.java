package fr.hardel.leafs.tick;

import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import fr.hardel.leafs.thread.RegionWorker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;

public final class RegionTickScheduler {
    private static final long IDLE_POLL_NANOS = 50_000_000L;
    private final DelayQueue<ScheduledTick> queue = new DelayQueue<>();
    private final List<Thread> workers = new ArrayList<>();
    private final boolean regionThreadNames;
    private final LeafsWatchdog watchdog;
    private final BiConsumer<TickHandle, Throwable> failurePolicy;
    private final TickEpochs epochs;
    private volatile boolean running = true;

    public RegionTickScheduler(TickEpochs epochs, boolean regionThreadNames, LeafsWatchdog watchdog, BiConsumer<TickHandle, Throwable> failurePolicy) {
        this.regionThreadNames = regionThreadNames;
        this.watchdog = watchdog;
        this.failurePolicy = failurePolicy;
        this.epochs = epochs;
    }

    public void start() {
        IntStream.rangeClosed(1, epochs.workers()).forEach(slot -> {
            Thread worker = new RegionWorker(() -> workerLoop(slot), slot);
            workers.add(worker);
            worker.start();
        });
    }

    public void shutdown(boolean crashed, OwnWork wait) {
        running = false;
        if (crashed) {
            workers.forEach(Thread::interrupt);
        }

        wait.until(() -> workers.stream().noneMatch(Thread::isAlive), OwnWork.NO_HELP);
    }

    public void schedule(TickHandle handle) {
        handle.setScheduledStartNanos(System.nanoTime() + handle.nextStartDelayNanos());
        queue.add(new ScheduledTick(handle));
    }

    public TickEpochs epochs() {
        return epochs;
    }

    public List<Thread> workerThreads() {
        return Collections.unmodifiableList(workers);
    }

    // Keeps "Server" in thread name, a specific mods need it, idk why.
    private void workerLoop(int slot) {
        while (running) {
            ScheduledTick next;
            try {
                next = queue.poll(IDLE_POLL_NANOS, TimeUnit.NANOSECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }

            if (next == null || next.handle.isCancelled()) {
                continue;
            }

            TickHandle handle = next.handle;
            Thread worker = Thread.currentThread();
            String workerName = worker.getName();
            if (regionThreadNames) {
                worker.setName("Leafs Server R#%s %s".formatted(handle.id(), handle.dimension()));
            }

            boolean started;
            watchdog.beginTick(handle);
            try {
                started = tickInEpoch(handle, slot);
            } catch (Throwable throwable) {
                if (running) {
                    failurePolicy.accept(handle, throwable);
                }

                continue;
            } finally {
                watchdog.endTick(handle);
                if (regionThreadNames) {
                    worker.setName(workerName);
                }
            }

            if (handle.isCancelled()) {
                continue;
            }

            if (!started) {
                handle.stages().recordMissedStart();
                handle.whenStartable(() -> startNow(next));
                continue;
            }

            handle.setScheduledStartNanos(Math.max(System.nanoTime(), handle.scheduledStartNanos() + handle.nextStartDelayNanos()));
            queue.add(next);
        }
    }

    private void startNow(ScheduledTick tick) {
        tick.handle.setScheduledStartNanos(System.nanoTime());
        queue.add(tick);
    }

    private boolean tickInEpoch(TickHandle handle, int slot) {
        GameThreads.beginWork();
        epochs.open(slot);
        try {
            return handle.tick();
        } finally {
            epochs.close(slot);
        }
    }

    private record ScheduledTick(TickHandle handle) implements Delayed {
        @Override
        public long getDelay(TimeUnit unit) {
            return unit.convert(handle.scheduledStartNanos() - System.nanoTime(), TimeUnit.NANOSECONDS);
        }

        @Override
        public int compareTo(Delayed other) {
            return Long.compare(handle.scheduledStartNanos(), ((ScheduledTick) other).handle.scheduledStartNanos());
        }
    }
}
