package fr.hardel.leafs.tick;

import fr.hardel.leafs.access.EntityTickAccess;
import fr.hardel.leafs.access.LevelChunkAccess;
import fr.hardel.leafs.chunk.ChunkBroadcasts;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.RegionChunks;
import fr.hardel.leafs.chunk.owner.RegionInbox;
import fr.hardel.leafs.chunk.storage.ChunkSaves;
import fr.hardel.leafs.chunk.ticket.PlayerView;
import fr.hardel.leafs.entity.RegionEntities;
import fr.hardel.leafs.entity.RegionEntityTracking;
import fr.hardel.leafs.network.RegionNetworkTick;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.tick.metrics.StageTimings;
import fr.hardel.leafs.tick.metrics.TickStages;
import fr.hardel.leafs.world.ChunkBlockEvents;
import fr.hardel.leafs.world.MobCensus;
import net.minecraft.network.protocol.game.ClientboundBlockEventPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.TriState;
import net.minecraft.util.Util;
import net.minecraft.world.TickRateManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.ArrayList;
import java.util.List;

public final class RegionTickBody {
    private static final int EMPTY_LEVEL_ENTITY_SKIP_TICKS = 300;
    private static final long PERSISTENT_SPAWN_PERIOD = 400L;

    private final ServerLevel level;
    private final ChunkSaves saves;

    public RegionTickBody(ServerLevel level) {
        this.level = level;
        this.saves = new ChunkSaves(level);
    }

    RegionTicker ticker(Region<RegionTicker> region) {
        TickingManager ticking = TickingManager.of(level.getServer());
        LevelRegions regions = LevelRegions.of(level);
        RegionTime time = new RegionTime(level.getLevelData().getGameTime(), ticking.state());
        return new RegionTicker(region, regions.dimension(), RegionWorldData.regional(level, time), LevelChunks.of(level).owners().regionInbox(), ticking::nanosPerTick, this::tick);
    }

    private void tick(RegionTicker ticker) {
        WorldTickContext context = WorldTickContext.enter(level, ticker.region(), ticker.worldData());
        try {
            if (TickingManager.of(level.getServer()).state().paused()) {
                ticker.inbox().drain();
                return;
            }

            tickTimed(ticker);
        } finally {
            context.exit();
        }
    }

    private void tickTimed(RegionTicker ticker) {
        long beganNanos = System.nanoTime();
        ticker.stages().recordLag(ticker.lateNanos(beganNanos));
        ticker.stages().beginTick(beganNanos);
        tickWorld(ticker, beganNanos + ticker.restedNanos(), beganNanos + level.tickRateManager().nanosecondsPerTick());
        ticker.countContent();
        ticker.stages().endTick(System.nanoTime());
    }

    private void tickWorld(RegionTicker ticker, long tasksDeadlineNanos, long tickDeadlineNanos) {
        LevelRegions regions = LevelRegions.of(level);
        RegionWorldData worldData = ticker.worldData();
        StageTimings stages = ticker.stages();
        RegionInbox inbox = ticker.inbox();
        inbox.drain(shareOf(tasksDeadlineNanos, 1));
        stages.mark(TickStages.regionTasks);
        LevelChunks chunks = LevelChunks.of(level);
        chunks.timeouts().purge(chunk -> regions.tickerAt(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) == Thread.currentThread());
        RegionTime time = worldData.time();
        RegionChunks owned = worldData.chunks();
        owned.refresh(ticker.region(), level, time);
        stages.mark(TickStages.regionTickets);
        RegionEntities entities = worldData.entities();
        entities.refresh(level, owned.entitySections());
        List<ServerPlayer> players = new ArrayList<>();
        entities.forEach(entity -> {
            if (entity instanceof ServerPlayer player) {
                players.add(player);
                RegionNetworkTick.drainOnRegion(player, level);
            }
        });

        stages.mark(TickStages.regionPackets);
        time.beginTick(TickingManager.of(level.getServer()).state());
        time.catchUp(level.getLevelData().getGameTime());
        TickRateManager tickRateManager = time.rate();
        boolean runs = tickRateManager.runsNormally();
        if (runs) {
            long currentTick = time.currentTick();
            worldData.blockTicks().drain(owned.simulated(), level::isPositionTickingWithEntitiesLoaded, currentTick, level::tickBlock);
            stages.mark(TickStages.regionBlockTicks);
            worldData.fluidTicks().drain(owned.simulated(), level::isPositionTickingWithEntitiesLoaded, currentTick, level::tickFluid);
            stages.mark(TickStages.regionFluidTicks);
            tickChunks(owned, worldData, chunks.view(), stages);
            stages.mark(TickStages.regionChunkTick);
        }

        ChunkBroadcasts.held(level.getChunkSource().chunkHoldersToBroadcast, chunks.owners());
        stages.mark(TickStages.regionBroadcast);
        RegionEntityTracking.pair(level, owned, entities);
        stages.mark(TickStages.regionTracking);
        if (runs) {
            runBlockEvents(owned);
        }

        stages.mark(TickStages.regionBlockEvents);
        if (level.emptyTime < EMPTY_LEVEL_ENTITY_SKIP_TICKS) {
            tickEntities(tickRateManager, entities);
            stages.mark(TickStages.regionEntities);
            tickBlockEntities(runs, owned);
            stages.mark(TickStages.regionBlockEntities);
        }

        RegionEntityTracking.send(level, entities);
        stages.mark(TickStages.regionTracking);

        long intakeDeadlineNanos = Math.max(tickDeadlineNanos, System.nanoTime() + level.tickRateManager().nanosecondsPerTick() / 10);
        long sendDeadlineNanos = shareOf(intakeDeadlineNanos, 3);
        for (int index = 0; index < players.size(); index++) {
            RegionNetworkTick.tickPlayerOnRegion(players.get(Math.floorMod(time.currentTick() + index, players.size())), level.getServer(), sendDeadlineNanos);
        }

        stages.mark(TickStages.regionPlayers);
        saves.autosave(worldData, players, regions.autosaveEpoch(), shareOf(intakeDeadlineNanos, 2));
        stages.mark(TickStages.regionAutosave);
        inbox.drain(shareOf(intakeDeadlineNanos, 1));
        stages.mark(TickStages.regionTasks);
        time.endTick();
    }

