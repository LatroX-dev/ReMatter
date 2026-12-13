package dev.latrox.rematter.api;

import dev.latrox.rematter.chemistry.SubstanceKey;
import dev.latrox.rematter.research.ResearchConfig;
import dev.latrox.rematter.research.ResearchService;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

/** Read-only public facade for ReMatter's server-authoritative player research knowledge. */
public final class ResearchView {
    static final ResearchView INSTANCE = new ResearchView();

    private ResearchView() {}

    public boolean enabled() {
        return ResearchConfig.enabled();
    }

    public boolean available(MinecraftServer server) {
        return server != null && server.isSameThread() && ResearchService.available(server);
    }

    public Set<String> knownFamilies(MinecraftServer server, UUID owner) {
        return server != null && server.isSameThread() && owner != null
                ? ResearchService.knownFamilies(server, owner) : Set.of();
    }

    public Set<SubstanceKey> knownSubstances(MinecraftServer server, UUID owner) {
        return server != null && server.isSameThread() && owner != null
                ? ResearchService.knownSubstances(server, owner) : Set.of();
    }

    public boolean allowsSynthesis(ServerLevel level, UUID owner, String materialId) {
        return level != null && level.getServer().isSameThread() && owner != null && materialId != null
                && ResearchService.allowsSynthesis(level, owner, materialId);
    }
}
