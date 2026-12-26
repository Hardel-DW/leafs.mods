package fr.hardel.leafs.entity;

import fr.hardel.leafs.access.ServerLevelAccess;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.owner.Work;
import fr.hardel.leafs.tick.LevelRegions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;

public final class RegionEntityPersistence {
    private final ServerLevel level;
    private final PersistentEntitySectionManager<Entity> manager;

    public RegionEntityPersistence(ServerLevel level) {
        this.level = level;
        this.manager = level.entityManager;
    }

    public static RegionEntityPersistence of(ServerLevel level) {
        return ((ServerLevelAccess) level).leafs$entityPersistence();
    }

    public void deliver(ChunkPos pos, Runnable delivery) {
        LevelChunks.of(level).owners().submit(pos.x(), pos.z(), Work.CHUNK, delivery);
    }

    public void unloadHiddenLater(long chunkKey) {
        LevelChunks.of(level).owners().later(ChunkPos.getX(chunkKey), ChunkPos.getZ(chunkKey), Work.CHUNK, () -> {
            if (manager.chunksToUnload.contains(chunkKey) && !unload(chunkKey)) {
                unloadHiddenLater(chunkKey);
                return;
            }

            manager.chunksToUnload.remove(chunkKey);
        });
    }

    public void saveChunkOnOwner(long chunkKey) {
        if (manager.chunkVisibility.get(chunkKey) == Visibility.HIDDEN) {
            unload(chunkKey);
            return;
        }

        manager.storeChunkSections(chunkKey, _ -> {});
    }

    public void drainPendingLoadsInline() {
        while (level.getChunkSource().pollTask()) {}
        LevelRegions.of(level).drainInboxes();
    }

    private boolean unload(long chunkKey) {
        return manager.chunkVisibility.get(chunkKey) != Visibility.HIDDEN || manager.processChunkUnload(chunkKey);
    }
}
