package fr.hardel.leafs.access;

import fr.hardel.leafs.chunk.ticket.TicketGraphs;
import fr.hardel.leafs.chunk.ticket.TicketTimeoutIndex;

public interface TicketStorageAccess {
    void leafs$bind(TicketGraphs graphs, TicketTimeoutIndex timeouts);
}
