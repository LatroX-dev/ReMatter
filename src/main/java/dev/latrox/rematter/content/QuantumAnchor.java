package dev.latrox.rematter.content;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

/** A single physical upgrade. Only the owner's menu exposes the contents. */
final class QuantumAnchor extends SimpleContainer {
    private final QuantumDeviceBlockEntity device;
    private ChunkAnchorManager.Status status = ChunkAnchorManager.Status.IDLE;
    private boolean restoring;

    QuantumAnchor(QuantumDeviceBlockEntity device) {
        super(1);
        this.device = device;
    }

    static boolean valid(ItemStack stack) {
        return stack.getCount() == 1 && stack.is(ModContent.ANCHOR_UPGRADE.get());
    }

    boolean installed() { return valid(getItem(0)); }
    ChunkAnchorManager.Status status() { return status; }

    @Override public int getMaxStackSize() { return 1; }

    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return slot == 0 && stack.is(ModContent.ANCHOR_UPGRADE.get());
    }

    void restore(ItemStack stack) {
        restoring = true;
        try {
            setItem(0, stack);
            status = ChunkAnchorManager.Status.IDLE;
        } finally {
            restoring = false;
        }
    }

    @Override public void setChanged() {
        super.setChanged();
        if (restoring) return;
        device.setChanged();
        device.syncChunkAnchor();
    }

    void sync(ServerLevel server) {
        if (installed() && device.owner() != null) {
            status = ChunkAnchorManager.sync(server, device.getBlockPos(), device.owner(), device.anchorChunks());
        } else {
            ChunkAnchorManager.release(server, device.getBlockPos());
            status = ChunkAnchorManager.Status.IDLE;
        }
    }
}
