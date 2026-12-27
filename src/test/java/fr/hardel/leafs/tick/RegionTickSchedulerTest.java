package fr.hardel.leafs.tick;

import fr.hardel.MinecraftBootstrap;
import fr.hardel.TestThreads;
import fr.hardel.leafs.network.PacketRouting;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import net.minecraft.CrashReportCategory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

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

@ExtendWith(MinecraftBootstrap.class)
class RegionTickSchedulerTest {
    private final ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();
    private RegionTickScheduler scheduler;

    @AfterEach
    void stopScheduler() {
        if (scheduler != null) {
            scheduler.shutdown(false, new OwnWork(() -> false));
        }
    }

    private RegionTickScheduler started(TickEpochs epochs, boolean regionThreadNames, BiConsumer<RegionTicker, Throwable> failurePolicy) {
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
        RegionTicker other = TestTickers.ticking(twoTicks::countDown);
        scheduler.schedule(other);
        TestThreads.await(twoTicks);
        other.retire();
    }

    @Test
    void regionThreadNamesScopeTheWorkerDuringItsTick() {
        started(new TickEpochs(1, () -> { }), true, (_, _) -> { });
        CountDownLatch ticked = new CountDownLatch(1);
        AtomicReference<String> nameDuringTick = new AtomicReference<>();
        AtomicReference<Thread> worker = new AtomicReference<>();
        RegionTicker handle = TestTickers.ticking(() -> {
            worker.set(Thread.currentThread());
            nameDuringTick.set(Thread.currentThread().getName());
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.retire();

        assertEquals("Leafs Server R#1 test:world", nameDuringTick.get());
        TestThreads.until(() -> worker.get().getName().startsWith("Leafs Server Region Worker"));
    }

    @Test
    void onlyARegionWorkerSuspendsTheFlush() {
        started();
        CountDownLatch ticked = new CountDownLatch(1);
        AtomicBoolean flushOnWorker = new AtomicBoolean(true);
        RegionTicker handle = TestTickers.ticking(() -> {
            flushOnWorker.set(PacketRouting.scopedFlush(true));
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.retire();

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
        RegionTicker handle = TestTickers.ticking(() -> {
            int began = GameThreads.tickCount(serverTicks.get());
            serverTicks.addAndGet(2);
            seen.compareAndSet(null, List.of(began, GameThreads.tickCount(serverTicks.get())));
            ticked.countDown();
        });

        scheduler.schedule(handle);
        TestThreads.await(ticked);
        handle.retire();

        assertEquals(List.of(40, 40), seen.get());
    }

    @Test
    void aNormalShutdownLetsATickFinishTheWaitTheServerServes() {
        started();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicBoolean delivered = new AtomicBoolean();
        AtomicBoolean finished = new AtomicBoolean();
        scheduler.schedule(TestTickers.ticking(() -> {
            waiting.countDown();
            new OwnWork(() -> false).until(delivered::get);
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
        scheduler.schedule(TestTickers.ticking(() -> {
            waiting.countDown();
            new OwnWork(() -> false).until(() -> false);
        }));

        TestThreads.await(waiting);
        scheduler.shutdown(true, new OwnWork(() -> false));

        assertTrue(failures.isEmpty(), "a tick cut short by the shutdown is not a crash");
    }

    @Test
    void aCrashCategoryNamesTheRegion() {
        RegionTicker handle = TestTickers.ticking(() -> { });
        CrashReportCategory category = new CrashReportCategory("Leafs region");
        StringBuilder details = new StringBuilder();

        handle.fillCrashReportCategory(category);
        category.getDetails(details);

        assertTrue(details.toString().contains("Id: 1"));
        assertTrue(details.toString().contains("Dimension: test:world"));
        assertTrue(details.toString().contains("Tick: 0"));
    }

    @Test
    void aHandleTicksUntilItIsCancelled() {
        started();
        CountDownLatch threeTicks = new CountDownLatch(3);
        AtomicInteger ticks = new AtomicInteger();
        AtomicReference<RegionTicker> self = new AtomicReference<>();
        self.set(TestTickers.ticking(() -> {
            if (ticks.incrementAndGet() == 3) {
                self.get().retire();
            }

            threeTicks.countDown();
        }));

        scheduler.schedule(self.get());
        TestThreads.await(threeTicks);
        twoTicksOfAnotherHandle(scheduler);

        assertEquals(3, ticks.get(), "a cancelled handle must stop ticking");
    }

    @Test
    void aHeldRegionSleepsUntilItIsReleased() {
        started();
        CountDownLatch ticked = new CountDownLatch(1);
        RegionTicker held = TestTickers.ticking(ticked::countDown);
        assertTrue(held.region().tryHold());

        scheduler.schedule(held);
        TestThreads.until(() -> held.stages().missedStarts() == 1);
        twoTicksOfAnotherHandle(scheduler);
        assertEquals(1, held.stages().missedStarts(), "a held region never polls");
        assertEquals(1, ticked.getCount(), "a held region never ticks");

        held.region().markNotTicking();
        TestThreads.await(ticked);
        held.retire();
    }

    @Test
    void aFailedTickGoesThroughThePolicyAndIsNeverRescheduled() {
        CountDownLatch failed = new CountDownLatch(1);
        started(new TickEpochs(1, () -> { }), false, (_, failure) -> {
            failures.add(failure);
            failed.countDown();
        });
        AtomicInteger attempts = new AtomicInteger();

        scheduler.schedule(TestTickers.ticking(() -> {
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

        scheduler.schedule(TestTickers.ticking(() -> { }));
        TestThreads.await(failed);

        twoTicksOfAnotherHandle(scheduler);
    }
}
