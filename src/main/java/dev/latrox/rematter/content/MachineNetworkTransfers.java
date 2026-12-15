package dev.latrox.rematter.content;

import dev.latrox.rematter.automation.AutomationPort;
import dev.latrox.rematter.chemistry.MatterNetworkInventory;
import dev.latrox.rematter.chemistry.MatterStore;
import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.ReservedSubstances;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

/** Lazy matter network discovery, reserves, transfer activity and recovery of held resources. */
final class MachineNetworkTransfers {
    private MachineMatterNetwork cachedNetwork;
    private long nextMatterActivityTick;

    private final MachineBlockEntity machine;

    MachineNetworkTransfers(MachineBlockEntity machine) {
        this.machine = machine;
    }

    void clearNetwork() {
        cachedNetwork = null;
    }

    long effectiveNetworkReserve(SubstanceKey key) {
        long local = machine.settings().networkReserve();
        long global = (machine.getLevel() instanceof ServerLevel server && machine.networkOwner() != null)
                ? NetworkReservesSavedData.get(server.getServer()).amount(machine.networkOwner(), key) : 0L;
        return Math.max(local, global);
    }

    long effectivePrimalNetworkReserve() {
        return effectiveNetworkReserve(new SubstanceKey(ReservedSubstances.PRIMAL_MATTER, Phase.SOLID));
    }

    boolean violatesNetworkReserve(@Nullable MatterStore store, Map<SubstanceKey, Long> inputs) {
        if (store == null || inputs.isEmpty()) return false;
        for (var entry : inputs.entrySet()) {
            long reserve = effectiveNetworkReserve(entry.getKey());
            if (reserve <= 0L) continue;
            long available = store.amount(entry.getKey());
            if (available >= entry.getValue() && available - entry.getValue() < reserve) return true;
        }
        return false;
    }

    boolean releaseHeldOrder(ServerPlayer player, UUID orderId) {
        var host = machine.automationHost();
        if (host == null || !machine.networkLive() || player.isSpectator() || !machine.canRemove(player)) return false;
        var held = host.heldResources(orderId).orElse(null);
        if (held == null) return false;
        var taken = new TreeMap<AutomationPort.Resource, Long>();
        FluidResource tank = machine.fluids().getResource(0);
        long room = MachineBlockEntity.TANK_CAPACITY - machine.fluids().getAmountAsLong(0);
        for (var entry : held.entrySet()) {
            var resource = entry.getKey();
            Identifier id = Identifier.parse(resource.id());
            switch (resource.kind()) {
                case MATTER -> taken.put(resource, entry.getValue());
                case ITEM -> {
                    if (BuiltInRegistries.ITEM.containsKey(id) && !new ItemStack(BuiltInRegistries.ITEM.getValue(id)).isEmpty())
                        taken.put(resource, entry.getValue());
                }
                case FLUID -> {
                    if (room == 0 || !BuiltInRegistries.FLUID.containsKey(id)) continue;
                    var fluid = FluidResource.of(BuiltInRegistries.FLUID.getValue(id));
                    if (fluid.isEmpty() || !tank.isEmpty() && !tank.equals(fluid)) continue;
                    long amount = Math.min(room, entry.getValue());
                    taken.put(resource, amount);
                    tank = fluid;
                    room -= amount;
                }
            }
        }
        if (taken.isEmpty() || !host.releaseHeld(orderId, taken)) {
            player.sendSystemMessage(Component.translatable("message.rematter.release_blocked"));
            return false;
        }
        for (var entry : taken.entrySet()) {
            var resource = entry.getKey();
            long amount = entry.getValue();
            switch (resource.kind()) {
                case MATTER -> player.getInventory().placeItemBackInInventory(MatterRecoveryItem.create(resource.matterKey(), amount));
                case ITEM -> {
                    var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(resource.id()));
                    for (long left = amount; left > 0; ) {
                        int count = (int) Math.min(left, item.getDefaultMaxStackSize());
                        player.getInventory().placeItemBackInInventory(new ItemStack(item, count));
                        left -= count;
                    }
                }
                case FLUID -> machine.fluids().set(0, tank, (int) (machine.fluids().getAmountAsLong(0) + amount));
            }
        }
        player.sendSystemMessage(Component.translatable(taken.equals(held)
                ? "message.rematter.release_complete" : "message.rematter.release_partial"));
        machine.setChanged();
        return true;
    }

    void publishNetworkActivity(MachineMatterNetwork network, List<MatterNetworkInventory.MemberActivity> activity) {
        if (activity.isEmpty() || !(machine.getLevel() instanceof ServerLevel server) || server.getGameTime() < nextMatterActivityTick
                || !network.hasCables()
                || !MatterCableActivity.beginRouteLookup(server) || !network.current(machine, false)) return;
        nextMatterActivityTick = machine.getLevel().getGameTime() + 6;
        network.pulseActivity(server, machine.getBlockPos(), activity);
    }

    void cacheNetwork(MachineMatterNetwork network) { cachedNetwork = network; }

    MachineMatterNetwork matterNetwork(boolean deep) {
        if (cachedNetwork == null || !cachedNetwork.current(machine, deep)) {
            cachedNetwork = MachineMatterNetwork.discover(machine);
        }
        return cachedNetwork;
    }

    long recoverMatter(UUID actor, SubstanceKey key, long maximum) {
        if (actor == null || key == null || maximum <= 0 || !Objects.equals(machine.networkOwner(), actor) || !machine.networkLive()
                || TransferState.hasOpenTransaction()) return 0;
        if (machine.kind().isStorage()) {
            if (!machine.storageStatus().equals("ready")) return 0;
            long accepted = machine.insertable(machine.matterStore(), key, maximum);
            if (accepted == 0 || !machine.matterStore().apply(Map.of(), Map.of(key, accepted))) return 0;
            machine.setChanged();
            return accepted;
        }
        var network = matterNetwork(true);
        if (!network.ready()) return 0;
        long accepted = machine.insertable(network.inventory(), key, maximum);
        if (accepted == 0) return 0;
        var activity = machine.commitNetworkMatter(network, Map.of(), Map.of(key, accepted));
        if (activity == null) return 0;
        network.markChanged();
        publishNetworkActivity(network, activity);
        return accepted;
    }
}
