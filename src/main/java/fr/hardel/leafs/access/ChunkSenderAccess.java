package fr.hardel.leafs.access;

import fr.hardel.leafs.network.AwaitedChunks;

public interface ChunkSenderAccess {
    AwaitedChunks leafs$awaited();
}
