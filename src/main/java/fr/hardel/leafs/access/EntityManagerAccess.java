package fr.hardel.leafs.access;

import fr.hardel.leafs.entity.RegionEntityPersistence;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.entity.Visibility;

public interface EntityManagerAccess {

    void leafs$bindPersistence(RegionEntityPersistence persistence);

    Visibility leafs$visibility(long chunkKey);

    boolean leafs$unloadChunk(long chunkKey);

    boolean leafs$storeChunk(long chunkKey);

    LongSet leafs$chunksToUnload();
}
