package dev.latrox.rematter.content;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

abstract class QuantumDeviceBlock extends Block implements EntityBlock {
    private static final String CARRY = "rematter_quantum";

    QuantumDeviceBlock(Properties properties) { super(properties); }

    @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level instanceof ServerLevel && level.getBlockEntity(pos) instanceof QuantumDeviceBlockEntity device) {
            device.placedBy(placer, stack);
            var data = stack.get(DataComponents.CUSTOM_DATA);
            if (data == null) return;
            var saved = data.copyTag().getCompound(CARRY).orElse(null);
            if (saved == null) return;
            // Preserve legacy reserves for their original owner and reset the new console.
            if (device.owner() == null || !device.owner().toString().equals(saved.getStringOr("owner", ""))) {
                if (device instanceof QuantumControllerBlockEntity hub) {
                    var old = new QuantumControllerBlockEntity(pos, state);
                    old.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
                    if (old.locked()) {
                        // Preserve the unreadable data exactly, with no active network or FE access.
                        hub.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
                    } else {
                        hub.importFrom(old);
                    }
                }
                device.inheritAnchor(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
                return;
            }
            device.loadCustomOnly(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved));
            if (device.locked()) return;
            device.setCustomName(CustomNames.fromStack(stack));
            if (device instanceof QuantumConnectorBlockEntity link) {
                QuantumConnectorBlock.MODE.getValue(saved.getStringOr("mode", "")).ifPresent(link::setMode);
            }
            device.refresh();
        }
    }

    @Override public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player,
                                                  ItemStack tool, boolean harvest, FluidState fluid) {
        if (!level.isClientSide() && (!(level.getBlockEntity(pos) instanceof QuantumDeviceBlockEntity device)
                || !device.canRemove(player))) return false;
        return super.onDestroyedByPlayer(state, level, pos, player, tool, harvest, fluid);
    }

    @Override protected List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
        var stack = new ItemStack(this);
        if (builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof QuantumDeviceBlockEntity device) {
            if (device.locked()) return List.of();
            var tag = new CompoundTag();
            var saved = device.saveCustomOnly(builder.getLevel().registryAccess());
            if (device instanceof QuantumConnectorBlockEntity link) saved.putString("mode", link.mode().getSerializedName());
            tag.put(CARRY, saved);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            CustomNames.applyToStack(stack, device.customName());
        }
        return List.of(stack);
    }

    @Override protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof QuantumDeviceBlockEntity device
                && level.mayInteract(player, pos) && device.interact(server)) {
            server.openMenu(device, buf -> {
                buf.writeBlockPos(pos);
                buf.writeBoolean(device instanceof QuantumControllerBlockEntity);
            });
        }
        return InteractionResult.SUCCESS;
    }

    @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, net.minecraft.util.RandomSource random) {
        if (level.getBlockEntity(pos) instanceof QuantumDeviceBlockEntity device) device.syncChunkAnchor();
    }

    @Override protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        ChunkRevisions.touchLoaded(level, pos);
        MatterCableBlock.refreshLoadedAround(level, pos);
    }
}
