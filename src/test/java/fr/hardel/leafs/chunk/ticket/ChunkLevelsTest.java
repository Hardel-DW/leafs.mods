package fr.hardel.leafs.chunk.ticket;

import fr.hardel.TestThreads;
import fr.hardel.leafs.tick.TickEpochs;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkLevelsTest {
    private static final int LEVELS = 46;
    private static final int NONE = LEVELS - 1;
    private static final int THREADS = 8;
    private static final int CORNER = 60;
    private static final int SPAN = 8;
    private static final int REACH = NONE - 20;
    private static final int ROUNDS = 50;
    private static final int WRITES = 40;
    private final TickEpochs epochs = new TickEpochs(0, () -> { });
    private final ChunkLevels graph = new ChunkLevels(LEVELS, epochs);
    private final Long2IntOpenHashMap reported = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap reportedOld = new Long2IntOpenHashMap();

    private void record(long key, int old, int now) {
        reportedOld.put(key, old);
        reported.put(key, now);
    }

    private int level(int chunkX, int chunkZ) {
        return graph.level(ChunkPos.pack(chunkX, chunkZ));
    }

    @Test
    void aSourceDecaysOneStepPerChunk() {
        graph.setSource(10, 10, 31);

        assertTrue(graph.drain(this::record));

        assertEquals(31, level(10, 10));
        assertEquals(32, level(11, 10));
        assertEquals(33, level(12, 12));
        assertEquals(44, level(23, 10));
        assertEquals(NONE, level(24, 10));
        assertEquals(27 * 27, reported.size());
        assertEquals(NONE, reportedOld.get(ChunkPos.pack(10, 10)));
    }

    @Test
    void removingTheSourceClearsEverything() {
        graph.setSource(10, 10, 31);
        graph.drain(this::record);
        reported.clear();

        graph.setSource(10, 10, NONE);
        assertTrue(graph.drain(this::record));

        assertEquals(27 * 27, reported.size());
        assertTrue(reported.values().intStream().allMatch(level -> level == NONE));
        assertEquals(31, reportedOld.get(ChunkPos.pack(10, 10)));
        assertEquals(NONE, level(10, 10));
        assertEquals(NONE, level(11, 11));
    }

    @Test
    void removingTheSourceRetiresItsSections() {
        graph.setSource(63, 63, 31);
        graph.drain(this::record);
        assertEquals(4, graph.sectionCount(), "the wave crossed into the three neighbouring sections");

        graph.setSource(63, 63, NONE);
        graph.drain(this::record);

        assertEquals(0, graph.sectionCount());
        assertEquals(NONE, level(63, 63));
        graph.setSource(63, 63, 31);
        graph.drain(this::record);
        assertEquals(31, level(63, 63), "a retired section is made again by the next source");
    }

    @Test
    void anOverlappingSourceKeepsItsLevelsWhenTheOtherLeaves() {

        graph.setSource(0, 0, 31);
        graph.setSource(4, 0, 31);
        graph.drain(this::record);

        graph.setSource(0, 0, NONE);
        graph.drain(this::record);

        assertEquals(31, level(4, 0));
        assertEquals(35, level(0, 0));
        assertEquals(44, level(-9, 0));
        assertEquals(NONE, level(-10, 0));
    }

    @Test
    void aWeakenedSourceLowersItsWholeArea() {
        graph.setSource(0, 0, 31);
        graph.drain(this::record);

        graph.setSource(0, 0, 33);
        graph.drain(this::record);

        assertEquals(33, level(0, 0));
        assertEquals(34, level(1, 0));
        assertEquals(44, level(11, 0));
        assertEquals(NONE, level(12, 0));
    }

    @Test
    void aStrengthenedSourceRaisesItsWholeArea() {
        graph.setSource(0, 0, 33);
        graph.drain(this::record);

        graph.setSource(0, 0, 31);
        graph.drain(this::record);

        assertEquals(31, level(0, 0));
        assertEquals(44, level(13, 0));
        assertEquals(NONE, level(14, 0));
    }

    @Test
    void aSourceCrossesSectionBorders() {
        graph.setSource(63, 63, 31);
        graph.drain(this::record);

        assertEquals(32, level(64, 64));
        assertEquals(44, level(76, 63));
        assertEquals(44, level(50, 63));
    }

    @Test
    void anUnchangedBatchDrainsNothing() {
        graph.setSource(0, 0, 31);
        graph.drain(this::record);
        reported.clear();

        graph.setSource(0, 0, 31);

        assertFalse(graph.drain(this::record));
        assertTrue(reported.isEmpty());
    }

    @Test
    void aChurnFromEightThreadsSettlesLikeTheBruteForce() throws InterruptedException, ExecutionException {
        ConcurrentHashMap<Long, Integer> sources = new ConcurrentHashMap<>();
        try (ExecutorService writers = Executors.newFixedThreadPool(THREADS)) {
            for (int round = 0; round < ROUNDS; round++) {
                boolean removesOnly = round % 2 == 1;
                List<Future<?>> churns = new ArrayList<>();
                for (int thread = 0; thread < THREADS; thread++) {
                    Random random = new Random(round * THREADS + thread);
                    churns.add(writers.submit(() -> churn(sources, random, removesOnly)));
                }

                for (Future<?> churn : churns) {
                    churn.get();
                }

                graph.drain(this::record);
                assertSettled(sources, round);
            }
        }

        sources.keySet().forEach(key -> graph.setSource(ChunkPos.getX(key), ChunkPos.getZ(key), NONE));
        graph.drain(this::record);
        assertEquals(0, graph.sectionCount(), "the sections retire once every source is gone");
    }

    @Test
    void concurrentWritesOnTheSameChunkSettleWithoutExternalLocks() throws InterruptedException, ExecutionException {
        try (ExecutorService writers = Executors.newFixedThreadPool(THREADS)) {
            for (int round = 0; round < ROUNDS; round++) {
                int target = round % 2 == 0 ? NONE - 4 : NONE;
                CyclicBarrier start = new CyclicBarrier(THREADS);
                List<Future<?>> runs = new ArrayList<>();
                for (int thread = 0; thread < THREADS; thread++) {
                    int id = thread;
                    runs.add(writers.submit(() -> hammerSharedChunk(start, id, target)));
                }

                for (Future<?> run : runs) {
                    run.get();
                }

                graph.drain(this::record);
                for (int dx = -REACH; dx <= REACH; dx++) {
                    for (int dz = -REACH; dz <= REACH; dz++) {
                        int expected = target == NONE ? NONE : Math.min(NONE, target + Math.max(Math.abs(dx), Math.abs(dz)));
                        assertEquals(expected, level(CORNER + dx, CORNER + dz), "round %s offset %s,%s".formatted(round, dx, dz));
                    }
                }
            }
        }

        assertEquals(0, graph.sectionCount(), "the sections retire once the shared chunk source is gone");
    }

    private void hammerSharedChunk(CyclicBarrier start, int id, int target) {
        awaitBarrier(start);
        for (int step = 0; step < WRITES; step++) {
            int level = (step + id) % 3 == 0 ? NONE : NONE - 1 - ((step + id) % REACH);
            graph.setSource(CORNER, CORNER, level);
            if (step % 5 == 0) {
                graph.drain((_, _, _) -> { });
            }
        }

        graph.setSource(CORNER, CORNER, target);
    }

    private static void awaitBarrier(CyclicBarrier barrier) {
        try {
            barrier.await();
        } catch (InterruptedException | BrokenBarrierException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void churn(ConcurrentHashMap<Long, Integer> sources, Random random, boolean removesOnly) {
        for (int written = 1; written <= WRITES; written++) {
            int chunkX = CORNER + random.nextInt(SPAN);
            int chunkZ = CORNER + random.nextInt(SPAN);
            int level = removesOnly || random.nextInt(4) == 0 ? NONE : random.nextInt(NONE - REACH, NONE);
            sources.compute(ChunkPos.pack(chunkX, chunkZ), (_, _) -> {
                graph.setSource(chunkX, chunkZ, level);
                return level;
            });
            if (written % 7 == 0) {
                graph.drain((_, _, _) -> { });
            }
        }
    }

    private void assertSettled(Map<Long, Integer> sources, int round) {
        for (int chunkX = CORNER - REACH; chunkX < CORNER + SPAN + REACH; chunkX++) {
            for (int chunkZ = CORNER - REACH; chunkZ < CORNER + SPAN + REACH; chunkZ++) {
                int x = chunkX;
                int z = chunkZ;
                assertEquals(expected(sources, x, z), level(x, z), () -> "chunk %s,%s of round %s".formatted(x, z, round));
            }
        }
    }

    private static int expected(Map<Long, Integer> sources, int chunkX, int chunkZ) {
        int expected = NONE;
        for (Map.Entry<Long, Integer> entry : sources.entrySet()) {
            int distance = Math.max(Math.abs(chunkX - ChunkPos.getX(entry.getKey())), Math.abs(chunkZ - ChunkPos.getZ(entry.getKey())));
            expected = Math.min(expected, entry.getValue() + distance);
        }

        return expected;
    }

    @Test
    void aSourceAtTheLastLevelIsPublished() {
        graph.setSource(5, 5, NONE - 1);

        assertTrue(graph.drain(this::record));

        assertEquals(NONE - 1, level(5, 5));
        assertEquals(NONE, level(6, 5));
    }

    @Test
    void holderWorkUnderTheLocksSeesTheSourcePostedBeforeIt() {
        graph.setSource(10, 10, 31);
        int seen = graph.settled(10, 10, this::record, () -> level(10, 10));
        assertEquals(31, seen);
        assertEquals(32, level(11, 10));
        assertEquals(31, reported.get(ChunkPos.pack(10, 10)));
        assertFalse(graph.drain(this::record));
    }

    @Test
    void anIncreaseWaitsForTheEndOfTheTickThatWroteIt() {
        graph.setSource(10, 10, 31);
        graph.drain(this::record);
        epochs.open(TickEpochs.SERVER);

        graph.setSource(10, 10, NONE);
        graph.setSource(40, 10, 31);
        graph.drain(this::record);
        assertEquals(31, level(10, 10));
        assertEquals(31, level(40, 10));
        assertFalse(graph.dirty(), "a held increase asks for no drain while its tick runs");

        epochs.close(TickEpochs.SERVER);
        assertTrue(graph.dirty());
        assertTrue(graph.drain(this::record));
        assertEquals(NONE, level(10, 10));
    }

    @Test
    void aSettleNeverAppliesAnIncrease() {
        graph.setSource(10, 10, 31);
        graph.drain(this::record);

        graph.setSource(10, 10, NONE);
        int seen = graph.settled(10, 10, this::record, () -> level(10, 10));

        assertEquals(31, seen);
        assertTrue(graph.drain(this::record));
        assertEquals(NONE, level(10, 10));
    }

    @Test
    void aSettlePassesBetweenTwoHoldersOfAnotherDrain() throws InterruptedException {
        CountDownLatch settled = new CountDownLatch(1);
        Thread region = new Thread(() -> graph.settled(12, 10, (_, _, _) -> { }, () -> {
            settled.countDown();
            return level(12, 10);
        }));
        long[] settledDuringThePass = new long[1];
        graph.setSource(10, 10, 31);
        graph.drain(new LevelListener() {
            @Override
            public void changed(long chunkKey, int oldLevel, int newLevel) {
            }

            @Override
            public void published(Runnable pass) {
                graph.setSource(12, 10, 30);
                region.start();
                TestThreads.awaitParked(region);
                pass.run();
                settledDuringThePass[0] = settled.getCount();
            }
        });

        region.join();
        assertEquals(0, settledDuringThePass[0], "the settle waited for the whole publication of the other drain");
        assertEquals(30, level(12, 10));
    }
}