    private long shareOf(long intakeDeadlineNanos, int jobsLeft) {
        long now = System.nanoTime();
        return now + Math.max((intakeDeadlineNanos - now) / jobsLeft, level.tickRateManager().nanosecondsPerTick() / 100);
    }

    private void tickChunks(RegionChunks chunks, RegionWorldData worldData, PlayerView view, StageTimings stages) {
        ServerChunkCache chunkSource = level.getChunkSource();
        ChunkMap chunkMap = chunkSource.chunkMap;
        long gameTime = level.getGameTime();
        int tickSpeed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
        List<LevelChunk> spawningChunks = new ArrayList<>();
        List<LevelChunk> randomTickingChunks = new ArrayList<>();
        int spawnableChunks = countAndCollect(chunks, chunkMap, view, spawningChunks, randomTickingChunks);
        NaturalSpawner.SpawnState state = NaturalSpawner.createState(spawnableChunks, level, chunkSource::getFullChunk, new LocalMobCapCalculator(chunkMap));
        worldData.publishCensus(MobCensus.of(state));
        List<MobCategory> categories = level.getGameRules().get(GameRules.SPAWN_MOBS)
            ? LevelRegions.of(level).mobCaps().spawnable(worldData, chunkSource.spawnEnemies, gameTime % PERSISTENT_SPAWN_PERIOD == 0L)
            : List.of();

        stages.mark(TickStages.regionSpawnCensus);
        Util.shuffle(spawningChunks, level.getRandom());
        for (LevelChunk chunk : spawningChunks) {
            chunkSource.tickSpawningChunk(chunk, categories, state);
        }

        for (LevelChunk chunk : randomTickingChunks) {
            level.tickChunk(chunk, tickSpeed);
        }
    }

    private int countAndCollect(RegionChunks chunks, ChunkMap chunkMap, PlayerView view, List<LevelChunk> spawningChunks, List<LevelChunk> randomTickingChunks) {
        DistanceManager distanceManager = chunkMap.getDistanceManager();
        int spawnable = 0;
        for (LevelChunk chunk : chunks.ticking()) {
            long chunkKey = chunk.getPos().pack();
            if (view.nearby(chunkKey) != TriState.FALSE) {
                spawnable++;
                if (chunkMap.anyPlayerCloseEnoughForSpawningInternal(chunk.getPos())) {
                    spawningChunks.add(chunk);
                }
            }

            if (distanceManager.inEntityTickingRange(chunkKey)) {
                randomTickingChunks.add(chunk);
            }
        }

        return spawnable;
    }

    private void runBlockEvents(RegionChunks chunks) {
        List<ChunkBlockEvents> sets = new ArrayList<>();
        for (LevelChunk chunk : chunks.simulated()) {
            sets.add(((LevelChunkAccess) chunk).leafs$blockEvents());
        }

        ChunkBlockEvents.runAll(sets, this::runBlockEvent);
    }

    private void runBlockEvent(BlockEventData event) {
        if (level.doBlockEvent(event)) {
            ClientboundBlockEventPacket packet = new ClientboundBlockEventPacket(event.pos(), event.block(), event.paramA(), event.paramB());
            level.getServer().getPlayerList().broadcast(null, event.pos().getX(), event.pos().getY(), event.pos().getZ(), 64.0, level.dimension(), packet);
        }
    }

    private void tickEntities(TickRateManager tickRateManager, RegionEntities entities) {
        ServerChunkCache chunkSource = level.getChunkSource();
        DistanceManager distanceManager = chunkSource.chunkMap.getDistanceManager();
        entities.forEach(entity -> {
            if (entity.isRemoved() || tickRateManager.isEntityFrozen(entity)) {
                return;
            }

            EntityTickAccess claim = (EntityTickAccess) entity;
            if (!claim.leafs$beginTick()) {
                return;
            }

            try {
                tickEntity(entity, distanceManager);
            } finally {
                claim.leafs$endTick();
            }
        });
    }

    private void tickEntity(Entity entity, DistanceManager distanceManager) {
        entity.checkDespawn();
        long chunk = entity.chunkPosition().pack();
        if (!(entity instanceof ServerPlayer) && !distanceManager.inEntityTickingRange(chunk)) {
            return;
        }

        Entity vehicle = entity.getVehicle();
        if (vehicle != null) {
            if (!vehicle.isRemoved() && vehicle.hasPassenger(entity)) {
                return;
            }

            entity.stopRiding();
        }

        level.guardEntityTick(level::tickNonPassenger, entity);
    }

    private void tickBlockEntities(boolean runsNormally, RegionChunks chunks) {
        for (LevelChunk chunk : chunks.simulated()) {
            ((LevelChunkAccess) chunk).leafs$tickers().tickAll(runsNormally);
        }
    }
}
