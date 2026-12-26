package fr.hardel.leafs.mixin.server.network;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.config.PrepareSpawnTask;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.concurrent.CompletableFuture;

@Mixin(targets = "net.minecraft.server.network.config.PrepareSpawnTask$Preparing")
public abstract class PrepareSpawnTaskPreparingMixin {

    @Shadow
    @Final
    private ServerLevel spawnLevel;

    @Shadow
    @Final
    private CompletableFuture<Vec3> spawnPosition;

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/progress/LevelLoadListener;finish(Lnet/minecraft/server/level/progress/LevelLoadListener$Stage;)V"), cancellable = true)
    private void leafs$holdForSpawnEntities(CallbackInfoReturnable<Object> callbackInfo) {
        ChunkPos center = ChunkPos.containing(BlockPos.containing(spawnPosition.join()));
        if (ChunkPos.rangeClosed(center, PrepareSpawnTask.PREPARE_CHUNK_RADIUS).anyMatch(chunk -> !spawnLevel.areEntitiesLoaded(chunk.pack()))) {
            callbackInfo.setReturnValue(null);
        }
    }
}
