package dev.latrox.rematter.compat;

import dev.ftb.mods.ftbteams.api.neoforge.FTBTeamsEvent;
import dev.latrox.rematter.content.ChunkRevisions;
import net.neoforged.bus.api.BusBuilder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FtbTeamEventsTest {
    @Test
    void teamMembershipAndDeletionInvalidateCachedRoutes() {
        var gameBus = BusBuilder.builder().build();
        FtbTeamEvents.register(gameBus);
        long start = ChunkRevisions.trustEpoch();
        gameBus.post(new FTBTeamsEvent.PlayerChangedTeam(null));
        assertEquals(start + 1, ChunkRevisions.trustEpoch());
        gameBus.post(new FTBTeamsEvent.TeamDeleted(null));
        assertEquals(start + 2, ChunkRevisions.trustEpoch());
    }
}
