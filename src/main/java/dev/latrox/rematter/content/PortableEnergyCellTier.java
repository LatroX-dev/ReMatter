package dev.latrox.rematter.content;

/** Four capacity tiers for ReMatter Portable Energy Cells aligned with the Energy Cube ladder. */
public enum PortableEnergyCellTier {
    BASIC("portable_energy_cell", 4_000_000, 16_000),
    REINFORCED("reinforced_portable_energy_cell", 32_000_000, 64_000),
    RESONANT("resonant_portable_energy_cell", 256_000_000, 512_000),
    PRIMAL("primal_portable_energy_cell", 2_048_000_000, 2_048_000);

    public static final int MAX_CAPACITY = PRIMAL.capacity;

    private final String id;
    private final int capacity;
    private final int maxTransfer;

    PortableEnergyCellTier(String id, int capacity, int maxTransfer) {
        this.id = id;
        this.capacity = capacity;
        this.maxTransfer = maxTransfer;
    }

    public String id() { return id; }
    public int capacity() { return capacity; }
    public int maxTransfer() { return maxTransfer; }
}
