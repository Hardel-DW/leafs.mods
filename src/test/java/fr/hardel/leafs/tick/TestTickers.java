package fr.hardel.leafs.tick;

import fr.hardel.leafs.chunk.owner.RegionInbox;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.region.RegionCallbacks;
import fr.hardel.leafs.region.Regionizer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.pathfinder.PathTypeCache;

import java.util.List;

public record TestTickers(Runnable body) implements RegionCallbacks<RegionTicker> {
    public static RegionTicker ticking(Runnable body) {
        Regionizer<RegionTicker> regionizer = new Regionizer<>(1, 1, 1, new TestTickers(body));
        regionizer.addChunk(0, 0);
        return regionizer.regionAt(0, 0).data();
    }

    @Override
    public RegionTicker createData(Region<RegionTicker> region) {
        RegionWorldData worldData = new RegionWorldData(new RegionTime(0L, TickState.INITIAL), RandomSource.create(0L), null, new PathTypeCache());
        return new RegionTicker(region, "test:world", worldData, new RegionInbox(), () -> TickState.INITIAL.nanosPerTick(), _ -> body.run());
    }

    @Override
    public void born(Region<RegionTicker> region) {
    }

    @Override
    public void died(Region<RegionTicker> region) {
    }

    @Override
    public void merge(Region<RegionTicker> from, Region<RegionTicker> into) {
    }

    @Override
    public void split(Region<RegionTicker> parent, List<Region<RegionTicker>> children) {
    }

    @Override
    public void released(Region<RegionTicker> region, long sectionKey) {
    }
}
