package fr.hardel.leafs.chunk.owner;

import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.metrics.DeferReason;
import fr.hardel.leafs.tick.metrics.DeferStats;
import net.minecraft.server.level.ServerLevel;

import java.util.function.BooleanSupplier;

public record DeferredWork(ChunkOwners owners, DeferStats stats, int chunkX, int chunkZ, DeferReason reason, BooleanSupplier revalidation, Runnable task) {

    public static DeferredWork owner(ServerLevel level, DeferReason reason, int chunkX, int chunkZ, Runnable task) {
        DeferStats stats = TickingManager.of(level.getServer()).metrics().deferStats();
        return new DeferredWork(LevelChunks.of(level).owners(), stats, chunkX, chunkZ, reason, () -> true, task);
    }

    public DeferredWork validIf(BooleanSupplier check) {
        return new DeferredWork(owners, stats, chunkX, chunkZ, reason, check, task);
    }

    public boolean submit() {
        if (owners.submit(chunkX, chunkZ, Work.GAME, this::execute)) {
            return false;
        }

        stats.countDeferral(reason);
        return true;
    }

    public void later() {
        owners.later(chunkX, chunkZ, Work.GAME, this::execute);
        stats.countDeferral(reason);
    }

    private void execute() {
        if (!revalidation.getAsBoolean()) {
            stats.countDrop(reason);
            return;
        }

        task.run();
    }
}
