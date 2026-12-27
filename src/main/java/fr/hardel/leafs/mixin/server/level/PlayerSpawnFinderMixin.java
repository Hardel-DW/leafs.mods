package fr.hardel.leafs.mixin.server.level;

import fr.hardel.leafs.chunk.LevelChunks;
import net.minecraft.server.level.PlayerSpawnFinder;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.concurrent.Executor;

@Mixin(PlayerSpawnFinder.class)
public abstract class PlayerSpawnFinderMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @ModifyArg(method = "scheduleCandidate", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;whenCompleteAsync(Ljava/util/function/BiConsumer;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"), index = 1)
    private Executor leafs$searchOnThePool(Executor server) {
        return LevelChunks.of(level).pool();
    }
}
