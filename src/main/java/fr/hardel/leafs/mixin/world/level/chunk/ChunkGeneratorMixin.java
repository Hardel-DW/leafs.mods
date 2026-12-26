package fr.hardel.leafs.mixin.world.level.chunk;

import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.concurrent.Executor;

@Mixin({ChunkGenerator.class, NoiseBasedChunkGenerator.class})
public abstract class ChunkGeneratorMixin {
    @ModifyArg(method = {"createNoiseBiomes", "createBiomes", "createStructures", "buildTerrain"}, at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;supplyAsync(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"), index = 1)
    private Executor leafs$inLine(Executor workerMain) {
        return Runnable::run;
    }
}
