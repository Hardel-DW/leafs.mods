package fr.hardel.leafs.network;

import fr.hardel.leafs.access.PacketListenerAccess;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.tick.TickingManager;
import net.minecraft.network.PacketProcessor;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import java.util.concurrent.Executor;

public final class PacketRouting {

    private PacketRouting() {}

    public static boolean routeToPlayer(PacketProcessor.ListenerAndPacket<?> entry) {
        if (!(entry.listener() instanceof ServerGamePacketListenerImpl game)) {
            return false;
        }

        TickingManager.of(game.player.level().getServer()).metrics().packetsIn().increment();
        queueOf(game).add(entry);
        return true;
    }

    public static boolean scopedFlush(boolean vanillaFlush) {
        return vanillaFlush && !GameThreads.isRegionWorker();
    }

    public static Executor playerTaskExecutor(ServerGamePacketListenerImpl listener) {
        return task -> queueOf(listener).addTask(task);
    }

    static PlayerPacketQueue queueOf(ServerGamePacketListenerImpl listener) {
        return ((PacketListenerAccess) listener).leafs$inboundQueue();
    }
}
