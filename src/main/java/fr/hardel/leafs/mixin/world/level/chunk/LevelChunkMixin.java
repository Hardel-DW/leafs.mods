package fr.hardel.leafs.mixin.world.level.chunk;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import fr.hardel.excess.ConcurrentInt2ObjectMap;
import fr.hardel.leafs.access.LevelChunkAccess;
import fr.hardel.leafs.tick.RegionTime;
import fr.hardel.leafs.tick.RegionWorldData;
import fr.hardel.leafs.tick.WorldTickContext;
import fr.hardel.leafs.world.ChunkBlockEvents;
import fr.hardel.leafs.world.ChunkTickers;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelChunk.class)
public abstract class LevelChunkMixin implements LevelChunkAccess {

    @Shadow
    @Final
    @Mutable
    private Int2ObjectMap<GameEventListenerRegistry> gameEventListenerRegistrySections;

    @Inject(method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/chunk/UpgradeData;"
        + "Lnet/minecraft/world/ticks/LevelChunkTicks;Lnet/minecraft/world/ticks/LevelChunkTicks;J[Lnet/minecraft/world/level/chunk/LevelChunkSection;"
        + "Lnet/minecraft/world/level/chunk/LevelChunk$PostLoadProcessor;Lnet/minecraft/world/level/levelgen/blending/BlendingData;)V", at = @At("TAIL"))
    private void leafs$concurrentListenerSections(CallbackInfo callbackInfo) {
        Int2ObjectMap<GameEventListenerRegistry> concurrent = new ConcurrentInt2ObjectMap<>();
        concurrent.putAll(this.gameEventListenerRegistrySections);
        this.gameEventListenerRegistrySections = concurrent;
    }

    @Inject(method = "removeGameEventListenerRegistry", at = @At("HEAD"), cancellable = true)
    private void leafs$keepListenerRegistry(CallbackInfo callbackInfo) {
        callbackInfo.cancel();
    }

    @WrapMethod(method = "getTicksForSerialization")
    private ChunkAccess.PackedTicks leafs$packInTheTicksTime(long currentTick, Operation<ChunkAccess.PackedTicks> original) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        return original.call(RegionTime.now(chunk.blockTicks, chunk.getLevel()));
    }

    @Inject(method = "unpackTicks", at = @At("HEAD"))
    private void leafs$unpackInTheCallerTime(long currentTick, CallbackInfo callbackInfo) {
        LevelChunk chunk = (LevelChunk) (Object) this;
        RegionWorldData ticking = WorldTickContext.activeFor(chunk.getLevel());
        RegionTime time = ticking == null ? null : ticking.time();
        RegionTime.retime(chunk.blockTicks, chunk.getLevel(), time);
        RegionTime.retime(chunk.fluidTicks, chunk.getLevel(), time);
    }

    @Unique
    private final ChunkTickers leafs$tickers = new ChunkTickers();

    @Unique
    private final ChunkBlockEvents leafs$blockEvents = new ChunkBlockEvents();

    @Override
    public ChunkTickers leafs$tickers() {
        return leafs$tickers;
    }

    @Override
    public ChunkBlockEvents leafs$blockEvents() {
        return leafs$blockEvents;
    }
}
