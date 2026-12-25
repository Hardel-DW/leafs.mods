package fr.hardel.leafs.ticking;

import org.jspecify.annotations.Nullable;

public interface ClockedTicks {

    @Nullable RegionTime leafs$clock();

    void leafs$clock(@Nullable RegionTime clock);
}
