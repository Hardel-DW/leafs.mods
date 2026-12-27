package fr.hardel.leafs.world;

import fr.hardel.leafs.LeafsConfig;
import fr.hardel.leafs.region.Region;
import fr.hardel.leafs.tick.LevelRegions;
import fr.hardel.leafs.tick.RegionTicker;
import fr.hardel.leafs.tick.RegionWorldData;
import net.minecraft.world.entity.MobCategory;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class MobCaps {
    private static final MobCategory[] SPAWNING = Arrays.stream(MobCategory.values()).filter(category -> category != MobCategory.MISC).toArray(MobCategory[]::new);
    private final LeafsConfig.Gameplay gameplay;
    private final LevelRegions regions;
    private volatile MobCensus levelCensus = MobCensus.EMPTY;

    public MobCaps(LevelRegions regions) {
        this.gameplay = LeafsConfig.get().gameplay();
        this.regions = regions;
    }

    public List<MobCategory> spawnable(RegionWorldData worldData, boolean spawnEnemies, boolean spawnPersistent) {
        MobCensus census = gameplay.mobCapScope() == LeafsConfig.MobCapScope.LEVEL ? levelCensus : worldData.census();
        List<MobCategory> categories = new ArrayList<>(SPAWNING.length);
        for (MobCategory category : SPAWNING) {
            if ((spawnEnemies || category.isFriendly()) && (spawnPersistent || !category.isPersistent()) && census.below(category, gameplay.mobCap(category))) {
                categories.add(category);
            }
        }

        return categories;
    }

    public void sumLevel() {
        if (gameplay.mobCapScope() != LeafsConfig.MobCapScope.LEVEL) {
            return;
        }

        int spawnableChunks = 0;
        int[] counts = new int[MobCategory.values().length];
        for (Region<RegionTicker> region : regions.regionizer().regionsView()) {
            MobCensus census = region.data().worldData().census();
            spawnableChunks += census.spawnableChunks();
            for (int index = 0; index < counts.length; index++) {
                counts[index] += census.counts()[index];
            }
        }

        levelCensus = new MobCensus(spawnableChunks, counts);
    }
}
