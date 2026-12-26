package fr.hardel.leafs.tick;

import fr.hardel.MinecraftBootstrap;
import fr.hardel.TestThreads;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.chunk.ChunkFixtures;
import fr.hardel.leafs.chunk.owner.ChunkClaim;
import fr.hardel.leafs.chunk.owner.ChunkOwners;
import fr.hardel.leafs.chunk.owner.Work;
import fr.hardel.leafs.chunk.pool.ChunkPool;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionState;
import fr.hardel.leafs.thread.GlobalScheduler;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MinecraftBootstrap.class)
class RegionBorrowTest {
    private final LevelRegions regions = new LevelRegions(
        new LeafsConfig(LeafsConfig.ALL_CORES, LeafsConfig.ALL_CORES, 16, 1, 1, false, LeafsConfig.defaults().debug(), LeafsConfig.defaults().gameplay()));

    @AfterEach
    void exitBorrow() {
        RegionBorrow borrow = RegionBorrow.current();
        if (borrow != null) {
            borrow.exit();
        }
    }

    @Test
    void aBorrowedRegionTicksForNobodyElseUntilReleased() {
        simulated(regions, 0, 0);
        Region<RegionTickData> region = regions.regionizer().regionAt(0, 0);
        RegionBorrow borrow = RegionBorrow.enter();
        borrow.borrow(regions, 0, 0);
        borrow.borrow(regions, 0, 0);

        assertEquals(1, borrow.size(), "the same region is taken once");
        assertEquals(RegionState.TICKING, region.state());
        assertSame(Thread.currentThread(), regions.tickerAt(0, 0), "the borrower owns the chunks of the region, as its worker would");
        assertFalse(region.tryMarkTicking(), "a worker only tries, and fails while the region is borrowed");

        borrow.releaseAll();
        assertEquals(RegionState.READY, region.state());
        assertNull(regions.tickerAt(0, 0));
        assertTrue(region.tryMarkTicking());
        region.markNotTicking();
    }

    @Test
    void aRegionRefusedDuringABorrowTicksAtItsReleaseWithoutAServerTick() {
        simulated(regions, 0, 0);
        Region<RegionTickData> region = regions.regionizer().regionAt(0, 0);
        LeafsWatchdog watchdog = new LeafsWatchdog(Duration.ofSeconds(60).toNanos(), () -> 0L, _ -> Map.of(), _ -> { }, _ -> { });
        RegionTickScheduler scheduler = new RegionTickScheduler(new TickEpochs(1, () -> { }), false, watchdog, (_, _) -> { });
        scheduler.start();
        CountDownLatch refused = new CountDownLatch(1);
        CountDownLatch ticked = new CountDownLatch(1);
        TestTickHandle handle = new TestTickHandle(1, region::tryMarkTicking, () -> {
            region.markNotTicking();
            ticked.countDown();
        }, start -> {
            region.whenStartable(start);
            refused.countDown();
        });

        RegionBorrow borrow = RegionBorrow.enter();
        borrow.borrow(regions, 0, 0);
        scheduler.schedule(handle);
        TestThreads.await(refused);
        assertEquals(1, ticked.getCount(), "a borrowed region never ticks");

        borrow.releaseAll();
        TestThreads.await(ticked);
        handle.cancel();
        scheduler.shutdown(false, new OwnWork(() -> false));
        assertEquals(1, handle.stages().missedStarts());
    }

    @Test
    void aBorrowingThreadTakesTheRegionOfAChunkItMeets() {
        simulated(regions, 0, 0);
        Region<RegionTickData> region = regions.regionizer().regionAt(0, 0);
        RegionBorrow.atContact(regions, 0, 0);
        assertEquals(RegionState.READY, region.state(), "nothing happens without a borrow");

        RegionBorrow borrow = RegionBorrow.enter();
        RegionBorrow.atContact(regions, 0, 0);
        assertEquals(1, borrow.size());
        assertEquals(RegionState.TICKING, region.state());
    }

    @Test
    void aBorrowWaitsForTheTickInFlightAndNothingElse() throws InterruptedException {
        simulated(regions, 0, 0);
        simulated(regions, 200, 200);
        Region<RegionTickData> ticking = regions.regionizer().regionAt(0, 0);
        assertTrue(ticking.tryMarkTicking());
        CountDownLatch borrowed = new CountDownLatch(1);
        AtomicBoolean tookTheOther = new AtomicBoolean();
        Thread borrower = new Thread(() -> {
            RegionBorrow borrow = RegionBorrow.enter();
            borrow.borrow(regions, 200, 200);
            tookTheOther.set(borrow.size() == 1);
            borrow.borrow(regions, 0, 0);
            borrowed.countDown();
        });

        borrower.start();
        TestThreads.awaitParked(borrower);
        assertEquals(1, borrowed.getCount(), "the region in flight is not taken before its tick ends");
        assertTrue(tookTheOther.get(), "the idle region was taken without waiting");

        ticking.markNotTicking();
        TestThreads.await(borrowed);
        assertEquals(RegionState.TICKING, ticking.state());
        borrower.join();
    }

