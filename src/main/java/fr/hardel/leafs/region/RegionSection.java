package fr.hardel.leafs.region;

import java.util.concurrent.atomic.AtomicBoolean;

final class RegionSection<R> {
    private final long key;
    private int chunkCount;
    private int nonEmptyNeighbours;
    private volatile Region<R> region;
    private final AtomicBoolean changed = new AtomicBoolean();

    RegionSection(long key, int nonEmptyNeighbours) {
        this.key = key;
        this.nonEmptyNeighbours = nonEmptyNeighbours;
    }

    long key() {
        return key;
    }

    boolean isEmpty() {
        return chunkCount == 0;
    }

    int chunkCount() {
        return chunkCount;
    }

    void addChunk() {
        chunkCount++;
    }

    void removeChunk() {
        chunkCount--;
    }

    int nonEmptyNeighbours() {
        return nonEmptyNeighbours;
    }

    void gainedNonEmptyNeighbour() {
        nonEmptyNeighbours++;
    }

    void lostNonEmptyNeighbour() {
        nonEmptyNeighbours--;
    }

    Region<R> region() {
        return region;
    }

    void setRegion(Region<R> region) {
        this.region = region;
    }

    boolean markChanged() {
        return changed.compareAndSet(false, true);
    }

    void readAgain() {
        changed.set(false);
    }
}
