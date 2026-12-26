package fr.hardel.leafs.tick.metrics;

import fr.hardel.leafs.tick.metrics.TickStages.TickFamily;

import java.util.function.LongSupplier;

public final class ServerMetrics {
    private final DeferStats deferStats = new DeferStats();
    private final StageTimings globalStages;
    private final MinuteCounter packetsIn = new MinuteCounter();
    private final MinuteCounter packetsOut = new MinuteCounter();
    private final MinuteCounter chunkLoads = new MinuteCounter();
    private final MinuteCounter chunkUnloads = new MinuteCounter();
    private final MinuteCounter sharedPlayers = new MinuteCounter();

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

    public MinuteCounter sharedPlayers() {
        return sharedPlayers;
    }
}
