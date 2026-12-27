package fr.hardel.leafs.region;

import java.util.List;

public interface RegionCallbacks<R> {
    R createData(Region<R> region);

    void born(Region<R> region);

    void died(Region<R> region);

    void merge(Region<R> from, Region<R> into);

    void split(Region<R> parent, List<Region<R>> children);

    void released(Region<R> region, long sectionKey);
}
