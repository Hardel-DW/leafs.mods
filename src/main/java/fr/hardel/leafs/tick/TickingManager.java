package fr.hardel.leafs.tick;

import fr.hardel.leafs.Leafs;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.access.MinecraftServerAccess;
import fr.hardel.leafs.access.TickRateAccess;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.pool.ChunkPool;
import fr.hardel.leafs.chunk.pool.ChunkTask;
import fr.hardel.leafs.network.RegionNetworkTick;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import fr.hardel.leafs.thread.ThreadWaits;
import fr.hardel.leafs.thread.WatchdogKill;
import fr.hardel.leafs.tick.metrics.ServerMetrics;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.thread.BlockableEventLoop;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class TickingManager {
    private final MinecraftServer server;
    private final ServerMetrics metrics;
    private final LeafsWatchdog watchdog;
    private final RegionTickScheduler scheduler;
    private final ChunkPool chunkPool;
    private final OwnWork serverWork = new OwnWork(this::pollChunkWork);
    private final List<LevelRegions> levels = new CopyOnWriteArrayList<>();
    private volatile boolean halted;
    private volatile TickState state = TickState.INITIAL;

    public TickingManager(MinecraftServer server, LeafsConfig config) {
        this.server = server;
        this.metrics = new ServerMetrics(this::nanosPerTick);
        long warnNanos = config.debug().watchdogWarnNanos();
        this.watchdog = new LeafsWatchdog(warnNanos, () -> killAfterNanos(server), now -> ThreadWaits.stalled(now, warnNanos), Leafs.LOGGER::error, new WatchdogKill(server));
        this.scheduler = new RegionTickScheduler(new TickEpochs(config.effectiveRegionThreads(), this::drainAtTickEnd), config.debug().perRegionLogs(), watchdog, this::onRegionFailure);
        this.chunkPool = new ChunkPool(config.effectiveChunkThreads(), ChunkPool.PRIORITIES, this::onChunkTaskFailure);
        watchdog.start();
        scheduler.start();
    }

    public static TickingManager of(MinecraftServer server) {
        return ((MinecraftServerAccess) server).leafs$ticking();
    }

    private static long killAfterNanos(MinecraftServer server) {
        return server instanceof DedicatedServer dedicated && dedicated.getMaxTickLength() > 0 ? Duration.ofMillis(dedicated.getMaxTickLength()).toNanos() : 0L;
    }

    public ServerMetrics metrics() {
        return metrics;
    }

    public RegionTickScheduler scheduler() {
        return scheduler;
    }

    public ChunkPool chunkPool() {
        return chunkPool;
    }

    public List<LevelRegions> levels() {
        return levels;
    }

    public boolean halted() {
        return halted;
    }

    public TickState state() {
        return state;
    }

    public long nanosPerTick() {
        return state.nanosPerTick();
    }

    public boolean everyRegion(Predicate<RegionTime> test) {
        return levels.stream().allMatch(regions -> regions.everyRegion(test));
    }

    public void tickLevel(ServerLevel level, Runnable vanillaTick) {
        LevelRegions regions = LevelRegions.of(level);
        if (!levels.contains(regions)) {
            levels.add(regions);
        }

        regions.tick(vanillaTick);
    }

    public void forgetLevel(ServerLevel level) {
        LevelRegions regions = LevelRegions.of(level);
        levels.remove(regions);
        regions.retire();
    }

    public void tickPausedNetwork() {
        levels.forEach(regions -> RegionNetworkTick.drainPaused(regions.level()));
    }

    public void endServerTick(boolean ticked) {
        ServerTickRateManager rate = server.tickRateManager();
        TickRateAccess orders = (TickRateAccess) rate;
        state = new TickState(rate.tickrate(), rate.nanosecondsPerTick(), rate.isFrozen(), !ticked, orders.leafs$step(), orders.leafs$sprint());
    }

    public void runOnServer(Runnable task) {
        server.schedule(server.wrapRunnable(task));
    }

    public void await(BooleanSupplier done) {
        await(done, () -> false);
    }

    public void await(BooleanSupplier done, BooleanSupplier help) {
        if (GameThreads.isServer()) {
            serverWork.until(done, help);
            return;
        }

        WorldTickContext mine = WorldTickContext.current();
        new OwnWork(() -> mine != null && mine.region().data().inbox().pollChunkWork()).until(done, help);
    }

    private boolean pollChunkWork() {
        boolean worked = false;
        for (ServerLevel level : server.getAllLevels()) {
            worked |= level.getChunkSource().pollTask();
        }

        return worked;
    }

    private void drainAtTickEnd() {
        for (LevelRegions regions : levels) {
            LevelChunks.of(regions.level()).graphs().drain();
        }
    }

    public void haltTicking() {
        boolean crashed = server.isRunning() || BlockableEventLoop.delayedCrash != null;
        BlockableEventLoop.delayedCrash = null;
        scheduler.shutdown(crashed, serverWork);
        halted = true;
        server.managedBlock(() -> server.getPendingTasksCount() == 0 && levels.stream().noneMatch(LevelRegions::hasMail));
    }

    public void shutdown() {
        chunkPool.shutdown();
        watchdog.stop();
    }

    private void onChunkTaskFailure(ChunkTask task, Throwable failure) {
        Leafs.LOGGER.error("Chunk task {} failed on {} - stopping the server", task, Thread.currentThread().getName(), failure);
        BlockableEventLoop.relayDelayCrash(CrashReport.forThrowable(failure, "Leafs chunk task %s".formatted(task)));
    }

    private void onRegionFailure(RegionTicker ticker, Throwable failure) {
        CrashReport report = failure instanceof ReportedException reported ? reported.getReport() : CrashReport.forThrowable(failure, "Ticking Leafs region");
        ticker.fillCrashReportCategory(report.addCategory("Leafs region").setDetail("Thread", Thread.currentThread().getName()));
        BlockableEventLoop.relayDelayCrash(report);
    }
}
