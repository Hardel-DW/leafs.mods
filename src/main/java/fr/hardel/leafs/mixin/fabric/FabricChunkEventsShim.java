package fr.hardel.leafs.mixin.fabric;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import fr.hardel.leafs.thread.SerialEvents;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(ServerChunkEvents.class)
public abstract class FabricChunkEventsShim {

    @WrapOperation(method = "<clinit>", at = @At(value = "INVOKE", target = "Lnet/fabricmc/fabric/api/event/EventFactory;create(Ljava/lang/Class;)Lnet/fabricmc/fabric/api/event/Event;"),
        slice = @Slice(to = @At(value = "FIELD", opcode = Opcodes.PUTSTATIC, target = "Lnet/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents;CHUNK_LOAD:Lnet/fabricmc/fabric/api/event/Event;")))
    private static Event<ServerChunkEvents.Load> leafs$loadOneAtATime(Class<ServerChunkEvents.Load> type, Operation<Event<ServerChunkEvents.Load>> original) {
        return EventFactory.createArrayBacked(type, listeners -> (level, chunk, generated) -> SerialEvents.deliver(() -> {
            for (ServerChunkEvents.Load listener : listeners) {
                listener.onChunkLoad(level, chunk, generated);
            }
        }));
    }

    @WrapOperation(method = "<clinit>", at = @At(value = "INVOKE", target = "Lnet/fabricmc/fabric/api/event/EventFactory;create(Ljava/lang/Class;)Lnet/fabricmc/fabric/api/event/Event;"),
        slice = @Slice(
            from = @At(value = "FIELD", opcode = Opcodes.PUTSTATIC, target = "Lnet/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents;CHUNK_GENERATE:Lnet/fabricmc/fabric/api/event/Event;"),
            to = @At(value = "FIELD", opcode = Opcodes.PUTSTATIC, target = "Lnet/fabricmc/fabric/api/event/lifecycle/v1/ServerChunkEvents;CHUNK_UNLOAD:Lnet/fabricmc/fabric/api/event/Event;")))
    private static Event<ServerChunkEvents.Unload> leafs$unloadOneAtATime(Class<ServerChunkEvents.Unload> type, Operation<Event<ServerChunkEvents.Unload>> original) {
        return EventFactory.createArrayBacked(type, listeners -> (level, chunk) -> SerialEvents.deliver(() -> {
            for (ServerChunkEvents.Unload listener : listeners) {
                listener.onChunkUnload(level, chunk);
            }
        }));
    }
}
