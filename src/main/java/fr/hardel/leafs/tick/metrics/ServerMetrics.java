package fr.hardel.leafs.tick.metrics;

import fr.hardel.leafs.tick.metrics.TickStages.TickFamily;

import java.util.concurrent.atomic.LongAccumulator;
import java.util.function.LongSupplier;

public final class ServerMetrics {
    private final DeferStats deferStats = new DeferStats();
    private final StageTimings globalStages;
    private final MinuteCounter packetsIn = new MinuteCounter();
    private final MinuteCounter packetsOut = new MinuteCounter();
    private final MinuteCounter chunkLoads = new MinuteCounter();
    private final MinuteCounter chunkUnloads = new MinuteCounter();
    private final MinuteCounter chunksFull = new MinuteCounter();
    private final MinuteCounter sharedPlayers = new MinuteCounter();
    private final MinuteCounter chunkWaits = new MinuteCounter();
    private final LongAccumulator longestChunkWaitNanos = new LongAccumulator(Math::max, 0L);

    public ServerMetrics(LongSupplier periodNanos) {
        this.globalStages = new StageTimings(TickStages.count(TickFamily.GLOBAL), periodNanos);
    }

    public DeferStats deferStats() {
        return deferStats;
    }

    public StageTimings globalStages() {
        return globalStages;
    }

    public MinuteCounter packetsIn() {
        return packetsIn;
    }

    public MinuteCounter packetsOut() {
        return packetsOut;
    }

    public MinuteCounter chunkLoads() {
        return chunkLoads;
    }

    public MinuteCounter chunkUnloads() {
        return chunkUnloads;
    }

    public MinuteCounter chunksFull() {
        return chunksFull;
    }

    public void chunkWaited(long nanos) {
        chunkWaits.increment();
        longestChunkWaitNanos.accumulate(nanos);
    }

    public MinuteCounter chunkWaits() {
        return chunkWaits;
    }

    public long longestChunkWaitNanos() {
        return longestChunkWaitNanos.get();
    }

    public MinuteCounter sharedPlayers() {
        return sharedPlayers;
    }
}
