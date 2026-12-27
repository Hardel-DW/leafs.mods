package fr.hardel.leafs.tick;

import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import fr.hardel.leafs.thread.RegionWorker;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.concurrent.DelayQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.IntStream;

public final class RegionTickScheduler {
    private static final long IDLE_POLL_MILLIS = 50L;
    private final DelayQueue<RegionTicker> queue = new DelayQueue<>();
    private final TickEpochs epochs;
    private final boolean regionThreadNames;
    private final LeafsWatchdog watchdog;
    private final BiConsumer<RegionTicker, Throwable> failures;
    private final List<Thread> workers;
    private volatile boolean running = true;

    public RegionTickScheduler(TickEpochs epochs, boolean regionThreadNames, LeafsWatchdog watchdog, BiConsumer<RegionTicker, Throwable> failures) {
        this.epochs = epochs;
        this.regionThreadNames = regionThreadNames;
        this.watchdog = watchdog;
        this.failures = failures;
        this.workers = IntStream.rangeClosed(1, epochs.workers()).<Thread>mapToObj(slot -> new RegionWorker(() -> workerLoop(slot), slot)).toList();
    }

    public TickEpochs epochs() {
        return epochs;
    }

    public List<Thread> workerThreads() {
        return workers;
    }

    public void start() {
        workers.forEach(Thread::start);
    }

    public void shutdown(boolean crashed, OwnWork wait) {
        running = false;
        if (crashed) {
            workers.forEach(Thread::interrupt);
        }

        wait.until(() -> workers.stream().noneMatch(Thread::isAlive));
    }

    public void schedule(RegionTicker ticker) {
        ticker.startNextPeriod();
        queue.add(ticker);
    }

    private void workerLoop(int slot) {
        while (running && !Thread.currentThread().isInterrupted()) {
            RegionTicker due = nextDue();
            if (due != null && due.alive()) {
                run(due, slot);
            }
        }
    }

    private @Nullable RegionTicker nextDue() {
        try {
            return queue.poll(IDLE_POLL_MILLIS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    // Keeps "Server" in thread name, a specific mods need it, idk why.
    private void run(RegionTicker ticker, int slot) {
        Thread worker = Thread.currentThread();
        String workerName = worker.getName();
        if (regionThreadNames) {
            worker.setName("Leafs Server R#%s %s".formatted(ticker.id(), ticker.dimension()));
        }

        watchdog.beginTick(ticker);
        try {
            replan(ticker, tick(ticker, slot));
        } catch (Throwable failure) {
            fail(ticker, failure);
        } finally {
            watchdog.endTick(ticker);
            if (regionThreadNames) {
                worker.setName(workerName);
            }
        }
    }

    private boolean tick(RegionTicker ticker, int slot) {
        GameThreads.beginWork();
        return epochs.during(slot, ticker::tick);
    }

    private void replan(RegionTicker ticker, boolean ticked) {
        if (ticked) {
            schedule(ticker);
            return;
        }

        ticker.stages().recordMissedStart();
        ticker.region().whenStartable(() -> {
            ticker.startNow();
            queue.add(ticker);
        });
    }

    private void fail(RegionTicker ticker, Throwable failure) {
        if (running) {
            failures.accept(ticker, failure);
        }
    }
}
