package dev.latrox.rematter.compat;

import java.lang.reflect.Method;
import java.util.Optional;
import java.util.UUID;
import net.neoforged.fml.ModList;
import org.jspecify.annotations.Nullable;

/** Optional team membership only. Ownership and network grouping remain unchanged. No cached memberships. */
public final class TeamAccess {
    private static volatile java.util.function.@Nullable BiPredicate<UUID, UUID> sharedTestOverride;

    private TeamAccess() {}

    /** Cached reflection handles only; live manager and membership state are always queried freshly per call. */
    private static final class FtbReflect {
        static final @Nullable FtbReflect INSTANCE = resolve();
        final Method api;
        final Method isManagerLoaded;
        final Method getManager;
        final Method getTeamForPlayerId;
        final Method arePlayersInSameTeam;
        final Method isPlayerTeam;
        final Method getTeamId;

        private FtbReflect(Method api, Method isManagerLoaded, Method getManager,
                           Method getTeamForPlayerId, Method arePlayersInSameTeam,
                           Method isPlayerTeam, Method getTeamId) {
            this.api = api;
            this.isManagerLoaded = isManagerLoaded;
            this.getManager = getManager;
            this.getTeamForPlayerId = getTeamForPlayerId;
            this.arePlayersInSameTeam = arePlayersInSameTeam;
            this.isPlayerTeam = isPlayerTeam;
            this.getTeamId = getTeamId;
        }

        private static @Nullable FtbReflect resolve() {
            try {
                var apiClass = Class.forName("dev.ftb.mods.ftbteams.api.FTBTeamsAPI");
                var apiContract = Class.forName("dev.ftb.mods.ftbteams.api.FTBTeamsAPI$API");
                var managerContract = Class.forName("dev.ftb.mods.ftbteams.api.TeamManager");
                var teamContract = Class.forName("dev.ftb.mods.ftbteams.api.Team");
                return new FtbReflect(
                        apiClass.getMethod("api"),
                        apiContract.getMethod("isManagerLoaded"),
                        apiContract.getMethod("getManager"),
                        managerContract.getMethod("getTeamForPlayerID", UUID.class),
                        managerContract.getMethod("arePlayersInSameTeam", UUID.class, UUID.class),
                        teamContract.getMethod("isPlayerTeam"),
                        teamContract.getMethod("getTeamId"));
            } catch (ReflectiveOperationException | LinkageError unavailable) {
                return null;
            }
        }
    }

    /** Test-only hook to simulate FTB Teams party membership changes without requiring the optional mod at test time. */
    public static void setSharedOverrideForTests(java.util.function.@Nullable BiPredicate<UUID, UUID> override) {
        sharedTestOverride = override;
    }

    /** The current authoritative party/server team, including offline owners; personal FTB teams add no shared identity. */
    public static Optional<UUID> currentTeam(UUID player) {
        if (player == null || !ModList.get().isLoaded("ftbteams")) return Optional.empty();
        FtbReflect ftb = FtbReflect.INSTANCE;
        if (ftb == null) return Optional.empty();
        try {
            Object api = ftb.api.invoke(null);
            if (api == null || !Boolean.TRUE.equals(ftb.isManagerLoaded.invoke(api))) return Optional.empty();
            Object manager = ftb.getManager.invoke(api);
            if (manager == null) return Optional.empty();
            var team = (Optional<?>) ftb.getTeamForPlayerId.invoke(manager, player);
            if (team == null || team.isEmpty()) return Optional.empty();
            if (Boolean.TRUE.equals(ftb.isPlayerTeam.invoke(team.get()))) return Optional.empty();
            return Optional.ofNullable((UUID) ftb.getTeamId.invoke(team.get()));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return Optional.empty();
        }
    }

    public static boolean shared(UUID owner, UUID actor) {
        if (owner == null || actor == null) return false;
        var override = sharedTestOverride;
        if (override != null) return override.test(owner, actor);
        if (!ModList.get().isLoaded("ftbteams")) return false;
        FtbReflect ftb = FtbReflect.INSTANCE;
        if (ftb == null) return false;
        try {
            Object api = ftb.api.invoke(null);
            if (api == null || !Boolean.TRUE.equals(ftb.isManagerLoaded.invoke(api))) return false;
            Object manager = ftb.getManager.invoke(api);
            if (manager == null) return false;
            return Boolean.TRUE.equals(ftb.arePlayersInSameTeam.invoke(manager, owner, actor));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            return false;
        }
    }
}
