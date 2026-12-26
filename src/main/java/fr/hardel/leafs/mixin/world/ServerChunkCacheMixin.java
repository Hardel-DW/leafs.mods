package fr.hardel.leafs.mixin.world;

import java.util.concurrent.ConcurrentHashMap;
import org.spongepowered.asm.mixin.Mutable;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.access.ServerPlayerAccess;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionTickBody;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.metrics.TickStages;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.TicketStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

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
        ServerChunkCache self = (ServerChunkCache) (Object) this;
        ((LevelBoundAccess) (Object) self.mainThreadProcessor).leafs$bindLevel(this.level);
        this.chunkHoldersToBroadcast = ConcurrentHashMap.newKeySet();
    }

    @WrapOperation(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/TicketStorage;purgeStaleTickets(Lnet/minecraft/server/level/ChunkMap;)V"))
    private void leafs$purgeAsUniversalOwner(TicketStorage storage, ChunkMap chunkMap, Operation<Void> original) {
        if (!LevelRegions.of(this.level).live()) {
            original.call(storage, chunkMap);
        }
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

    @Inject(method = "tick(Ljava/util/function/BooleanSupplier;Z)V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z", shift = At.Shift.AFTER), require = 0)
    private void leafs$markPurgeStage(CallbackInfo callbackInfo) {
        TickingManager.of(this.level.getServer()).markSerial(this.level, TickStages.serialPurge);
    }

    @WrapOperation(method = "tickChunks()V", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;broadcastChangedChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V"))
    private void leafs$broadcastAsUniversalOwner(ServerChunkCache instance, ProfilerFiller profiler, Operation<Void> original) {
        if (!LevelRegions.of(this.level).live()) {
            original.call(instance, profiler);
        }
    }

    @Inject(method = "move", at = @At("HEAD"))
    private void leafs$markPlayerMoved(ServerPlayer player, CallbackInfo callbackInfo) {
        ((ServerPlayerAccess) player).leafs$markMoved();
    }
}
