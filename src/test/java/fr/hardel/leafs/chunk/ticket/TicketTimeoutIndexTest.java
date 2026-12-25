package fr.hardel.leafs.chunk.ticket;

import fr.hardel.MinecraftBootstrap;
import fr.hardel.leafs.chunk.TicketStorageAccess;
import fr.hardel.leafs.ticking.TickEpochs;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.TicketStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MinecraftBootstrap.class)
class TicketTimeoutIndexTest {
    private static final long CHUNK = ChunkPos.pack(3, 3);
    private static final long SECTION_ORIGIN = ChunkPos.pack(2, 2);

    @Test
    void aTicketExpiresOnceItsTimeoutIsCountedDown() {
        TicketStorage storage = new TicketStorage();
        TicketTimeoutIndex timeouts = new TicketTimeoutIndex(storage, null, 1);
        ((TicketStorageAccess) storage).leafs$bind(new TicketGraphs(new TickEpochs(0, () -> { })), timeouts);
        storage.addTicket(CHUNK, new Ticket(TicketType.UNKNOWN, 33));

        for (long countdown = 0; countdown <= TicketType.UNKNOWN.timeout(); countdown++) {
            assertEquals(1, storage.getTickets(CHUNK).size());
            timeouts.purge(chunk -> chunk == SECTION_ORIGIN);
        }

        assertTrue(storage.getTickets(CHUNK).isEmpty());
    }
}
