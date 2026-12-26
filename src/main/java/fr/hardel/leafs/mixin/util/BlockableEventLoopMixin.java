package fr.hardel.leafs.mixin.util;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import fr.hardel.leafs.access.LevelBoundAccess;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.tick.RegionBorrow;
import fr.hardel.leafs.tick.TickingManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.thread.BlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BlockableEventLoop.class)
public abstract class BlockableEventLoopMixin {

    @Inject(method = "isSameThread", at = @At("HEAD"), cancellable = true)
    private void leafs$everyGameThreadIsTheServer(CallbackInfoReturnable<Boolean> callbackInfo) {
        if ((Object) this instanceof MinecraftServer server) {
            callbackInfo.setReturnValue(GameThreads.sameThreadAs(server.getRunningThread()));
        }
    }

    @Inject(method = "pollTask", at = @At("RETURN"), cancellable = true)
    private void leafs$pumpDivertedTasks(CallbackInfoReturnable<Boolean> callbackInfo) {
        if (!callbackInfo.getReturnValue() && (Object) this instanceof MinecraftServer server && TickingManager.of(server).pumpDiverted()) {
            callbackInfo.setReturnValue(true);
        }
    }

    @WrapMethod(method = "doRunTask")
    private void leafs$lockDuringTheTask(Runnable task, Operation<Void> original) {
        if (GameThreads.isRegionWorker() || !((Object) this instanceof MinecraftServer || (Object) this instanceof LevelBoundAccess)) {
            original.call(task);
            return;
        }

        RegionBorrow.hold(_ -> original.call(task));
    }

    @Inject(method = "execute(Ljava/lang/Runnable;)V", at = @At("HEAD"), cancellable = true)
    private void leafs$divertOffThreadServerExecute(Runnable command, CallbackInfo callbackInfo) {
        if ((Object) this instanceof MinecraftServer server && TickingManager.of(server).divertExecute(command)) {
            callbackInfo.cancel();
        }
    }
}
