package dev.latrox.rematter.content;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.core.UUIDUtil;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.transfer.energy.SimpleEnergyHandler;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

/** Persistent network identity and reserve. No reference to a physical console or chunk. */
public final class QuantumNetwork {
    final QuantumNetworks registry;
    private final UUID id;
    private @Nullable UUID owner;
    private String name = "";
    private int color;
    private SecurityMode access = SecurityMode.PRIVATE;
    final SimpleEnergyHandler buffer;
    final QuantumFlow portFlow = new QuantumFlow();
    final QuantumRouter router;
    final QuantumStatistics statistics = new QuantumStatistics();

    QuantumNetwork(QuantumNetworks registry, UUID id, @Nullable UUID owner) {
        this.registry = registry;
        this.id = id;
        this.owner = owner;
        int capacity = QuantumControllerBlockEntity.CAPACITY;
        buffer = new SimpleEnergyHandler(capacity, capacity, capacity) {
            @Override protected void onEnergyChanged(int previous) { registry.setDirty(); }
        };
        router = new QuantumRouter(this);
    }

    public UUID id() { return id; }
    public @Nullable UUID owner() { return owner; }
    public boolean canManage(Player player) { return player.getUUID().equals(owner); }

    void claim(UUID actor) {
        if (owner != null) return;
        owner = actor;
        registry.ownerChanged();
        registry.setDirty();
        registry.refreshColors(id);
    }

    public String networkName() {
        return name.isBlank() ? "Network " + id().toString().substring(0, 6) : name;
    }
    public int networkColor() { return color; }
    public SecurityMode networkAccess() { return access; }
    public boolean permits(@Nullable UUID user) {
        if (access == SecurityMode.PUBLIC) return true;
        return owner != null && user != null && (owner.equals(user)
                || access == SecurityMode.TRUSTED && MachineAccess.isTrusted(registry.level(), owner, user));
    }
    public boolean online() {
        return registry.network(id) == this;
    }

    void configure(String label, int nextColor, SecurityMode policy) {
        name = CustomNames.sanitize(label);
        color = nextColor;
        access = policy;
    }

    int transferPort(int amount, boolean input, TransactionContext tx) {
        int moved = input ? buffer.insert(amount, tx) : buffer.extract(amount, tx);
        portFlow.record(registry.time(), input ? moved : -moved, tx);
        return moved;
    }

    CompoundTag save() {
        var output = new CompoundTag();
        output.store("network_id", UUIDUtil.CODEC, id);
        if (owner != null) output.putString("owner", owner.toString());
        output.putInt("energy", (int) buffer.getAmountAsLong());
        output.putString("network_name", name);
        output.putString("network_access", access.getSerializedName());
        output.putInt("network_color", color);
        return output;
    }

    static boolean valid(CompoundTag raw) {
        String mode = raw.getStringOr("network_access", raw.contains("network_access") ? "" : "private");
        int loadedColor = raw.getIntOr("network_color", raw.contains("network_color") ? -1 : 0);
        int energy = raw.getIntOr("energy", 0);
        if (!SecurityMode.validName(mode) || !QuantumColor.valid(loadedColor)
                || raw.contains("network_name") && raw.getString("network_name").isEmpty()
                || raw.contains("energy") && !(raw.get("energy") instanceof IntTag)
                || energy < 0 || energy > QuantumControllerBlockEntity.CAPACITY) return false;
        return true;
    }

    boolean load(CompoundTag raw) {
        if (!valid(raw)) return false;
        configure(raw.getStringOr("network_name", ""), raw.getIntOr("network_color", 0),
                SecurityMode.load(raw.getStringOr("network_access", "private")));
        buffer.set(raw.getIntOr("energy", 0));
        return true;
    }
}
