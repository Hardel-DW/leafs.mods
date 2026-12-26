package fr.hardel.leafs.tick;

import fr.hardel.TestThreads;
import fr.hardel.leafs.network.PacketRouting;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import net.minecraft.CrashReportCategory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegionTickSchedulerTest {
    private final ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();
    private RegionTickScheduler scheduler;

    @AfterEach
    void stopScheduler() {
        if (scheduler != null) {
            scheduler.shutdown(false, new OwnWork(() -> false));
        }
    }

    private RegionTickScheduler started(TickEpochs epochs, boolean regionThreadNames, BiConsumer<TickHandle, Throwable> failurePolicy) {
        LeafsWatchdog watchdog = new LeafsWatchdog(Duration.ofSeconds(60).toNanos(), () -> 0L, _ -> Map.of(), _ -> { }, _ -> { });
        scheduler = new RegionTickScheduler(epochs, regionThreadNames, watchdog, failurePolicy);
        scheduler.start();
        return scheduler;
    }

    private RegionTickScheduler started() {
        return started(new TickEpochs(1, () -> { }), false, (_, failure) -> failures.add(failure));
    }

    private static void twoTicksOfAnotherHandle(RegionTickScheduler scheduler) {
        CountDownLatch twoTicks = new CountDownLatch(2);
        TestTickHandle other = new TestTickHandle(99, twoTicks::countDown);
        scheduler.schedule(other);
        TestThreads.await(twoTicks);
        other.cancel();
    }

    @Test
    void regionThreadNamesScopeTheWorkerDuringItsTick() {
        started(new TickEpochs(1, () -> { }), true, (_, _) -> { });
        CountDownLatch ticked = new CountDownLatch(1);
        AtomicReference<String> nameDuringTick = new AtomicReference<>();
        AtomicReference<Thread> worker = new AtomicReference<>();
        TestTickHandle handle = new TestTickHandle(4, () -> {
            worker.set(Thread.currentThread());
            nameDuringTick.set(Thread.currentThread().getName());
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.cancel();

        assertEquals("Leafs Server R#4 test:world", nameDuringTick.get());
        TestThreads.until(() -> worker.get().getName().startsWith("Leafs Server Region Worker"));
    }

    @Test
    void onlyARegionWorkerSuspendsTheFlush() {
        started();
        CountDownLatch ticked = new CountDownLatch(1);
        AtomicBoolean flushOnWorker = new AtomicBoolean(true);
        TestTickHandle handle = new TestTickHandle(1, () -> {
            flushOnWorker.set(PacketRouting.scopedFlush(true));
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.cancel();

        assertFalse(flushOnWorker.get());
        assertTrue(PacketRouting.scopedFlush(true));
        assertFalse(PacketRouting.scopedFlush(false));
    }

    @Test
    void aRegionTickKeepsTheServerTickItBeganAt() throws InterruptedException {
        AtomicInteger serverTicks = new AtomicInteger(40);
        Thread server = new Thread(() -> GameThreads.bindServer(serverTicks::get), "Server thread");
        server.start();
        server.join();
        started();
        CountDownLatch ticked = new CountDownLatch(1);
        AtomicReference<List<Integer>> seen = new AtomicReference<>();
        TestTickHandle handle = new TestTickHandle(1, () -> {
            int began = GameThreads.tickCount(serverTicks.get());
            serverTicks.addAndGet(2);
            seen.compareAndSet(null, List.of(began, GameThreads.tickCount(serverTicks.get())));
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.cancel();

        assertEquals(List.of(40, 40), seen.get());
    }

    @Test
    void aNormalShutdownLetsATickFinishTheWaitTheServerServes() {
        started();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicBoolean delivered = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        scheduler.schedule(new TestTickHandle(1, () -> {
            waiting.countDown();
            new OwnWork(() -> false).until(delivered::get, OwnWork.NO_HELP);
            finished.set(true);
        }));

        TestThreads.await(waiting);
        scheduler.shutdown(false, new OwnWork(() -> !delivered.getAndSet(true)));

        assertTrue(finished.get(), "the shutdown must return after the tick ends, before the saves");
        assertTrue(failures.isEmpty());
    }

    @Test
    void aCrashShutdownEndsATickStuckInAWait() {
        started();
        CountDownLatch waiting = new CountDownLatch(1);
        scheduler.schedule(new TestTickHandle(1, () -> {
            waiting.countDown();
            new OwnWork(() -> false).until(() -> false, OwnWork.NO_HELP);
        }));

        TestThreads.await(waiting);
        scheduler.shutdown(true, new OwnWork(() -> false));

        assertTrue(failures.isEmpty(), "a tick cut short by the shutdown is not a crash");
    }

    @Test
    void aCrashCategoryNamesTheRegion() {
        TestTickHandle handle = new TestTickHandle(9, () -> { });
        handle.tick();
        CrashReportCategory category = new CrashReportCategory("Leafs region");
        StringBuilder details = new StringBuilder();

        handle.fillCrashReportCategory(category);
        category.getDetails(details);

        assertTrue(details.toString().contains("Id: 9"));
        assertTrue(details.toString().contains("Dimension: test:world"));
        assertTrue(details.toString().contains("Tick: 1"));
    }

    @Test
    void aHandleTicksUntilItIsCancelled() {
        started();
        CountDownLatch threeTicks = new CountDownLatch(3);
        AtomicInteger ticks = new AtomicInteger();
        AtomicReference<TestTickHandle> self = new AtomicReference<>();
        self.set(new TestTickHandle(1, () -> {
            if (ticks.incrementAndGet() == 3) {
                self.get().cancel();
            }

            threeTicks.countDown();
        }));

        scheduler.schedule(self.get());
        TestThreads.await(threeTicks);
        twoTicksOfAnotherHandle(scheduler);

        assertEquals(3, ticks.get(), "a cancelled handle must stop ticking");
    }

    @Test
    void aRefusedStartSleepsUntilItIsStartedAgain() {
        started();
        AtomicBoolean held = new AtomicBoolean(true);
        AtomicInteger attempts = new AtomicInteger();
        AtomicReference<Runnable> start = new AtomicReference<>();
        CountDownLatch ticked = new CountDownLatch(1);
        TestTickHandle handle = new TestTickHandle(1, () -> {
            attempts.incrementAndGet();
            return !held.get();
        }, ticked::countDown, start::set);

        scheduler.schedule(handle);
        TestThreads.until(() -> start.get() != null);
        twoTicksOfAnotherHandle(scheduler);
        assertEquals(1, attempts.get(), "a held region never polls");

        held.set(false);
        start.get().run();
        TestThreads.await(ticked);
        handle.cancel();

        assertEquals(1, handle.stages().missedStarts());
    }

    @Test
    void aFailedTickGoesThroughThePolicyAndIsNeverRescheduled() {
        CountDownLatch failed = new CountDownLatch(1);
        started(new TickEpochs(1, () -> { }), false, (_, failure) -> {
            failures.add(failure);
            failed.countDown();
        });
        AtomicInteger attempts = new AtomicInteger();

        scheduler.schedule(new TestTickHandle(1, () -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("boom");
        }));
        TestThreads.await(failed);
        twoTicksOfAnotherHandle(scheduler);

        assertEquals(1, attempts.get(), "a failed handle must not be rescheduled");
        assertEquals("boom", failures.peek().getMessage());
    }

    @Test
    void aTickEndDrainThatThrowsGoesThroughTheFailurePolicyAndTheWorkerLivesOn() {
        CountDownLatch failed = new CountDownLatch(1);
        AtomicBoolean thrown = new AtomicBoolean();
        TickEpochs epochs = new TickEpochs(1, () -> {
            if (!thrown.getAndSet(true)) {
                throw new IllegalStateException("drain");
            }
        });
        started(epochs, false, (_, failure) -> {
            if (failure.getMessage().equals("drain")) {
                failed.countDown();
            }
        });

        scheduler.schedule(new TestTickHandle(1, () -> { }));
        TestThreads.await(failed);

        twoTicksOfAnotherHandle(scheduler);
    }
}
