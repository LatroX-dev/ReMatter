package dev.latrox.rematter.client;

import java.util.Optional;
import net.minecraft.client.renderer.Rect2i;

/** Substance and resource hit testing shared by screens and optional native recipe viewers. Coordinates are screen pixels. */
public interface SubstanceHoverProvider {
    record ResourceHover(boolean fluid, String id) {}

    Optional<SubstanceDetails.Hover> substanceAt(double x, double y);
    default Optional<ResourceHover> resourceAt(double x, double y) { return Optional.empty(); }
    Rect2i substancePanelBounds();
    default int substanceAccent() { return UiPalette.machineAccent(dev.latrox.rematter.content.MachineKind.DRIVE); }
}
