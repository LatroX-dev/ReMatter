package dev.latrox.rematter.content;

/** Four capacity tiers for ReMatter Pressurized Canisters (16 B / 64 B / 256 B / 1,024 B). */
public enum PressurizedCanisterTier {
    BASIC("pressurized_canister", 16_000),
    REINFORCED("reinforced_pressurized_canister", 64_000),
    RESONANT("resonant_pressurized_canister", 256_000),
    PRIMAL("primal_pressurized_canister", 1_024_000);

    public static final int MAX_CAPACITY = PRIMAL.capacity;

    private final String id;
    private final int capacity;

    PressurizedCanisterTier(String id, int capacity) {
        this.id = id;
        this.capacity = capacity;
    }

    public String id() { return id; }
    public int capacity() { return capacity; }
}
