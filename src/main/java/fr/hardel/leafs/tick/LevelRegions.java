package fr.hardel.leafs.tick;

import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.access.ServerLevelAccess;
import fr.hardel.leafs.chunk.LevelChunks;
import fr.hardel.leafs.chunk.owner.ChunkOwners;
import fr.hardel.leafs.chunk.owner.RegionInbox;
import fr.hardel.leafs.chunk.ticket.LevelListener;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionCallbacks;
import fr.hardel.leafs.region.Regionizer;
import fr.hardel.leafs.tick.metrics.StageTimings;
import fr.hardel.leafs.tick.metrics.TickStages;
import fr.hardel.leafs.tick.metrics.TickStages.TickFamily;
import fr.hardel.leafs.world.MobCaps;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

public final class LevelRegions implements RegionCallbacks<RegionTicker>, LevelListener, ChunkOwners.Regions {
    private static final int CENSUS_INTERVAL_TICKS = 100;
    private final ServerLevel level;
    private final Function<Region<RegionTicker>, RegionTicker> tickers;
    private final Regionizer<RegionTicker> regionizer;
    private final MobCaps mobCaps = new MobCaps(this);
    private final StageTimings stages = new StageTimings(TickStages.count(TickFamily.SERIAL), () -> ticking().nanosPerTick());
    private volatile boolean started;
    private volatile int chunkCount;
    private volatile long autosaveEpoch;
    private volatile long created;
    private volatile long destroyed;
    private volatile long merged;
    private volatile long split;

    LevelRegions(LeafsConfig config, ServerLevel level, Function<Region<RegionTicker>, RegionTicker> tickers) {
        this.level = level;
        this.tickers = tickers;
        this.regionizer = new Regionizer<>(config.sectionShift(), config.regionMergeDistance(), config.regionBufferDistance(), this);
    }

    public static LevelRegions create(ServerLevel level) {
        RegionTickBody body = new RegionTickBody(level);
        return new LevelRegions(LeafsConfig.get(), level, body::ticker);
    }

    public static LevelRegions of(ServerLevel level) {
        return ((ServerLevelAccess) level).leafs$regions();
    }

    public Regionizer<RegionTicker> regionizer() {
        return regionizer;
    }

    public ServerLevel level() {
        return level;
    }

    public String dimension() {
        return level.dimension().identifier().toString();
    }

    public MobCaps mobCaps() {
        return mobCaps;
    }

    public StageTimings stages() {
        return stages;
    }

    void tick(Runnable vanillaTick) {
        if (!started) {
            start();
        }

        stages.beginTick(System.nanoTime());
        vanillaTick.run();
        if (level.getGameTime() % CENSUS_INTERVAL_TICKS == 0) {
            chunkCount = level.getChunkSource().getLoadedChunksCount();
        }

        stages.mark(TickStages.serialManagement);
        stages.endTick(System.nanoTime());
    }

    private void start() {
        regionizer.exclusively(() -> {
            started = true;
            regionizer.regionsView().forEach(this::schedule);
        });
    }

    private void schedule(Region<RegionTicker> region) {
        ticking().scheduler().schedule(region.data());
    }

    public void tickSpawners(boolean spawnEnemies) {
        mobCaps.sumLevel();
        LevelChunks.of(level).sweep().soon();
        if (level.getGameRules().get(GameRules.SPAWN_MOBS)) {
            level.tickCustomSpawners(spawnEnemies);
        }
    }

    public void retire() {
        regionizer.regionsView().forEach(region -> region.data().retire());
    }

    @Override
    public boolean live() {
        return started && !ticking().halted();
    }

    @Override
    public void chunkChanged(int chunkX, int chunkZ) {
        regionizer.markChanged(chunkX, chunkZ);
    }

    @Override
    public @Nullable RegionInbox inboxAt(int chunkX, int chunkZ) {
        RegionTicker ticker = live() ? tickerOf(chunkX, chunkZ) : null;
        return ticker == null ? null : ticker.inbox();
    }

    @Override
    public @Nullable Thread tickerAt(int chunkX, int chunkZ) {
        Region<RegionTicker> region = regionizer.regionAt(chunkX, chunkZ);
        return region == null ? null : region.tickingThread();
    }

    public @Nullable RegionWorldData worldDataAt(int chunkX, int chunkZ) {
        RegionTicker ticker = tickerOf(chunkX, chunkZ);
        return ticker == null ? null : ticker.worldData();
    }

    private @Nullable RegionTicker tickerOf(int chunkX, int chunkZ) {
        Region<RegionTicker> region = regionizer.regionAt(chunkX, chunkZ);
        return region == null ? null : region.data();
    }

    public int drainInboxes() {
        return sum(region -> region.data().inbox().drain());
    }

    boolean hasMail() {
        return sum(region -> region.data().inbox().size()) > 0;
    }

    public void bumpAutosaveEpoch() {
        autosaveEpoch++;
    }

    public long autosaveEpoch() {
        return autosaveEpoch;
    }

    boolean everyRegion(Predicate<RegionTime> test) {
        return regionizer.regionsView().stream().allMatch(region -> test.test(region.data().worldData().time()));
    }

    public int chunkCount() {
        return chunkCount;
    }

    public int entityCount() {
        return sum(region -> region.data().entityCount());
    }

    public int sections() {
        return sum(Region::sectionCount);
    }

    public int deadSections() {
        return sum(Region::deadSectionCount);
    }

    public long created() {
        return created;
    }

    public long destroyed() {
        return destroyed;
    }

    public long merged() {
        return merged;
    }

    public long split() {
        return split;
    }

    @Override
    public void changed(long chunkKey, int oldLevel, int newLevel) {
        boolean simulates = ChunkLevel.isBlockTicking(newLevel);
        if (simulates == ChunkLevel.isBlockTicking(oldLevel)) {
            return;
        }

        int chunkX = ChunkPos.getX(chunkKey);
        int chunkZ = ChunkPos.getZ(chunkKey);
        if (simulates) {
            regionizer.addChunk(chunkX, chunkZ);
        } else {
            regionizer.removeChunk(chunkX, chunkZ);
        }

        regionizer.markChanged(chunkX, chunkZ);
    }

    @Override
    public RegionTicker createData(Region<RegionTicker> region) {
        return tickers.apply(region);
    }

    @Override
    public void born(Region<RegionTicker> region) {
        created++;
        if (started) {
            schedule(region);
        }
    }

    @Override
    public void died(Region<RegionTicker> region) {
        destroyed++;
        if (started) {
            LevelChunks.of(level).owners().abandon(region.data().inbox());
        }
    }

    @Override
    public void merge(Region<RegionTicker> from, Region<RegionTicker> into) {
        merged++;
        into.data().join(from.data());
    }

    @Override
    public void split(Region<RegionTicker> parent, List<Region<RegionTicker>> children) {
        split++;
        children.forEach(child -> child.data().worldData().time().inherit(parent.data().worldData().time()));
        parent.data().inbox().handOver(posted -> children.stream()
            .filter(child -> child.covers(regionizer.sectionOf(posted.chunkX(), posted.chunkZ())))
            .map(child -> child.data().inbox())
            .findFirst());
    }

    @Override
    public void released(Region<RegionTicker> region, long sectionKey) {
        region.data().worldData().chunks().forget(sectionKey);
    }

    private TickingManager ticking() {
        return TickingManager.of(level.getServer());
    }

    private int sum(ToIntFunction<Region<RegionTicker>> value) {
        return regionizer.regionsView().stream().mapToInt(value).sum();
    }
}
