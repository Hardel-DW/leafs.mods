package fr.hardel.leafs.chunk.pool;

import fr.hardel.MinecraftBootstrap;
import fr.hardel.TestThreads;
import fr.hardel.leafs.chunk.ChunkFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ExtendWith(MinecraftBootstrap.class)
class ChunkPoolTest {
    private static final long[] NONE = {};
    private ChunkPool pool;

    @AfterEach
    void stop() {
        pool.shutdown();
    }

    @Test
    void aWithdrawnQueuedTaskIsDroppedWhenReached() {
        pool = ChunkFixtures.pool(1);
        CountDownLatch gate = TestThreads.occupy(pool);
        List<String> ran = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        ChunkTask stale = new ChunkTask(ChunkTask.Kind.STEP, 1, NONE) {
            @Override
            protected CompletableFuture<?> run() {
                ran.add("stale");
                return null;
            }
        };
        pool.submit(stale);
        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 2, NONE, () -> {
            ran.add("live");
            done.countDown();
        }));

        stale.withdraw();
        gate.countDown();

        TestThreads.await(done);
        assertEquals(List.of("live"), ran);
        assertEquals(0, pool.queued());
    }

    @Test
    void aTaskOnAReservedChunkParksUntilTheReservationEnds() {
        pool = ChunkFixtures.pool(2);
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(1);
        long[] chunk = {ChunkTask.key(0, 1, 1)};
        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 1, chunk, () -> {
            holding.countDown();
            TestThreads.await(release);
        }));
        TestThreads.await(holding);

        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 1, chunk, done::countDown));
        TestThreads.until(() -> parked(pool) > 0);
        assertEquals(1, done.getCount(), "the second task waits while the first holds the chunk");

        release.countDown();
        TestThreads.await(done);
        assertEquals(1, parked(pool));
    }

    @Test
    void theMostUrgentQueuedTaskRunsFirst() {
        pool = ChunkFixtures.pool(1);
        CountDownLatch gate = TestThreads.occupy(pool);
        List<Integer> order = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(3);
        for (int priority : new int[] {5, 1, 3}) {
            pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, priority, NONE, () -> {
                order.add(priority);
                done.countDown();
            }));
        }

        gate.countDown();

        TestThreads.await(done);
        assertEquals(List.of(1, 3, 5), order);
    }

    @Test
    void anAwaitedTaskPassesBeforeTheQueuedHousekeeping() {
        pool = ChunkFixtures.pool(1);
        CountDownLatch gate = TestThreads.occupy(pool);
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch done = new CountDownLatch(2);

        pool.execute(() -> {
            order.add("housekeeping");
            done.countDown();
        });
        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, ChunkPool.FIRST, NONE, () -> {
            order.add("awaited");
            done.countDown();
        }));
        gate.countDown();
        TestThreads.await(done);

        assertEquals(List.of("awaited", "housekeeping"), order);
    }

    @Test
    void tasksOnDifferentChunksRunTogether() {
        pool = ChunkFixtures.pool(2);
        CyclicBarrier both = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        for (long chunk : new long[] {1L, 2L}) {
            pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 0, new long[] {chunk}, () -> {
                meet(both);
                done.countDown();
            }));
        }

        TestThreads.await(done);
    }

    @Test
    void aReturnedFutureKeepsTheReservation() {
        pool = ChunkFixtures.pool(2);
        CompletableFuture<Void> pending = new CompletableFuture<>();
        CountDownLatch first = new CountDownLatch(1);
        CountDownLatch second = new CountDownLatch(1);
        pool.submit(new ChunkTask(ChunkTask.Kind.STEP, 0, 9L) {
            @Override
            protected CompletableFuture<?> run() {
                first.countDown();
                return pending;
            }
        });
        TestThreads.await(first);

        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 0, new long[] {9L}, second::countDown));

        TestThreads.until(() -> parked(pool) > 0);
        assertEquals(1, second.getCount(), "the reservation lasts until the returned future completes");
        pending.complete(null);
        TestThreads.await(second);
    }

    @Test
    void aFailingTaskReportsItsFailureAndFreesItsChunk() {
        List<String> failures = new CopyOnWriteArrayList<>();
        pool = new ChunkPool(1, 4, (task, failure) -> failures.add("%s %s".formatted(task.kind(), failure.getMessage())));
        pool.submit(ChunkTask.of(ChunkTask.Kind.OWNER, 0, new long[] {4L}, () -> {
            throw new IllegalStateException("boom");
        }));
        CountDownLatch done = new CountDownLatch(1);

        pool.submit(ChunkTask.of(ChunkTask.Kind.STEP, 0, new long[] {4L}, done::countDown));

        TestThreads.await(done);
        assertEquals(List.of("OWNER boom"), failures);
    }

    private static long parked(ChunkPool pool) {
        return pool.blocks().of(ChunkTask.Kind.STEP, ChunkTask.Kind.STEP).perMinute();
    }

    private static void meet(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (InterruptedException | BrokenBarrierException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
