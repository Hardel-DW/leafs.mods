package fr.hardel.leafs.mixin.world.level.chunk.storage;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.excess.ConcurrentLong2ObjectMap;
import fr.hardel.leafs.thread.SharedStateMonitor;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.SectionStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

@Mixin(SectionStorage.class)
public abstract class SectionStorageMixin<R, P> {

    @Mutable
    @Shadow
    @Final
    private Long2ObjectMap<Optional<R>> storage;

    @Shadow
    @Final
    private LongSet loadedChunks;

    @Shadow
    @Final
    private Long2ObjectMap<?> pendingLoads;

    @Shadow
    @Final
    private Object loadLock;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void leafs$swapForConcurrentFacade(CallbackInfo callbackInfo) {
        this.storage = new ConcurrentLong2ObjectMap<>();
    }

    @WrapOperation(method = "unpackChunk(Lnet/minecraft/world/level/ChunkPos;)V", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongSet;add(J)Z"))
    private boolean leafs$loadedOnceUnpacked(LongSet loaded, long chunkKey, Operation<Boolean> original) {
        return !loaded.contains(chunkKey);
    }

    @WrapOperation(method = "unpackChunk(Lnet/minecraft/world/level/ChunkPos;)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/storage/SectionStorage;unpackChunk(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/storage/SectionStorage$PackedChunk;)V"))
    private void leafs$unpackOnce(SectionStorage<R, P> self, ChunkPos pos, @Coerce Object packed, Operation<Void> original) {
        SharedStateMonitor.run(this, () -> {
            synchronized (loadLock) {
                if (pendingLoads.remove(pos.pack()) != null) {
                    original.call(self, pos, packed);
                    loadedChunks.add(pos.pack());
                }
            }
        });
    }

    @WrapMethod(method = "flushAll")
    private void leafs$flushUnderTheLock(Operation<Void> original) {
        SharedStateMonitor.run(this, original::call);
    }

    @WrapMethod(method = "flush")
    private void leafs$chunkFlushUnderTheLock(ChunkPos chunkPos, Operation<Void> original) {
        SharedStateMonitor.run(this, () -> original.call(chunkPos));
    }
}
