package fr.hardel.leafs.mixin.server.level;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import fr.hardel.excess.ConcurrentInt2ObjectMap;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.access.ServerLevelAccess;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.owner.ChunkOwners;
import fr.hardel.leafs.chunk.owner.Work;
import fr.hardel.leafs.entity.EntityTeleports;
import fr.hardel.leafs.entity.RegionEntityPersistence;
import fr.hardel.leafs.network.ConcurrentWaypointManager;
import fr.hardel.leafs.thread.SharedStateMonitor;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.RegionWorldData;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.WorldTickContext;
import fr.hardel.leafs.tick.metrics.TickStages.TickStage;
import fr.hardel.leafs.tick.metrics.TickStages;
import fr.hardel.leafs.world.ChunkBlockEvents;
import fr.hardel.leafs.world.ChunkScheduledTicks;
import fr.hardel.leafs.world.LevelBlockUpdates;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.pathfinder.PathTypeCache;
import net.minecraft.world.ticks.LevelTicks;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin implements ServerLevelAccess {

    @Mutable
    @Shadow
    @Final
    private Int2ObjectMap<EnderDragonPart> dragonParts;

    @Mutable
    @Shadow
    @Final
    private List<ServerPlayer> players;

    @Mutable
    @Shadow
    @Final
    private ServerWaypointManager waypointManager;

    @Mutable
    @Shadow
    @Final
    private LevelTicks<Block> blockTicks;

    @Mutable
    @Shadow
    @Final
    private LevelTicks<Fluid> fluidTicks;

    @Unique
    private final LevelRegions leafs$regions = new LevelRegions(LeafsConfig.get());

    @Unique
    private final AtomicLong leafs$blockEventSequence = new AtomicLong();

    @Unique
    private EntityTeleports leafs$entityTeleports;

    @Unique
    private RegionEntityPersistence leafs$entityPersistence;

    @Override
    public LevelRegions leafs$regions() {
        return leafs$regions;
    }

    @Override
    public EntityTeleports leafs$entityTeleports() {
        return leafs$entityTeleports;
    }

    @Override
    public RegionEntityPersistence leafs$entityPersistence() {
        return leafs$entityPersistence;
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void leafs$swapForConcurrentFacades(CallbackInfo callbackInfo) {
        ServerLevel self = leafs$self();
        this.dragonParts = new ConcurrentInt2ObjectMap<>();
        this.players = new CopyOnWriteArrayList<>();
        this.waypointManager = new ConcurrentWaypointManager(self);
        this.leafs$entityTeleports = new EntityTeleports(self);
        this.leafs$entityPersistence = new RegionEntityPersistence(self);
        ((LevelBoundAccess) self.entityManager).leafs$bindLevel(self);
        this.blockTicks = new ChunkScheduledTicks<>(self, self::getGameTime, RegionWorldData::blockTicks, leafs$owners());
        this.fluidTicks = new ChunkScheduledTicks<>(self, self::getGameTime, RegionWorldData::fluidTicks, leafs$owners());
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void leafs$forgetOnClose(CallbackInfo callbackInfo) {
        TickingManager.of(leafs$self().getServer()).forgetLevel(leafs$self());
    }

    public long getGameTime() {
        RegionWorldData ticking = WorldTickContext.activeFor(leafs$self());
        return ticking == null ? leafs$self().getLevelData().getGameTime() : ticking.time().currentTick();
    }

    @Inject(method = "tickRateManager", at = @At("HEAD"), cancellable = true)
    private void leafs$regionTickRate(CallbackInfoReturnable<TickRateManager> callbackInfo) {
        RegionWorldData ticking = WorldTickContext.activeFor(leafs$self());
        if (ticking != null) {
            callbackInfo.setReturnValue(ticking.time().rate());
        }
    }

    @Inject(method = "isHandlingTick", at = @At("HEAD"), cancellable = true)
    private void leafs$handlingTickInRegionContext(CallbackInfoReturnable<Boolean> callbackInfo) {
        if (WorldTickContext.activeFor(leafs$self()) != null) {
            callbackInfo.setReturnValue(true);
        }
    }

    @Inject(method = "getPathTypeCache", at = @At("HEAD"), cancellable = true)
    private void leafs$regionPathTypeCache(CallbackInfoReturnable<PathTypeCache> callbackInfo) {
        RegionWorldData ticking = WorldTickContext.activeFor(leafs$self());
        if (ticking != null) {
            callbackInfo.setReturnValue(ticking.pathTypeCache());
        }
    }

    @WrapOperation(method = "tickPassenger", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;contains(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean leafs$containsInRegionPhoto(EntityTickList instance, Entity entity, Operation<Boolean> original) {
        RegionWorldData ticking = WorldTickContext.activeFor(leafs$self());
        return ticking != null && ticking.entities().contains(entity);
    }

    @Inject(method = "unload", at = @At("HEAD"))
    private void leafs$forgetTheChunksOfTheTick(LevelChunk levelChunk, CallbackInfo callbackInfo) {
        WorldTickContext tick = WorldTickContext.current();
        if (tick != null) {
            tick.forgetChunks();
        }
    }

    @Inject(method = "blockEvent", at = @At("HEAD"), cancellable = true)
    private void leafs$blockEventOnTheChunk(BlockPos pos, Block block, int b0, int b1, CallbackInfo callbackInfo) {
        if (ChunkBlockEvents.post(leafs$self(), new BlockEventData(pos.immutable(), block, b0, b1), leafs$blockEventSequence.getAndIncrement())) {
            callbackInfo.cancel();
        }
    }

    @Inject(method = "clearBlockEvents", at = @At("HEAD"))
    private void leafs$clearChunkBlockEvents(BoundingBox area, CallbackInfo callbackInfo) {
        ChunkBlockEvents.clearArea(leafs$self(), area);
    }

    @Inject(method = "sendBlockUpdated", at = @At("HEAD"), cancellable = true)
    private void leafs$positionKeyedBlockUpdate(BlockPos pos, BlockState old, BlockState current, int updateFlags, CallbackInfo callbackInfo) {
        LevelBlockUpdates.onBlockUpdated(leafs$self(), pos, old, current);
        callbackInfo.cancel();
    }

    @WrapOperation(method = {"lambda$updatePOIOnBlockStateChange$0", "lambda$updatePOIOnBlockStateChange$2"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;execute(Ljava/lang/Runnable;)V"))
    private void leafs$poiWriteOnTheOwner(MinecraftServer server, Runnable write, Operation<Void> original, @Local(argsOnly = true) BlockPos pos) {
        leafs$owners().submit(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()), Work.CHUNK, write);
    }

    @WrapOperation(method = "onStructureStartsAvailable", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;execute(Ljava/lang/Runnable;)V"))
    private void leafs$structureStartsOnTheGenerationThread(MinecraftServer server, Runnable load, Operation<Void> original) {
        load.run();
    }

    @WrapMethod(method = "addPlayer")
    private void leafs$addPlayerOnTheOwner(ServerPlayer player, Operation<Void> original) {
        RegionBorrow.atContact(player);
        if (!leafs$owns(player)) {
            leafs$onOwnerOf(player, () -> original.call(player));
            return;
        }

        SharedStateMonitor.run(this, () -> original.call(player));
    }

    @WrapMethod(method = "addEntity")
    private boolean leafs$addEntityOnTheOwner(Entity entity, Operation<Boolean> original) {
        RegionBorrow.atContact(entity);
        if (leafs$owns(entity)) {
            return original.call(entity);
        }

        if (entity.isRemoved() || leafs$self().entityManager.isLoaded(entity.getUUID())) {
            return false;
        }

        leafs$onOwnerOf(entity, () -> original.call(entity));
        return true;
    }

    @WrapMethod(method = "removePlayerImmediately")
    private void leafs$removePlayerOnTheOwner(ServerPlayer player, Entity.RemovalReason reason, Operation<Void> original) {
        WorldTickContext context = WorldTickContext.current();
        if (context != null && context.level() != (Object) this) {
            leafs$onOwnerOf(player, () -> original.call(player, reason));
            return;
        }

        RegionBorrow.atContact(player);
        SharedStateMonitor.run(this, () -> original.call(player, reason));
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/border/WorldBorder;tick()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markBorderStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$markSerial(TickStages.serialBorder);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;updateSkyBrightness()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markWeatherStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$markSerial(TickStages.serialWeather);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/raid/Raids;tick(Lnet/minecraft/server/level/ServerLevel;)V"), require = 0)
    private void leafs$markTimeStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$markSerial(TickStages.serialTime);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/raid/Raids;tick(Lnet/minecraft/server/level/ServerLevel;)V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markRaidsStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$markSerial(TickStages.serialRaids);
    }

    @Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/end/EnderDragonFight;tick()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markDragonStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$markSerial(TickStages.serialDragon);
    }

    @Unique
    private void leafs$markSerial(TickStage stage) {
        TickingManager.of(leafs$self().getServer()).markSerial(leafs$self(), stage);
    }

    @Unique
    private boolean leafs$owns(Entity entity) {
        return leafs$owners().holds(entity.chunkPosition().x(), entity.chunkPosition().z());
    }

    @Unique
    private void leafs$onOwnerOf(Entity entity, Runnable task) {
        leafs$owners().submit(entity.chunkPosition().x(), entity.chunkPosition().z(), Work.GAME, task);
    }

    @Unique
    private ChunkOwners leafs$owners() {
        return LevelChunks.of(leafs$self()).owners();
    }

    @Unique
    private ServerLevel leafs$self() {
        return (ServerLevel) (Object) this;
    }
}
