package fr.hardel.leafs.mixin.network;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.leafs.network.PacketRouting;
import fr.hardel.leafs.thread.GameThreads;
import net.minecraft.network.PacketProcessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Queue;

@Mixin(PacketProcessor.class)
public abstract class PacketProcessorMixin {
    @Shadow
    @Final
    private Thread runningThread;

    @Inject(method = "isSameThread", at = @At("HEAD"), cancellable = true)
    private void leafs$everyGameThreadHandlesPackets(CallbackInfoReturnable<Boolean> callbackInfo) {
        callbackInfo.setReturnValue(GameThreads.sameThreadAs(runningThread));
    }

    @WrapOperation(method = "scheduleIfPossible(Lnet/minecraft/network/PacketListener;Lnet/minecraft/network/protocol/Packet;)V", at = @At(value = "INVOKE", target = "Ljava/util/Queue;add(Ljava/lang/Object;)Z"))
    private boolean leafs$routePlayPackets(Queue<Object> queue, Object entry, Operation<Boolean> original) {
        return PacketRouting.routeToPlayer((PacketProcessor.ListenerAndPacket<?>) entry) || original.call(queue, entry);
    }
}
