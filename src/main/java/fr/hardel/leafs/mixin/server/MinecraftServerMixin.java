package fr.hardel.leafs.mixin.server;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.access.MinecraftServerAccess;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.TickEpochs;
import fr.hardel.leafs.tick.TickingManager;
import fr.hardel.leafs.tick.metrics.StageTimings;
import fr.hardel.leafs.tick.metrics.TickStages;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin implements MinecraftServerAccess {

    @Unique
    private final TickingManager leafs$ticking = new TickingManager((MinecraftServer) (Object) this, LeafsConfig.get());

    @Override
    public TickingManager leafs$ticking() {
        return leafs$ticking;
    }

    @WrapOperation(method = "runServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;processPacketsAndTick(Z)V"))
    private void leafs$lockDuringTheTick(MinecraftServer server, boolean sprinting, Operation<Void> original) {
        leafs$ticking.throwRegionCrash();
        int tickCount = server.getTickCount();
        TickEpochs epochs = leafs$ticking.scheduler().epochs();
        epochs.openServer();
        RegionBorrow.hold(_ -> original.call(server, sprinting));
        epochs.closeServer();
        leafs$ticking.endServerTick(server.getTickCount() != tickCount);
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
    private void leafs$tickLevelThroughRegionUnit(ServerLevel level, BooleanSupplier haveTime, Operation<Void> original) {
        leafs$ticking.tickLevel(level, () -> original.call(level, haveTime));
    }

    @Inject(method = "tickServer", at = @At("HEAD"))
    private void leafs$beginGlobalStages(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$ticking.metrics().globalStages().beginTick(System.nanoTime());
    }

    @Inject(method = {"tickChildren", "tickServer"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/MinecraftServer;tickConnection()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markConnectionsStage(CallbackInfo callbackInfo) {
        leafs$ticking.metrics().globalStages().mark(TickStages.globalConnections);
    }

    @Inject(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;tick()V", shift = At.Shift.AFTER), require = 0)
    private void leafs$markPlayersStage(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        leafs$ticking.metrics().globalStages().mark(TickStages.globalPlayers);
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void leafs$endGlobalStages(BooleanSupplier haveTime, CallbackInfo callbackInfo) {
        StageTimings globalStages = leafs$ticking.metrics().globalStages();
        globalStages.mark(TickStages.globalAutosave);
        globalStages.endTick(System.nanoTime());
    }

    @Inject(method = "processPacketsAndTick", at = @At("HEAD"))
    private void leafs$drainPlayerQueuesWhilePaused(boolean sprinting, CallbackInfo callbackInfo) {
        if (leafs$ticking.state().paused()) {
            leafs$ticking.tickPausedNetwork();
        }
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void leafs$haltTicking(CallbackInfo callbackInfo) {
        leafs$ticking.haltTicking();
    }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void leafs$shutdownTicking(CallbackInfo callbackInfo) {
        leafs$ticking.shutdown();
    }
}
