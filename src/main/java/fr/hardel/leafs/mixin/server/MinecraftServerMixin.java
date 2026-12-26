package fr.hardel.leafs.mixin.server;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.access.MinecraftServerAccess;
import fr.hardel.leafs.command.CommandEngine;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.TickEpochs;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.metrics.StageTimings;
import fr.hardel.leafs.tick.metrics.TickStages;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin implements MinecraftServerAccess {
    @Shadow
    private int tickCount;

    @Unique
    private final TickingManager leafs$ticking = new TickingManager((MinecraftServer) (Object) this, LeafsConfig.get());

    @Override
    public TickingManager leafs$ticking() {
        return leafs$ticking;
    }

    @Inject(method = "runServer", at = @At("HEAD"))
    private void leafs$bindTheServerThread(CallbackInfo callbackInfo) {
        GameThreads.bindServer(() -> this.tickCount);
    }

    @ModifyReturnValue(method = "getTickCount", at = @At("RETURN"))
    private int leafs$tickOfTheWork(int serverTick) {
        return GameThreads.tickCount(serverTick);
    }

    @WrapOperation(method = "runServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;processPacketsAndTick(Z)V"))
    private void leafs$lockDuringTheTick(MinecraftServer server, boolean sprinting, Operation<Void> original) {
        leafs$ticking.throwRegionCrash();
        int before = server.getTickCount();
        TickEpochs epochs = leafs$ticking.scheduler().epochs();
        epochs.openServer();
        RegionBorrow.hold(_ -> original.call(server, sprinting));
        epochs.closeServer();
        leafs$ticking.endServerTick(server.getTickCount() != before);
    }

    @Inject(method = "processPacketsAndTick", at = @At("HEAD"))
    private void leafs$drainPlayerQueuesWhilePaused(boolean sprinting, CallbackInfo callbackInfo) {
        if (leafs$ticking.state().paused()) {
            leafs$ticking.tickPausedNetwork();
        }
    }

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void leafs$beginGlobalStages(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$globalStages().beginTick(System.nanoTime());
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
    private void leafs$tickLevelThroughRegionUnit(ServerLevel level, BooleanSupplier haveTime, Operation<Void> original) {
        leafs$ticking.tickLevel(level, () -> original.call(level, haveTime));
    }

    @Inject(method = {"tickChildren", "tickServer"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickConnection()V"))
    private void leafs$drainGlobalTasks(CallbackInfo callbackInfo) {
        leafs$globalStages().mark(TickStages.globalLevels);
        leafs$ticking.globalScheduler().drain();
        leafs$globalStages().mark(TickStages.globalDrain);
    }

    @Inject(method = {"tickChildren", "tickServer"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickConnection()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markConnectionsStage(CallbackInfo callbackInfo) {
        leafs$globalStages().mark(TickStages.globalConnections);
    }

    @Inject(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;tick()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markPlayersStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$globalStages().mark(TickStages.globalPlayers);
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private List<ServerPlayer> leafs$regionsSendChunks(PlayerList playerList, Operation<List<ServerPlayer>> original) {
        return List.of();
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void leafs$endGlobalStages(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$globalStages().mark(TickStages.globalAutosave);
        leafs$globalStages().endTick(System.nanoTime());
    }

    @WrapOperation(method = "saveEverything", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;saveAll()V"))
    private void leafs$savePlayersOnTheirRegions(PlayerList playerList, Operation<Void> original, @Local(argsOnly = true, ordinal = 1) boolean flush) {
        if (leafs$ticking.halted()) {
            original.call(playerList);
            return;
        }

        if (!flush) {
            return;
        }

        for (ServerLevel level : leafs$self().getAllLevels()) {
            RegionBorrow.lockAll(LevelRegions.of(level));
        }

        original.call(playerList);
    }

    @WrapOperation(method = "reloadResources", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;thenAcceptAsync(Ljava/util/function/Consumer;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> leafs$applyReloadUnderEveryRegion(CompletableFuture<MinecraftServer.ReloadableResources> loaded, Consumer<MinecraftServer.ReloadableResources> apply, Executor server, Operation<CompletableFuture<Void>> original) {
        Consumer<MinecraftServer.ReloadableResources> borrowed = resources -> CommandEngine.runBorrowingAll(leafs$self(), () -> apply.accept(resources));
        return original.call(loaded, borrowed, server);
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void leafs$haltTicking(CallbackInfo callbackInfo) {
        leafs$ticking.haltTicking();
    }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void leafs$shutdownTicking(CallbackInfo callbackInfo) {
        leafs$ticking.shutdown();
    }

    @Unique
    private StageTimings leafs$globalStages() {
        return leafs$ticking.metrics().globalStages();
    }

    @Unique
    private MinecraftServer leafs$self() {
        return (MinecraftServer) (Object) this;
    }
}
