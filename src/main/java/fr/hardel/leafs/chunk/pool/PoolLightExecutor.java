package fr.hardel.leafs.chunk.pool;

import fr.hardel.firefly.Firefly;
import fr.hardel.firefly.schedule.LightExecutor;
import fr.hardel.leafs.chunk.LevelChunks;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.chunk.status.ChunkStatus;

public final class PoolLightExecutor implements LightExecutor {
    private PoolLightExecutor() {}

    public static void lendToFirefly() {
        Firefly.lendThreads(new PoolLightExecutor());
    }

    @Override
    public void execute(LightChunkGetter level, int chunkX, int chunkZ, Runnable task) {
        LevelChunks.of((ServerLevel) level.getLevel()).placement().onPool(ChunkTask.Kind.LIGHT, ChunkStatus.LIGHT, chunkX, chunkZ, RADIUS, task);
    }
}
