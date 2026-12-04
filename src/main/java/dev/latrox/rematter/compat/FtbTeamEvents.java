package dev.latrox.rematter.compat;

import dev.ftb.mods.ftbteams.api.neoforge.FTBTeamsEvent;
import dev.latrox.rematter.content.ChunkRevisions;
import net.neoforged.bus.api.IEventBus;

/** Reconsider both connected nodes and previously unreachable trusted neighbors after a membership change. */
public final class FtbTeamEvents {
    private FtbTeamEvents() {}

    public static void register(IEventBus gameBus) {
        gameBus.addListener(FTBTeamsEvent.PlayerChangedTeam.class, event -> ChunkRevisions.touchGlobal());
        gameBus.addListener(FTBTeamsEvent.TeamDeleted.class, event -> ChunkRevisions.touchGlobal());
    }
}
