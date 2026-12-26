package fr.hardel.leafs.tick;

import fr.hardel.leafs.chunk.owner.ChunkOwners;
import fr.hardel.leafs.chunk.owner.RegionInbox;

import java.util.function.Supplier;

public final class RegionTickData {
    private final RegionInbox inbox;
    private volatile RegionTickHandle handle;
    private volatile RegionWorldData worldData;

    RegionTickData(Supplier<ChunkOwners> owners) {
        this.inbox = new RegionInbox(posted -> owners.get().holds(posted.chunkX(), posted.chunkZ()),
            posted -> owners.get().submit(posted.chunkX(), posted.chunkZ(), posted.work(), posted.task()));
    }

    public RegionInbox inbox() {
        return inbox;
    }

    public RegionTickHandle handle() {
        return handle;
    }

    void attachHandle(RegionTickHandle handle) {
        this.handle = handle;
    }

    public RegionWorldData worldData() {
        return worldData;
    }

    void equipWorld(RegionWorldData worldData) {
        this.worldData = worldData;
    }
}
