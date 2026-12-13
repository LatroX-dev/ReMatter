package dev.latrox.rematter.api;

import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.Map;

/**
 * Immutable read-only snapshot of a loaded ReMatter network at a specific block position.
 * Respects {@code SecurityMode} — {@code PRIVATE} devices never expose private stock to unauthenticated readers.
 */
public interface MatterNetworkView {
    boolean ready();
    String status();
    long amount(SubstanceKey key);
    Map<SubstanceKey, Long> contents();
    long totalStored();
    long capacity();
    long freeSpace();
    int totalWorkers();
    int workingWorkers();
    int stalledWorkers();
    long energyGeneratedPerTick();
    long energyConsumedPerTick();
    long energyStored();
    long energyCapacity();
}
