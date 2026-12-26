package fr.hardel.leafs.mixin.world.level.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.excess.ConcurrentLong2ObjectMap;
import fr.hardel.excess.ConcurrentLongSet;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.entity.RegionEntityPersistence;
import fr.hardel.leafs.tick.TickingManager;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.level.entity.Visibility;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Mixin(PersistentEntitySectionManager.class)
public abstract class PersistentEntitySectionManagerMixin<T extends EntityAccess> implements LevelBoundAccess {

    @Mutable
    @Shadow
    @Final
    private Set<UUID> knownUuids;

    @Mutable
    @Shadow
    @Final
    private Long2ObjectMap<Visibility> chunkVisibility;

    @Mutable
    @Shadow
    @Final
    private Long2ObjectMap<PersistentEntitySectionManager.ChunkLoadStatus> chunkLoadStatuses;

    @Mutable
    @Shadow
    @Final
    private LongSet chunksToUnload;

    @Shadow
    @Final
    private EntitySectionStorage<T> sectionStorage;

    @Shadow
    @Final
    private EntityLookup<T> visibleEntityStorage;

    @Shadow
    public abstract void addLegacyChunkEntities(Stream<T> entities);

    @Unique
    private ServerLevel leafs$level;

    @Override
    public void leafs$bindLevel(ServerLevel level) {
        leafs$level = level;
        ((LevelBoundAccess) this.sectionStorage).leafs$bindLevel(level);
        ((LevelBoundAccess) this.visibleEntityStorage).leafs$bindLevel(level);
    }

    @Inject(method = "<init>", at = @At("TAIL"))
    private void leafs$swapForConcurrentFacades(CallbackInfo callbackInfo) {
        this.knownUuids = ConcurrentHashMap.newKeySet();
        Long2ObjectMap<Visibility> visibility = new ConcurrentLong2ObjectMap<>();
        visibility.defaultReturnValue(Visibility.HIDDEN);
        this.chunkVisibility = visibility;
        this.sectionStorage.intialSectionVisibility = visibility;
        Long2ObjectMap<PersistentEntitySectionManager.ChunkLoadStatus> statuses = new ConcurrentLong2ObjectMap<>();
        statuses.defaultReturnValue(PersistentEntitySectionManager.ChunkLoadStatus.FRESH);
        this.chunkLoadStatuses = statuses;
        this.chunksToUnload = new ConcurrentLongSet();
    }

    @WrapOperation(method = "requestChunkLoad", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;thenAccept(Ljava/util/function/Consumer;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> leafs$deliverOnTheOwner(CompletableFuture<ChunkEntities<T>> future, Consumer<? super ChunkEntities<T>> inboxAdd, Operation<CompletableFuture<Void>> original) {
        Consumer<ChunkEntities<T>> delivery = chunk -> RegionEntityPersistence.of(leafs$level).deliver(chunk.getPos(), () -> {
            addLegacyChunkEntities(chunk.getEntities());
            chunkLoadStatuses.put(chunk.getPos().pack(), PersistentEntitySectionManager.ChunkLoadStatus.LOADED);
        });

        return original.call(future, delivery);
    }

    @Inject(method = "updateChunkStatus(Lnet/minecraft/world/level/ChunkPos;Lnet/minecraft/world/level/entity/Visibility;)V", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongSet;add(J)Z", shift = At.Shift.AFTER))
    private void leafs$handTheUnloadToTheOwner(ChunkPos pos, Visibility chunkStatus, CallbackInfo callbackInfo) {
        RegionEntityPersistence.of(leafs$level).unloadHiddenLater(pos.pack());
    }

    @Inject(method = "processUnloads", at = @At("HEAD"), cancellable = true)
    private void leafs$unloadsOnTheOwner(CallbackInfo callbackInfo) {
        if (!TickingManager.of(leafs$level.getServer()).halted()) {
            callbackInfo.cancel();
        }
    }

    @Inject(method = "autoSave", at = @At("HEAD"), cancellable = true)
    private void leafs$autosaveOnTheOwner(CallbackInfo callbackInfo) {
        if (!leafs$level.getServer().getPlayerList().getPlayers().isEmpty()) {
            callbackInfo.cancel();
        }
    }

    @WrapOperation(method = "saveAll", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;processPendingLoads()V"))
    private void leafs$drainDeliveriesWhileSavingAll(PersistentEntitySectionManager<?> manager, Operation<Void> original) {
        RegionEntityPersistence.of(leafs$level).drainPendingLoadsInline();
    }
}
