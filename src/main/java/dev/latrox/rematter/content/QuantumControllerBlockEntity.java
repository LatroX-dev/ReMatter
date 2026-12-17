package dev.latrox.rematter.content;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueOutput;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/** Optional console. Only its charging source, preferences and device access are local. */
public final class QuantumControllerBlockEntity extends QuantumDeviceBlockEntity {
    static final int SCHEMA = 3;
    public static final int COLOR_COUNT = QuantumColor.PRESETS;
    static final int CAPACITY = 2_000_000;
    public static final int MAX_NETWORKS = 32;
    final QuantumCharger charger = new QuantumCharger();
    private int mask;
    private @Nullable UUID consoleId;
    private @Nullable QuantumLegacyNetworks legacy;
    private List<UUID> unclaimed = List.of();

    public QuantumControllerBlockEntity(BlockPos pos, BlockState state) {
        super(ModContent.QUANTUM_CONTROLLER_ENTITY.get(), pos, state);
    }

    /** A stable key for personal preferences. Player selections are never stored on a shared device. */
    public @Nullable UUID consoleId() { return consoleId; }

    public UUID ensureConsoleId() {
        if (consoleId == null) {
            consoleId = UUID.randomUUID();
            setChanged();
        }
        return consoleId;
    }

    public @Nullable QuantumNetwork network(@Nullable UUID id) {
        return level instanceof ServerLevel server ? QuantumNetworks.get(server).network(id) : null;
    }

    public int chargingMask() { return mask; }
    public void setChargingMask(int next) {
        if ((next & ~QuantumChargingSlots.ALL) != 0 || mask == next) return;
        mask = next;
        charger.clear();
        bind(networkId());
    }

    public @Nullable UUID chargingNetwork() { return networkId(); }

    public boolean assignCharging(Player player, UUID id) {
        var net = network(id);
        if (!canEdit(player) || !player.getUUID().equals(owner()) || net == null || !net.permits(owner())) return false;
        if (!id.equals(networkId())) {
            charger.clear();
            bind(id);
        }
        return true;
    }

    public boolean canRemoveNetwork(UUID id) {
        return level instanceof ServerLevel server && QuantumNetworks.get(server).removable(network(id));
    }

    public boolean removeNetwork(Player player, UUID id) {
        var net = network(id);
        if (net == null || !canEdit(player) || !net.canManage(player) || !net.registry.remove(net)) return false;
        if (id.equals(networkId())) bind(null);
        return true;
    }

    private boolean canEdit(Player player) {
        return canManageSecurity(player) && Transaction.getLifecycle() == Transaction.Lifecycle.NONE;
    }

    public boolean configureNetwork(Player player, UUID id, String label, int color, SecurityMode policy) {
        var net = network(id);
        if (net == null || !canEdit(player) || !net.canManage(player) || net.router.transferring() || !QuantumColor.valid(color)) return false;
        boolean repaint = net.networkColor() != color || net.networkAccess() != policy;
        net.configure(label, color, policy);
        net.registry.setDirty();
        if (repaint) net.registry.refreshColors(id);
        return true;
    }

    @Override public boolean online() { return live(); }

    void claimLegacy(UUID actor) {
        for (var id : unclaimed) {
            var net = network(id);
            if (net != null) net.claim(actor);
        }
        unclaimed = List.of();
    }

    void importFrom(QuantumControllerBlockEntity old) {
        if (!(level instanceof ServerLevel server)) return;
        var ids = old.unclaimed;
        if (old.legacy != null) {
            ids = old.legacy.migrate(QuantumNetworks.get(server), old.owner());
            if (ids.isEmpty()) {
                legacy = old.legacy;
                return;
            }
        }
        // A console moved before its first interaction must retain its one-time claim.
        if (old.owner() == null) {
            unclaimed = ids;
            if (owner() != null) claimLegacy(owner());
            setChanged();
        }
    }

    @Nullable UUID attachNetworks(QuantumNetworks registry, @Nullable UUID source) {
        if (legacy == null) return source;
        var ids = legacy.migrate(registry, owner());
        if (ids.isEmpty()) return null;
        if (owner() == null) unclaimed = ids;
        var id = legacy.source();
        legacy = null;
        setChanged();
        return id;
    }

    boolean savePending(ValueOutput output) {
        if (legacy == null) return false;
        output.store(legacy.raw().copy());
        return true;
    }

    @Override void saveDevice(ValueOutput output) {
        output.putInt(QuantumChargingSlots.KEY, mask);
        if (consoleId != null) output.store("console_id", UUIDUtil.CODEC, consoleId);
        if (!unclaimed.isEmpty()) output.store("unclaimed", UUIDUtil.CODEC.listOf(), unclaimed);
    }

    @Override boolean loadDevice(CompoundTag raw) {
        int selection = QuantumChargingSlots.read(raw);
        if (selection < 0) return false;
        legacy = null;
        unclaimed = List.of();
        mask = selection;
        consoleId = raw.read("console_id", UUIDUtil.CODEC).orElse(null);
        if (raw.getIntOr("schema", 1) == SCHEMA) {
            if (raw.contains("energy") || raw.contains("extra_networks")) return false;
            if (raw.contains("unclaimed")) {
                var ids = raw.read("unclaimed", UUIDUtil.CODEC.listOf()).orElse(null);
                if (owner() != null || ids == null || ids.size() > 8) return false;
                unclaimed = ids;
            }
            return true;
        }
        if (networkId() == null && !raw.contains("energy") && !raw.contains("extra_networks")
                && !raw.contains("charging_network") && raw.getIntOr("schema", 1) == 1) return true;
        legacy = QuantumLegacyNetworks.parse(raw);
        return legacy != null;
    }
}
