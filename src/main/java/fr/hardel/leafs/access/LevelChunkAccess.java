package fr.hardel.leafs.access;

import fr.hardel.leafs.world.ChunkBlockEvents;
import fr.hardel.leafs.world.ChunkTickers;

public interface LevelChunkAccess {

    ChunkTickers leafs$tickers();

    ChunkBlockEvents leafs$blockEvents();
}
