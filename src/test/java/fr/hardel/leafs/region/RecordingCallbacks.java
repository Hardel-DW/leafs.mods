package fr.hardel.leafs.region;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class RecordingCallbacks implements RegionCallbacks<Object> {
    final List<String> events = new ArrayList<>();
    final Set<Long> alive = new HashSet<>();

    @Override
    public Object createData(Region<Object> region) {
        return new Object();
    }

    @Override
    public void born(Region<Object> region) {
        alive.add(region.id());
    }

    @Override
    public void died(Region<Object> region) {
        alive.remove(region.id());
    }

    @Override
    public void merge(Region<Object> from, Region<Object> into) {
        events.add("merge #%s->#%s".formatted(from.id(), into.id()));
    }

    @Override
    public void split(Region<Object> parent, List<Region<Object>> children) {
        events.add("split #%s->%s".formatted(parent.id(), children.stream().map(Region::id).sorted().toList()));
    }

    @Override
    public void released(Region<Object> region, long sectionKey) {
    }
}
