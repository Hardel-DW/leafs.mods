package fr.hardel.leafs.access;

import fr.hardel.leafs.entity.EntityTeleports;
import fr.hardel.leafs.entity.RegionEntityPersistence;

public interface ServerLevelEntityAccess {

    EntityTeleports leafs$entityTeleports();

    RegionEntityPersistence leafs$entityPersistence();
}
