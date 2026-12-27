package fr.hardel.leafs.tick;

import fr.hardel.leafs.chunk.owner.RegionInbox;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionState;
import fr.hardel.leafs.tick.metrics.StageTimings;
import fr.hardel.leafs.tick.metrics.TickStages;
import fr.hardel.leafs.tick.metrics.TickStages.TickFamily;
import net.minecraft.CrashReportCategory;

import java.util.Optional;
import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

public final class RegionTicker implements Delayed {
    private final Region<RegionTicker> region;
    private final String dimension;
    private final RegionWorldData worldData;
    private final RegionInbox inbox;
    private final StageTimings stages;
    private final Consumer<RegionTicker> body;
    private volatile int chunkCount;
    private volatile int entityCount;
    private volatile boolean retired;
    private volatile long startNanos = System.nanoTime();
    private long lastEndNanos = startNanos;

    public RegionTicker(Region<RegionTicker> region, String dimension, RegionWorldData worldData, RegionInbox inbox, LongSupplier nanosPerTick, Consumer<RegionTicker> body) {
        this.region = region;
        this.dimension = dimension;
        this.worldData = worldData;
        this.inbox = inbox;
        this.stages = new StageTimings(TickStages.count(TickFamily.REGION), nanosPerTick);
        this.body = body;
    }

    public Region<RegionTicker> region() {
        return region;
    }

    public long id() {
        return region.id();
    }

    public String dimension() {
        return dimension;
    }

    public RegionWorldData worldData() {
        return worldData;
    }

    public RegionInbox inbox() {
        return inbox;
    }

    public StageTimings stages() {
        return stages;
    }

    public int chunkCount() {
        return chunkCount;
    }

    public int entityCount() {
        return entityCount;
    }

    public boolean alive() {
        return !retired && region.state() != RegionState.DEAD;
    }

    void retire() {
        retired = true;
    }

    void join(RegionTicker other) {
        worldData.join(other.worldData);
        other.inbox.handOver(_ -> Optional.of(inbox));
    }

    boolean tick() {
        if (!region.tryMarkTicking()) {
            return false;
        }

        try {
            body.accept(this);
        } finally {
            lastEndNanos = System.nanoTime();
            region.markNotTicking();
        }

        return true;
    }

    long lateNanos(long nowNanos) {
        return nowNanos - startNanos;
    }

    long restedNanos() {
        return startNanos - lastEndNanos;
    }

    void countContent() {
        chunkCount = worldData.chunks().simulated().size();
        entityCount = worldData.entities().size();
    }

    void startNow() {
        startNanos = System.nanoTime();
    }

    void startNextPeriod() {
        startNanos = Math.max(System.nanoTime(), startNanos + worldData.time().nextStartDelayNanos());
    }

    public void fillCrashReportCategory(CrashReportCategory category) {
        category.setDetail("Id", id()).setDetail("Dimension", dimension).setDetail("Tick", worldData.time().currentTick());
    }

    @Override
    public long getDelay(TimeUnit unit) {
        return unit.convert(startNanos - System.nanoTime(), TimeUnit.NANOSECONDS);
    }

    @Override
    public int compareTo(Delayed other) {
        return Long.compare(startNanos, ((RegionTicker) other).startNanos);
    }
}
