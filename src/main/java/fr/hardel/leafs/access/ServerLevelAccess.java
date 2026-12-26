package fr.hardel.leafs.access;

import fr.hardel.leafs.entity.EntityTeleports;
import fr.hardel.leafs.entity.RegionEntityPersistence;
import fr.hardel.leafs.tick.LevelRegions;

public interface ServerLevelAccess {
    LevelRegions leafs$regions();

    EntityTeleports leafs$entityTeleports();

    RegionEntityPersistence leafs$entityPersistence();
}
