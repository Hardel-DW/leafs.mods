package fr.hardel.leafs.region;

import fr.hardel.excess.ConcurrentLong2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongConsumer;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.SequencedSet;
import java.util.Set;
import java.util.concurrent.locks.StampedLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

public final class Regionizer<R> {
    private static final int DEAD_SECTION_DIVISOR = 6;
    private final int sectionShift;
    final int mergeRadius;
    final int bufferRadius;
    private final RegionCallbacks<R> callbacks;
    private final StampedLock lock = new StampedLock();
    final ConcurrentLong2ObjectMap<RegionSection<R>> sections = new ConcurrentLong2ObjectMap<>();
    private final ConcurrentLong2ObjectMap<Region<R>> regionsById = new ConcurrentLong2ObjectMap<>();
    private final Collection<Region<R>> regionsView = Collections.unmodifiableCollection(regionsById.values());
    private long nextRegionId = 1;

    public Regionizer(int sectionShift, int mergeRadius, int bufferRadius, RegionCallbacks<R> callbacks) {
        this.sectionShift = sectionShift;
        this.mergeRadius = mergeRadius;
        this.bufferRadius = bufferRadius;
        this.callbacks = callbacks;
    }

    public int sectionShift() {
        return sectionShift;
    }

    public long sectionOf(int chunkX, int chunkZ) {
        return CoordinateKey.pack(chunkX >> sectionShift, chunkZ >> sectionShift);
    }

    public Collection<Region<R>> regionsView() {
        return regionsView;
    }

    public @Nullable Region<R> regionAt(int chunkX, int chunkZ) {
        long key = sectionOf(chunkX, chunkZ);
        long stamp = lock.tryOptimisticRead();
        Region<R> region = ownerOf(key);
        return lock.validate(stamp) ? region : read(() -> ownerOf(key));
    }

    public void addChunk(int chunkX, int chunkZ) {
        long key = sectionOf(chunkX, chunkZ);
        RegionSection<R> section = sections.get(key);
        if (section != null && !section.isEmpty()) {
            section.addChunk();
            return;
        }

        exclusively(() -> addFirstChunk(key));
    }

    public void removeChunk(int chunkX, int chunkZ) {
        RegionSection<R> section = sections.get(sectionOf(chunkX, chunkZ));
        if (section.chunkCount() > 1) {
            section.removeChunk();
            return;
        }

        exclusively(() -> removeLastChunk(section));
    }

    public void markChanged(int chunkX, int chunkZ) {
        markSection(sectionOf(chunkX, chunkZ));
    }

    public void markSection(long sectionKey) {
        RegionSection<R> section = sections.get(sectionKey);
        if (section == null || !section.markChanged()) {
            return;
        }

        Region<R> region = section.region();
        if (region == null) {
            section.readAgain();
            return;
        }

        region.changed.add(section);
    }

