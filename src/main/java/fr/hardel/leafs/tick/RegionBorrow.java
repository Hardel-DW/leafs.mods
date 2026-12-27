package fr.hardel.leafs.tick;

import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.owner.ChunkClaim;
import fr.hardel.leafs.chunk.owner.ChunkOwners;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionState;
import fr.hardel.leafs.thread.GameThreads;
import fr.hardel.leafs.thread.ThreadWaits;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;

public final class RegionBorrow {
    private static final ThreadLocal<RegionBorrow> CURRENT = new ThreadLocal<>();
    private static final long WAIT_NANOS = 50_000L;

    private final Set<Region<RegionTicker>> held = new LinkedHashSet<>();
    private final Map<LevelRegions, Long2ObjectOpenHashMap<ChunkClaim>> heldChunks = new LinkedHashMap<>();
    private final List<Runnable> releases = new ArrayList<>();

    private RegionBorrow() {}

    public static RegionBorrow enter() {
        RegionBorrow borrow = new RegionBorrow();
        CURRENT.set(borrow);
        return borrow;
    }

    public void exit() {
        releases.forEach(Runnable::run);
        CURRENT.remove();
    }

    public void keep(Runnable release) {
        releases.add(release);
    }

    public static <T> T hold(Function<RegionBorrow, T> body) {
        RegionBorrow current = CURRENT.get();
        if (current != null) {
            return body.apply(current);
        }

        RegionBorrow borrow = enter();
        try {
            return body.apply(borrow);
        } finally {
            borrow.releaseAll();
            borrow.exit();
        }
    }

    public static RegionBorrow current() {
        return CURRENT.get();
    }

    public static void atContact(Entity entity) {
        if (entity.level() instanceof ServerLevel level) {
            ChunkPos chunk = entity.chunkPosition();
            atContact(LevelRegions.of(level), chunk.x(), chunk.z());
        }
    }

    public static void atContact(LevelRegions regions, int chunkX, int chunkZ) {
        RegionBorrow borrow = CURRENT.get();
        if (borrow != null) {
            borrow.borrow(regions, chunkX, chunkZ);
        }
    }

    public static void lockAll(LevelRegions regions) {
        RegionBorrow borrow = CURRENT.get();
        if (borrow != null) {
            borrow.borrowAll(regions);
        }
    }

    public void borrow(LevelRegions regions, int chunkX, int chunkZ) {
        boolean serverThread = serverThread(regions);
        while (true) {
            Region<RegionTicker> region = regions.regionizer().regionAt(chunkX, chunkZ);
            if (region == null) {
                if (tryBorrowChunk(regions, chunkX, chunkZ) || !serverThread) {
                    return;
                }

                TickingManager.of(regions.level().getServer()).await(() -> tryBorrowChunk(regions, chunkX, chunkZ));
                return;
            }

            if (!serverThread || take(regions, region)) {
                return;
            }
        }
    }

    public void borrowAll(LevelRegions regions) {
        if (!serverThread(regions)) {
            return;
        }

        boolean tookMore = true;
        while (tookMore) {
            tookMore = takeEveryRegion(regions);
        }
    }

    private boolean takeEveryRegion(LevelRegions regions) {
        int before = held.size();
        for (Region<RegionTicker> region : regions.regionizer().regionsView()) {
            if (region.tryHold()) {
                held.add(region);
            }
        }

        for (Region<RegionTicker> region : regions.regionizer().regionsView()) {
            take(regions, region);
        }

        return held.size() != before;
    }

    private static boolean serverThread(LevelRegions regions) {
        return !regions.live() || GameThreads.isServer();
    }

    private boolean take(LevelRegions regions, Region<RegionTicker> region) {
        if (held.contains(region)) {
            return true;
        }

        region.askHold();
        try {
            return takeOnceIdle(regions, region);
        } finally {
            region.holdAnswered();
        }
    }

    private boolean takeOnceIdle(LevelRegions regions, Region<RegionTicker> region) {
        while (!held.contains(region) && !region.tryHold()) {
            if (region.state() == RegionState.DEAD) {
                return false;
            }

            awaitTick(regions, region);
        }

        held.add(region);
        return true;
    }

    private void awaitTick(LevelRegions regions, Region<RegionTicker> region) {
        if (!regions.live()) {
            LockSupport.parkNanos(WAIT_NANOS);
            return;
        }

        ThreadWaits.Wait outer = ThreadWaits.open(() -> "waiting for %s in %s".formatted(region, regions.level().dimension().identifier()));
        try {
            TickingManager.of(regions.level().getServer()).await(() -> held.contains(region) || region.state() != RegionState.TICKING);
        } finally {
            ThreadWaits.close(outer);
        }
    }

    public boolean tryBorrowChunk(LevelRegions regions, int chunkX, int chunkZ) {
        if (!regions.live()) {
            return true;
        }

        long key = ChunkPos.pack(chunkX, chunkZ);
        Long2ObjectOpenHashMap<ChunkClaim> chunks = heldChunks.computeIfAbsent(regions, _ -> new Long2ObjectOpenHashMap<>());
        if (chunks.containsKey(key)) {
            return true;
        }

        ChunkClaim taken = LevelChunks.of(regions.level()).owners().borrow(chunkX, chunkZ);
        if (taken == null) {
            return false;
        }

        chunks.put(key, taken);
        return true;
    }

    public void releaseAll() {
        for (Region<RegionTicker> region : held) {
            region.markNotTicking();
        }

        held.clear();
        heldChunks.forEach((regions, chunks) -> {
            ChunkOwners owners = LevelChunks.of(regions.level()).owners();
            for (Long2ObjectMap.Entry<ChunkClaim> entry : chunks.long2ObjectEntrySet()) {
                owners.release(ChunkPos.getX(entry.getLongKey()), ChunkPos.getZ(entry.getLongKey()), entry.getValue());
            }
        });

        heldChunks.clear();
    }

    public boolean pollInboxes() {
        boolean worked = false;
        for (Region<RegionTicker> region : List.copyOf(held)) {
            worked |= region.data().inbox().pollChunkWork();
        }

        for (Long2ObjectOpenHashMap<ChunkClaim> chunks : List.copyOf(heldChunks.values())) {
            for (ChunkClaim claim : List.copyOf(chunks.values())) {
                worked |= claim.mail().pollChunkWork();
            }
        }

        return worked;
    }

    public int size() {
        return held.size();
    }
}