    @Test
    void aHeadTakesARegionOwedAMergeAndTheMergeRunsAtItsRelease() {
        simulated(regions, 0, 0);
        simulated(regions, 96, 0);
        Region<RegionTickData> west = regions.regionizer().regionAt(0, 0);
        Region<RegionTickData> east = regions.regionizer().regionAt(96, 0);

        assertNotSame(west, east);
        RegionBorrow borrow = RegionBorrow.enter();
        borrow.borrow(regions, 0, 0);
        simulated(regions, 32, 0);
        simulated(regions, 64, 0);
        borrow.borrow(regions, 96, 0);
        assertEquals(2, borrow.size(), "both regions are held, nothing folds meanwhile");
        assertNotSame(regions.regionizer().regionAt(0, 0), regions.regionizer().regionAt(96, 0));
        assertEquals(RegionState.TICKING, east.state());

        borrow.releaseAll();
        Region<RegionTickData> survivor = regions.regionizer().regionAt(96, 0);
        assertSame(survivor, regions.regionizer().regionAt(0, 0), "the merge ran at the release");
        assertEquals(RegionState.READY, survivor.state());
    }

    @Test
    void borrowAllWaitsForTheTickInFlightAndHoldsBothSidesOfTheMerge() throws InterruptedException {
        simulated(regions, 0, 0);
        simulated(regions, 96, 0);
        Region<RegionTickData> west = regions.regionizer().regionAt(0, 0);
        assertTrue(west.tryMarkTicking(), "a worker ticks the west region");
        simulated(regions, 32, 0);
        simulated(regions, 64, 0);
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger heldAfter = new AtomicInteger();

        Thread borrower = new Thread(() -> {
            RegionBorrow borrow = RegionBorrow.enter();
            borrow.borrowAll(regions);
            heldAfter.set(borrow.size());
            done.countDown();
            borrow.releaseAll();
        });

        borrower.start();
        TestThreads.awaitParked(borrower);
        assertEquals(1, done.getCount(), "borrowAll waits for the tick in flight");
        west.markNotTicking();
        TestThreads.await(done);
        borrower.join();
        assertEquals(2, heldAfter.get(), "both sides of the merge were held");
        assertSame(regions.regionizer().regionAt(96, 0), regions.regionizer().regionAt(0, 0), "the merge ran at the release");
    }

    @Test
    void lockingEveryRegionWithoutAContextLocksNothing() {
        simulated(regions, 0, 0);
        RegionBorrow.lockAll(regions);
        assertEquals(RegionState.READY, regions.regionizer().regionAt(0, 0).state());
    }

    @Test
    void borrowAllTakesEveryLiveRegion() {
        simulated(regions, 0, 0);
        simulated(regions, 200, 200);
        simulated(regions, -200, -200);
        RegionBorrow borrow = RegionBorrow.enter();
        borrow.borrowAll(regions);
        assertEquals(3, borrow.size());
        for (Region<RegionTickData> region : regions.regionizer().regionsView()) {
            assertEquals(RegionState.TICKING, region.state());
        }
    }

    @Test
    void aRegionHandsTheWorkOfAChunkAnotherThreadClaimedToThatThread() throws InterruptedException {
        ChunkPool pool = ChunkFixtures.pool(1);
        AtomicReference<ChunkOwners> owners = new AtomicReference<>();
        RegionTickData data = new RegionTickData(owners::get);
        ChunkFixtures.TestRegions ticked = new ChunkFixtures.TestRegions(data.inbox());
        ticked.tickOn(Thread.currentThread());
        owners.set(ChunkFixtures.owners(pool, ticked, (_, _, _) -> false, new GlobalScheduler(Runnable::run, () -> { }), _ -> 0));
        List<String> ran = new ArrayList<>();
        data.inbox().post(0, 0, Work.CHUNK, () -> ran.add("queued before the claim"));
        AtomicReference<ChunkClaim> claim = new AtomicReference<>();
        Thread claimer = new Thread(() -> claim.set(owners.get().borrow(0, 0)), "claimer");
        claimer.start();
        claimer.join();

        assertEquals(1, data.inbox().drain());
        assertEquals(List.of(), ran, "the region never runs it beside the claimer");
        assertEquals(1, claim.get().mail().size());
        pool.shutdown();
    }

    private static void simulated(LevelRegions regions, int chunkX, int chunkZ) {
        regions.changed(ChunkPos.pack(chunkX, chunkZ), ChunkLevel.MAX_LEVEL + 1, ChunkLevel.byStatus(FullChunkStatus.BLOCK_TICKING));
    }

}
