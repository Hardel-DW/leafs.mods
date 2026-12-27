package fr.hardel.leafs.region;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

public final class Region<R> {
    private final long id;
    private final Regionizer<R> regionizer;
    private final R data;
    private final AtomicInteger holdsAsked = new AtomicInteger();
    final LongOpenHashSet sectionKeys = new LongOpenHashSet();
    final LongOpenHashSet deadSectionKeys = new LongOpenHashSet();
    final Queue<RegionSection<R>> changed = new ConcurrentLinkedQueue<>();
    Set<Region<R>> group = Set.of(this);
    private Runnable waitingStart;
    private volatile RegionState state = RegionState.READY;
    private volatile Thread tickingThread;

    Region(long id, Regionizer<R> regionizer, RegionCallbacks<R> callbacks) {
        this.id = id;
        this.regionizer = regionizer;
        this.data = callbacks.createData(this);
    }

    public long id() {
        return id;
    }

    public R data() {
        return data;
    }

    public RegionState state() {
        return state;
    }

    public Thread tickingThread() {
        return tickingThread;
    }

    public boolean tryMarkTicking() {
        return regionizer.take(this, this::startable);
    }

    public boolean tryHold() {
        return regionizer.take(this, this::idle);
    }

    public void askHold() {
        holdsAsked.incrementAndGet();
    }

    public void holdAnswered() {
        holdsAsked.decrementAndGet();
    }

    public void whenStartable(Runnable start) {
        regionizer.exclusively(() -> {
            waitingStart = start;
            wake();
        });
    }

    public void markNotTicking() {
        regionizer.exclusively(() -> regionizer.release(this));
    }

    public void takeChanged(LongConsumer section) {
        for (RegionSection<R> next = changed.poll(); next != null; next = changed.poll()) {
            next.readAgain();
            if (next.region() == this) {
                section.accept(next.key());
            }
        }
    }

    public boolean covers(long sectionKey) {
        return sectionKeys.contains(sectionKey);
    }

    public int sectionCount() {
        return regionizer.read(sectionKeys::size);
    }

    public int deadSectionCount() {
        return regionizer.read(deadSectionKeys::size);
    }

    public int chunkCount() {
        return regionizer.read(() -> regionizer.chunkCountOf(this));
    }

    public long[] sectionKeySnapshot() {
        return regionizer.read(sectionKeys::toLongArray);
    }

    boolean asleep() {
        return waitingStart != null;
    }

    void wake() {
        if (!asleep() || !startable()) {
            return;
        }

        Runnable start = waitingStart;
        waitingStart = null;
        start.run();
    }

    void setState(RegionState state) {
        this.state = state;
        this.tickingThread = state == RegionState.TICKING ? Thread.currentThread() : null;
    }

    private boolean idle() {
        return state == RegionState.READY;
    }

    private boolean startable() {
        return idle() && group.size() == 1 && holdsAsked.get() == 0;
    }

    @Override
    public String toString() {
        Thread ticker = tickingThread;
        return "Region[#%s %s sections=%s%s]".formatted(id, state, sectionKeys.size(), ticker == null ? "" : " on thread '%s'".formatted(ticker.getName()));
    }
}
