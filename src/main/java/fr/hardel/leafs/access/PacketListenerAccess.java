package fr.hardel.leafs.access;

import fr.hardel.leafs.network.PlayerPacketQueue;

public interface PacketListenerAccess {

    PlayerPacketQueue leafs$inboundQueue();
}
