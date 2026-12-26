package fr.hardel.leafs.access;

import fr.hardel.leafs.tick.RegionTime;
import org.jspecify.annotations.Nullable;

public interface LevelChunkTicksAccess {

    @Nullable RegionTime leafs$clock();

    void leafs$clock(@Nullable RegionTime clock);
}
