package dev.latrox.rematter.content;

import dev.latrox.rematter.content.ConfigurationCardData.PressurizedTankSetup;
import java.util.Objects;
import java.util.UUID;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import org.jspecify.annotations.Nullable;

/** Apply the same mask and permissions during the pre-claim check and the actual paste. */
record TankCardApplication(boolean sides, boolean mode, boolean filter, boolean thresholds, boolean security) {
    static TankCardApplication resolve(Player player, @Nullable UUID owner, PressurizedTankSetup setup,
                                       int mask, boolean allowSecurity) {
        boolean security = (mask & ConfigurationCardData.MASK_SECURITY) != 0 && allowSecurity
                && setup.securityMode() != null
                && ConfigurationCardInteractions.canChangeSecurityViaCard(player, owner);
        return new TankCardApplication(
                (mask & ConfigurationCardData.MASK_SIDES) != 0,
                (mask & ConfigurationCardData.MASK_MODE) != 0,
                (mask & ConfigurationCardData.MASK_FILTER) != 0,
                (mask & ConfigurationCardData.MASK_THRESHOLDS) != 0,
                security);
    }

    boolean hasConfiguration() {
        return sides || mode || filter || thresholds;
    }

    boolean accepts(PressurizedTankSetup setup, TankFilter current, @Nullable Identifier storedChemical) {
        if (!hasConfiguration()) return security;
        if (sides && !ChemicalTankBlockEntity.validPackedTankPorts(setup.packedPortModes())) return false;
        return !filter || acceptsFilter(setup.filter(), current, storedChemical);
    }

    /** Existing external contents must remain configurable when their provider is missing. */
    static boolean acceptsFilter(TankFilter next, TankFilter current, @Nullable Identifier storedChemical) {
        if (next.isNone() || next.equals(current)) return true;
        if (next.kind() == TankFilter.Kind.FLUID) return next.isValidInRegistry();
        if (next.kind() == TankFilter.Kind.CHEMICAL) {
            return next.isValidInRegistry() || Objects.equals(next.resourceId(), storedChemical);
        }
        return true;
    }
}