    public void exclusively(Runnable change) {
        long stamp = lock.writeLock();
        try {
            change.run();
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    <T> T read(Supplier<T> body) {
        long stamp = lock.readLock();
        try {
            return body.get();
        } finally {
            lock.unlockRead(stamp);
        }
    }

    boolean take(Region<R> region, BooleanSupplier allowed) {
        long stamp = lock.writeLock();
        try {
            if (!allowed.getAsBoolean()) {
                return false;
            }

            region.setState(RegionState.TICKING);
            return true;
        } finally {
            lock.unlockWrite(stamp);
        }
    }

    void release(Region<R> region) {
        region.setState(RegionState.READY);
        if (region.group.size() > 1) {
            mergeOnceIdle(region.group);
            return;
        }

        int dead = region.deadSectionKeys.size();
        if (dead == 0 || dead * DEAD_SECTION_DIVISOR < region.sectionKeys.size()) {
            region.wake();
            return;
        }

        removeDeadSections(region);
        split(region, connectedComponents(region));
    }

    int chunkCountOf(Region<R> region) {
        return region.sectionKeys.longStream().mapToInt(key -> sections.get(key).chunkCount()).sum();
    }

    private void addFirstChunk(long key) {
        List<RegionSection<R>> created = new ArrayList<>();
        sectionAt(key, created).addChunk();
        forEachAround(key, bufferRadius, neighbourKey -> {
            RegionSection<R> neighbour = sectionAt(neighbourKey, created);
            if (neighbourKey != key) {
                neighbour.gainedNonEmptyNeighbour();
            }

            if (neighbour.region() != null) {
                neighbour.region().deadSectionKeys.remove(neighbourKey);
            }
        });

        SequencedSet<Region<R>> nearby = regionsNear(key);
        if (nearby.isEmpty()) {
            callbacks.born(createRegion(created));
            return;
        }

        created.forEach(section -> assign(section, nearby.getFirst()));
        if (nearby.size() > 1) {
            nearby.forEach(region -> region.group = nearby);
            mergeOnceIdle(nearby);
        }
    }

    private void removeLastChunk(RegionSection<R> section) {
        section.removeChunk();
        forEachAround(section.key(), bufferRadius, key -> {
            RegionSection<R> neighbour = sections.get(key);
            if (neighbour != section) {
                neighbour.lostNonEmptyNeighbour();
            }

            if (neighbour.isEmpty() && neighbour.nonEmptyNeighbours() == 0) {
                neighbour.region().deadSectionKeys.add(key);
            }
        });
    }

    private SequencedSet<Region<R>> regionsNear(long key) {
        SequencedSet<Region<R>> nearby = new LinkedHashSet<>();
        forEachAround(key, mergeRadius + bufferRadius, around -> {
            Region<R> region = ownerOf(around);
            if (region != null) {
                nearby.addAll(region.group);
            }
        });

        return nearby;
    }

    private void mergeOnceIdle(Set<Region<R>> group) {
        if (group.stream().anyMatch(region -> region.state() == RegionState.TICKING)) {
            return;
        }

        Region<R> survivor = Collections.max(group, Comparator.comparingInt(region -> region.sectionKeys.size()));
        for (Region<R> region : group) {
            if (region != survivor) {
                merge(region, survivor);
            }
        }

        survivor.group = Set.of(survivor);
        survivor.wake();
    }

    private void merge(Region<R> from, Region<R> into) {
        from.sectionKeys.forEach(key -> assign(sections.get(key), into));
        into.deadSectionKeys.addAll(from.deadSectionKeys);
        callbacks.merge(from, into);
        destroy(from);
    }

    private void split(Region<R> parent, List<List<RegionSection<R>>> components) {
        if (components.size() == 1) {
            parent.wake();
            return;
        }

        List<Region<R>> children = components.stream().map(this::createRegion).toList();
        if (!children.isEmpty()) {
            callbacks.split(parent, children);
        }

        destroy(parent);
        children.forEach(callbacks::born);
    }

    private Region<R> createRegion(List<RegionSection<R>> owned) {
        Region<R> region = new Region<>(nextRegionId++, this, callbacks);
        regionsById.put(region.id(), region);
        owned.forEach(section -> assign(section, region));
        return region;
    }

    private void destroy(Region<R> region) {
        region.setState(RegionState.DEAD);
        region.sectionKeys.clear();
        region.deadSectionKeys.clear();
        regionsById.remove(region.id());
        callbacks.died(region);
    }

    private void assign(RegionSection<R> section, Region<R> region) {
        section.setRegion(region);
        region.sectionKeys.add(section.key());
        section.markChanged();
        region.changed.add(section);
    }

    private void removeDeadSections(Region<R> region) {
        region.deadSectionKeys.forEach(key -> {
            sections.remove(key).setRegion(null);
            region.sectionKeys.remove(key);
            callbacks.released(region, key);
        });
        region.deadSectionKeys.clear();
    }

    private List<List<RegionSection<R>>> connectedComponents(Region<R> region) {
        List<List<RegionSection<R>>> components = new ArrayList<>();
        LongOpenHashSet remaining = new LongOpenHashSet(region.sectionKeys);
        while (!remaining.isEmpty()) {
            components.add(takeComponent(remaining));
        }

        return components;
    }

    private List<RegionSection<R>> takeComponent(LongOpenHashSet remaining) {
        List<RegionSection<R>> component = new ArrayList<>();
        LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        queue.enqueue(remaining.iterator().nextLong());
        while (!queue.isEmpty()) {
            forEachAround(queue.dequeueLong(), Math.max(mergeRadius, bufferRadius), key -> {
                if (remaining.remove(key)) {
                    component.add(sections.get(key));
                    queue.enqueue(key);
                }
            });
        }

        return component;
    }

    private RegionSection<R> sectionAt(long key, List<RegionSection<R>> created) {
        RegionSection<R> known = sections.get(key);
        if (known != null) {
            return known;
        }

        RegionSection<R> section = new RegionSection<>(key);
        sections.put(key, section);
        created.add(section);
        return section;
    }

    private @Nullable Region<R> ownerOf(long sectionKey) {
        RegionSection<R> section = sections.get(sectionKey);
        return section == null ? null : section.region();
    }

    private static void forEachAround(long key, int radius, LongConsumer visit) {
        int sectionX = CoordinateKey.x(key);
        int sectionZ = CoordinateKey.z(key);
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                visit.accept(CoordinateKey.pack(sectionX + dx, sectionZ + dz));
            }
        }
    }
}
