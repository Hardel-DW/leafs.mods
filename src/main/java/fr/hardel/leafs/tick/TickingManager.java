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
import fr.hardel.leafs.thread.GlobalScheduler;
import fr.hardel.leafs.thread.LeafsWatchdog;
import fr.hardel.leafs.thread.OwnWork;
import fr.hardel.leafs.thread.ThreadWaits;
import fr.hardel.leafs.thread.WatchdogKill;
import fr.hardel.leafs.tick.metrics.ServerMetrics;
import fr.hardel.leafs.tick.metrics.TickStages.TickStage;
import net.minecraft.CrashReport;
import net.minecraft.ReportedException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.thread.BlockableEventLoop;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

public final class TickingManager {
    private final MinecraftServer server;
    private final ServerMetrics metrics;
    private final LeafsWatchdog watchdog;
    private final RegionTickScheduler scheduler;
    private final ChunkPool chunkPool;
    private final GlobalScheduler globalScheduler = new GlobalScheduler(task -> RegionBorrow.hold(_ -> {
        task.run();
        return null;
    }), this::wakeServer);
    private final OwnWork serverWork = new OwnWork(this::pumpServer);
    private final Map<ServerLevel, LevelTickUnit> levelUnits = new ConcurrentHashMap<>();
    private final AtomicLong nextUnitId = new AtomicLong(1);
    private final AtomicReference<CrashReport> regionCrash = new AtomicReference<>();
    private volatile boolean globalTicking;
    private volatile boolean halted;
    private volatile TickState state = TickState.INITIAL;

    public TickingManager(MinecraftServer server, LeafsConfig config) {
        this.server = server;
        this.metrics = new ServerMetrics(this::nanosPerTick);
        long warnNanos = config.debug().watchdogWarnNanos();
        this.watchdog = new LeafsWatchdog(warnNanos, () -> killAfterNanos(server), now -> ThreadWaits.stalled(now, warnNanos), Leafs.LOGGER::error, new WatchdogKill(server));
        this.scheduler = new RegionTickScheduler(new TickEpochs(config.effectiveRegionThreads(), this::drainAtTickEnd), config.debug().perRegionLogs(), watchdog, this::onRegionTickFailure);
        this.chunkPool = new ChunkPool(config.effectiveChunkThreads(), ChunkPool.PRIORITIES, this::onChunkTaskFailure);
        watchdog.start();
        scheduler.start();

        Leafs.LOGGER.info("Leafs ticking live - {} region workers and {} chunk workers; regions tick free-running, the serial remainder stays on the server thread",
            config.effectiveRegionThreads(), config.effectiveChunkThreads());
    }

    private static long killAfterNanos(MinecraftServer server) {
        return server instanceof DedicatedServer dedicated && dedicated.getMaxTickLength() > 0 ? Duration.ofMillis(dedicated.getMaxTickLength()).toNanos() : 0L;
    }

    public static TickingManager of(MinecraftServer server) {
        return ((MinecraftServerAccess) server).leafs$ticking();
    }

    public ServerMetrics metrics() {
        return metrics;
    }

    public RegionTickScheduler scheduler() {
        return scheduler;
    }

    private void wakeServer() {
        LockSupport.unpark(server.getRunningThread());
    }

    private void drainAtTickEnd() {
        for (ServerLevel level : levelUnits.keySet()) {
            LevelChunks.of(level).graphs().drain();
        }
    }

    public LevelTickUnit unitOf(ServerLevel level) {
        return levelUnits.get(level);
    }

    public void markSerial(ServerLevel level, TickStage stage) {
        LevelTickUnit unit = levelUnits.get(level);
        if (unit != null) {
            unit.stages().mark(stage);
        }
    }

    public GlobalScheduler globalScheduler() {
        return globalScheduler;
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
        for (LevelTickUnit unit : levelUnits.values()) {
            if (!unit.regions().all(test)) {
                return false;
            }
        }

        return true;
    }

    public void throwRegionCrash() {
        CrashReport crash = regionCrash.get();
        if (crash != null) {
            throw new ReportedException(crash);
        }
    }

    public void endServerTick(boolean ticked) {
        ServerTickRateManager rate = server.tickRateManager();
        TickRateAccess orders = (TickRateAccess) rate;
        state = new TickState(rate.tickrate(), rate.nanosecondsPerTick(), rate.isFrozen(), !ticked, orders.leafs$step(), orders.leafs$sprint());
        globalScheduler.resetBudget();
    }

    public ChunkPool chunkPool() {
        return chunkPool;
    }

    public boolean pumpDiverted() {
        return globalTicking && GameThreads.isServer() && globalScheduler.drain();
    }

    public void await(BooleanSupplier done) {
        await(done, OwnWork.NO_HELP);
    }

    public void await(BooleanSupplier done, BooleanSupplier help) {
        if (GameThreads.isServer()) {
            serverWork.until(done, help);
            return;
        }

        WorldTickContext mine = WorldTickContext.current();
        new OwnWork(() -> mine != null && mine.region().data().inbox().pollChunkWork()).until(done, help);
    }

    private boolean pumpServer() {
        boolean worked = globalScheduler.drain();
        for (ServerLevel level : server.getAllLevels()) {
            worked |= level.getChunkSource().pollTask();
        }

        return worked;
    }

    public boolean divertExecute(Runnable task) {
        if (!globalTicking || GameThreads.isServer()) {
            return false;
        }

        if (GameThreads.isGameWorker()) {
            task.run();
            return true;
        }

        globalScheduler.run(task);
        return true;
    }

    public Collection<LevelTickUnit> units() {
        return levelUnits.values();
    }

    public void tickLevel(ServerLevel level, Runnable vanillaTick) {
        globalTicking = true;
        levelUnits.computeIfAbsent(level, _ -> new LevelTickUnit(nextUnitId.getAndIncrement(), level, this)).tick(vanillaTick);
    }

    public void forgetLevel(ServerLevel level) {
        levelUnits.remove(level);
        LevelRegions.of(level).retire();
    }

    public void tickPausedNetwork() {
        levelUnits.keySet().forEach(RegionNetworkTick::drainPaused);
    }

    private void drainRegionTasks() {
        int drained;
        do {
            drained = 0;
            for (ServerLevel level : server.getAllLevels()) {
                drained += LevelRegions.of(level).drainInboxes();
            }
        } while (drained > 0);
    }

    public void haltTicking() {
        scheduler.shutdown(server.isRunning() || BlockableEventLoop.delayedCrash != null, serverWork);
        halted = true;
        drainRegionTasks();
        globalScheduler.drainAll();
    }

    public void shutdown() {
        chunkPool.shutdown();
        globalTicking = false;
        globalScheduler.drainAll();
        watchdog.stop();
    }

    private void onChunkTaskFailure(ChunkTask task, Throwable failure) {
        Leafs.LOGGER.error("Chunk task {} failed on {} - stopping the server", task, Thread.currentThread().getName(), failure);
        BlockableEventLoop.relayDelayCrash(CrashReport.forThrowable(failure, "Leafs chunk task %s".formatted(task)));
    }

    private void onRegionTickFailure(TickHandle handle, Throwable failure) {
        handle.cancel();
        CrashReport report = failure instanceof ReportedException reported ? reported.getReport() : CrashReport.forThrowable(failure, "Ticking Leafs region");
        handle.fillCrashReportCategory(report.addCategory("Leafs region").setDetail("Thread", Thread.currentThread().getName()));
        if (!regionCrash.compareAndSet(null, report)) {
            regionCrash.get().getException().addSuppressed(report.getException());
        }
    }
}
