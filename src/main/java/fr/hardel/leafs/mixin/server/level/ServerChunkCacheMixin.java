package fr.hardel.leafs.mixin.server.level;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.access.ServerPlayerAccess;
import fr.hardel.leafs.chunk.ChunkLookup;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.RegionTickBody;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.WorldTickContext;
import fr.hardel.leafs.tick.metrics.TickStages;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheMixin {
    @Shadow
    @Final
    private ServerLevel level;

    @Shadow
    private boolean spawnEnemies;

    @Mutable
    @Shadow
    @Final
    private Set<ChunkHolder> chunkHoldersToBroadcast;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void leafs$bindPumpLevel(CallbackInfo callbackInfo) {
        ((LevelBoundAccess) (Object) leafs$self().mainThreadProcessor).leafs$bindLevel(this.level);
        this.chunkHoldersToBroadcast = ConcurrentHashMap.newKeySet();
    }

    @Inject(method = "getChunkNow(II)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("HEAD"), cancellable = true)
    private void leafs$concurrentReadPath(int x, int z, CallbackInfoReturnable<LevelChunk> callbackInfo) {
        if (GameThreads.isGameWorker()) {
            WorldTickContext tick = WorldTickContext.current();
            LevelChunk last = tick == null ? null : tick.lastChunk(this.level, x, z);
            callbackInfo.setReturnValue(last == null ? ChunkLookup.fullChunkOrNull(leafs$chunkMap(), x, z) : last);
        }
    }

    @WrapMethod(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;")
    private ChunkAccess leafs$contractedGetChunk(int x, int z, ChunkStatus targetStatus, boolean loadOrGenerate, Operation<ChunkAccess> original) {
        WorldTickContext tick = WorldTickContext.current();
        LevelChunk last = tick == null || targetStatus != ChunkStatus.FULL ? null : tick.lastChunk(this.level, x, z);
        if (last != null) {
            return last;
        }

        LevelRegions regions = LevelRegions.of(this.level);
        ChunkAccess chunk = regions.live() ? ChunkLookup.contractedChunk(leafs$chunkMap(), x, z, targetStatus, loadOrGenerate) : original.call(x, z, targetStatus, loadOrGenerate);
        if (chunk != null) {
            RegionBorrow.atContact(regions, x, z);
        }

        if (tick != null && targetStatus == ChunkStatus.FULL && chunk instanceof LevelChunk full && regions.regionizer().regionAt(x, z) == tick.region()) {
            tick.remember(full);
        }

        return chunk;
    }

    @Inject(method = "hasChunk(II)Z", at = @At("HEAD"), cancellable = true)
    private void leafs$concurrentHasChunkPath(int x, int z, CallbackInfoReturnable<Boolean> callbackInfo) {
        if (LevelRegions.of(this.level).live()) {
            callbackInfo.setReturnValue(ChunkLookup.fullChunkOrNull(leafs$chunkMap(), x, z) != null);
        }
    }

    @WrapOperation(method = "onLightUpdate", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;execute(Ljava/lang/Runnable;)V"))
    private void leafs$lightChangeInPlace(ServerChunkCache.MainThreadExecutor pump, Runnable mark, Operation<Void> original) {
        mark.run();
    }

    @WrapMethod(method = "runDistanceManagerUpdates")
    private boolean leafs$vanillaUpdatesUntilLive(Operation<Boolean> original) {
        if (LevelRegions.of(this.level).live()) {
            return original.call();
        }

        LevelChunks chunks = LevelChunks.of(this.level);
        chunks.graphs().loading().drain(chunks.holders().publication());
        return original.call();
    }

    @WrapOperation(method = "getChunkFutureMainThread", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z"))
    private boolean leafs$settleTheRequestedChunk(ServerChunkCache cache, Operation<Boolean> original, @Local ChunkPos pos) {
        return LevelChunks.of(this.level).holders().settled(pos.x(), pos.z(), () -> original.call(cache));
    }

    @WrapOperation(method = "getChunkFutureMainThread", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkHolder;scheduleChunkGenerationTask(Lnet/minecraft/world/level/chunk/status/ChunkStatus;Lnet/minecraft/server/level/ChunkMap;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ChunkResult<ChunkAccess>> leafs$requestUnderTheGraphLocks(ChunkHolder holder, ChunkStatus status, ChunkMap chunkMap, Operation<CompletableFuture<ChunkResult<ChunkAccess>>> original) {
        ChunkPos pos = holder.getPos();
        return LevelChunks.of(this.level).holders().settled(pos.x(), pos.z(), () -> original.call(holder, status, chunkMap));
    }

    @WrapOperation(method = "addTicketAndLoadWithRadius", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkMap;getChunkRangeFuture(Lnet/minecraft/server/level/ChunkHolder;ILjava/util/function/IntFunction;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<ChunkResult<List<ChunkAccess>>> leafs$radiusRequestUnderTheGraphLocks(ChunkMap chunkMap, ChunkHolder holder, int radius, IntFunction<ChunkStatus> distanceToStatus, Operation<CompletableFuture<ChunkResult<List<ChunkAccess>>>> original) {
        ChunkPos pos = holder.getPos();
        return LevelChunks.of(this.level).holders().settled(pos.x(), pos.z(), () -> original.call(chunkMap, holder, radius, distanceToStatus));
    }

    @WrapOperation(method = "addTicketAndLoadWithRadius", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;getVisibleChunkIfPresent(J)Lnet/minecraft/server/level/ChunkHolder;"))
    private ChunkHolder leafs$readTheHolderUnderTheGraphLocks(ServerChunkCache cache, long key, Operation<ChunkHolder> original) {
        return LevelChunks.of(this.level).holders().settled(ChunkPos.getX(key), ChunkPos.getZ(key), () -> original.call(cache, key));
    }

    @WrapMethod(method = "addTicketAndLoadWithRadius")
    private CompletableFuture<?> leafs$anAwaitedLoadIsUrgent(TicketType type, ChunkPos pos, int radius, Operation<CompletableFuture<?>> original) {
        CompletableFuture<?> loaded = original.call(type, pos, radius);
        LevelChunks.of(this.level).holders().expedite(pos, radius, loaded);
        return loaded;
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void leafs$markPlayerMoved(ServerPlayer player, CallbackInfo callbackInfo) {
        ((ServerPlayerAccess) player).leafs$markMoved();
    }

    @WrapOperation(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/TicketStorage;purgeStaleTickets(Lnet/minecraft/server/level/ChunkMap;)V"))
    private void leafs$purgeAsUniversalOwner(TicketStorage storage, ChunkMap chunkMap, Operation<Void> original) {
        if (!LevelRegions.of(this.level).live()) {
            original.call(storage, chunkMap);
        }
    }

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z", shift = At.Shift.AFTER), require = 0)
    private void leafs$markPurgeStage(CallbackInfo callbackInfo) {
        TickingManager.of(this.level.getServer()).markSerial(this.level, TickStages.serialPurge);
    }

    @WrapOperation(method = "tickChunks()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V"))
    private void leafs$serialChunkTickRemainder(ServerChunkCache instance, ProfilerFiller profiler, Operation<Void> original) {
        RegionTickBody body = LevelRegions.of(this.level).body();
        if (body == null) {
            original.call(instance, profiler);
            return;
        }

        body.tickSerial(this.spawnEnemies);
        TickingManager.of(this.level.getServer()).markSerial(this.level, TickStages.serialView);
    }

    @WrapOperation(method = "tickChunks()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;broadcastChangedChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V"))
    private void leafs$broadcastAsUniversalOwner(ServerChunkCache instance, ProfilerFiller profiler, Operation<Void> original) {
        if (!LevelRegions.of(this.level).live()) {
            original.call(instance, profiler);
        }
    }

    @Unique
    private ChunkMap leafs$chunkMap() {
        return leafs$self().chunkMap;
    }

    @Unique
    private ServerChunkCache leafs$self() {
        return (ServerChunkCache) (Object) this;
    }
}
