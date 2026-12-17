package dev.latrox.rematter.energy;

import dev.latrox.rematter.content.ChunkAnchorManager;
import dev.latrox.rematter.content.ChunkLoadingConfig;
import dev.latrox.rematter.content.ChunkMapSnapshot;
import dev.latrox.rematter.content.ModContent;
import dev.latrox.rematter.content.QuantumDeviceBlockEntity;
import dev.latrox.rematter.network.ChunkMapPayload;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jspecify.annotations.Nullable;

/** Only the local device owner can install or recover the upgrade, even on a public console. */
final class QuantumAnchorSlots {
    private final QuantumMenu menu;
    private final @Nullable QuantumDeviceBlockEntity device;
    private final Player viewer;
    private final DataSlot access = DataSlot.standalone();
    final DataSlot active = DataSlot.standalone();
    final DataSlot total = DataSlot.standalone();
    final DataSlot maximum = DataSlot.standalone();
    final DataSlot required = DataSlot.standalone();
    private long lastMap = Long.MIN_VALUE;
    boolean visible;

    QuantumAnchorSlots(QuantumMenu menu, @Nullable QuantumDeviceBlockEntity device, Inventory inventory,
                       Consumer<Slot> slots, Consumer<DataSlot> data) {
        this.menu = menu;
        this.device = device;
        viewer = inventory.player;
        var contents = device != null && ownsDevice() ? device.anchorInventory() : new SimpleContainer(1);
        slots.accept(new Slot(contents, 0, 287, 27) {
            @Override public int getMaxStackSize() { return 1; }
            @Override public boolean mayPlace(ItemStack stack) {
                return allowed(viewer) && stack.is(ModContent.ANCHOR_UPGRADE.get());
            }
            @Override public boolean mayPickup(Player player) { return allowed(player); }
            @Override public boolean isActive() { return visible && ownsDevice(); }
        });
        for (int i = 0; i < 36; i++) {
            int y = i < 27 ? 148 + (i / 9) * 18 : 206;
            slots.accept(new Slot(inventory, (i + 9) % 36, 80 + (i % 9) * 18, y) {
                @Override public boolean isActive() { return visible; }
            });
        }
        data.accept(access);
        data.accept(active);
        data.accept(total);
        data.accept(maximum);
        data.accept(required);
        update();
    }

    boolean ownsDevice() {
        return device == null ? access.get() != 0
                : viewer.getUUID().equals(device.owner()) && device.canManageSecurity(viewer);
    }

    boolean allowed(Player player) {
        return player == viewer && player.containerMenu == menu && (device == null ? visible : menu.stillValid(player))
                && ownsDevice();
    }

    void update() {
        if (device == null || !(device.getLevel() instanceof ServerLevel server)) return;
        boolean owner = ownsDevice();
        access.set(owner ? 1 : 0);
        active.set(owner && device.anchorStatus().active() ? 1 : 0);
        total.set(owner ? ChunkAnchorManager.ownerChunkCount(server.getServer(), device.owner()) : 0);
        maximum.set(ChunkLoadingConfig.maxChunksPerPlayer());
        required.set(device.anchorChunks().size());
    }

    void sendMap(ServerPlayer player) {
        if (device == null || !allowed(player) || !(device.getLevel() instanceof ServerLevel server)) return;
        long now = server.getGameTime();
        if (lastMap != Long.MIN_VALUE && now - lastMap < 5) return;
        lastMap = now;
        var snapshot = ChunkMapSnapshot.capture(server, device.getBlockPos(), device.owner(), device.anchorChunks(), player, true);
        PacketDistributor.sendToPlayer(player, new ChunkMapPayload.Sync(menu.containerId, snapshot));
    }
}
