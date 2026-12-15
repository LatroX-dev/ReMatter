package dev.latrox.rematter.content;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/**
 * Configuration card: pairs Entangled Links, copies/pastes Machine, Energy Cube, Level Emitter,
 * Pressurized Tank, Pipe Valve, Matter Monitor, and Cell Filter setups, and opens an interactive
 * card editor GUI on Right-Click in air.
 */
public final class ConfigurationCardItem extends Item implements ItemDetails {
    public ConfigurationCardItem(Properties properties) {
        super(properties.stacksTo(1));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var hit = new BlockHitResult(context.getClickLocation(), context.getClickedFace(), context.getClickedPos(), context.isInside());
        return ConfigurationCardInteractions.interact(context.getPlayer(), context.getLevel(), context.getClickedPos(), context.getItemInHand(), hit);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        ItemStack otherHand = player.getItemInHand(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
        if (!player.isSpectator() && ConfigurationCardData.canPartitionCell(otherHand)) {
            if (player.isShiftKeyDown()) {
                if (!level.isClientSide()) {
                    var spec = CellPartitionData.read(otherHand).orElse(null);
                    if (spec == null) return InteractionResult.FAIL;
                    stack.set(ConfigurationCardData.TYPE.get(), ConfigurationCardData.fromCellFilter(spec));
                    player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_copied"));
                    ModSounds.play(level, player.blockPosition(), ModSounds.CONFIG_CARD_READ);
                }
                return InteractionResult.SUCCESS;
            }
            var data = stack.get(ConfigurationCardData.TYPE.get());
            var cellFilter = data == null ? null : data.cellFilterSetup().orElse(null);
            if (cellFilter != null) {
                if (!ConfigurationCardInteractions.hasEffectiveMask(data, "cell_filter")) {
                    if (!level.isClientSide()) {
                        player.sendOverlayMessage(Component.translatable("message.rematter.config_card.nothing_selected"));
                    }
                    return InteractionResult.FAIL;
                }
                if (!level.isClientSide()) {
                    if (!ConfigurationCardData.applyCellPartition(otherHand, cellFilter.spec())) return InteractionResult.FAIL;
                    player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cell_filter_pasted"));
                    ModSounds.play(level, player.blockPosition(), ModSounds.CONFIG_CARD_WRITE);
                }
                return InteractionResult.SUCCESS;
            }
        }
        if (player.isShiftKeyDown() && stack.has(ConfigurationCardData.TYPE.get())) {
            if (!level.isClientSide()) {
                stack.remove(ConfigurationCardData.TYPE.get());
                player.sendOverlayMessage(Component.translatable("message.rematter.config_card.cleared"));
                ModSounds.play(level, player.blockPosition(), ModSounds.CONFIG_CARD_CLEAR);
            }
            return InteractionResult.SUCCESS;
        }
        if (!player.isSpectator() && !player.isShiftKeyDown()) {
            if (player instanceof ServerPlayer serverPlayer) {
                int lockedSlot = hand == InteractionHand.OFF_HAND
                        ? Inventory.SLOT_OFFHAND
                        : serverPlayer.getInventory().getSelectedSlot();
                var data = stack.get(ConfigurationCardData.TYPE.get());
                serverPlayer.openMenu(
                        new SimpleMenuProvider(
                                (id, inv, p) -> new ConfigurationCardMenu(id, inv, hand, stack),
                                stack.getHoverName()),
                        buf -> ConfigurationCardMenu.writeInit(buf, lockedSlot, data));
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    @Override
    public void appendDetails(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        var data = stack.get(ConfigurationCardData.TYPE.get());
        if (data == null) {
            tooltip.accept(Component.translatable("tooltip.rematter.config_card.empty").withStyle(ChatFormatting.GRAY));
            tooltip.accept(Component.translatable("tooltip.rematter.config_card.edit_hint").withStyle(ChatFormatting.DARK_GRAY));
            return;
        }
        switch (data.kind()) {
            case "link" -> data.linkOrigin().ifPresent(link -> tooltip.accept(
                    (link.dimensional()
                            ? Component.translatable("tooltip.rematter.config_card.dimensional_link",
                                    link.dimension().identifier().toString(), link.pos().getX(), link.pos().getY(), link.pos().getZ())
                            : Component.translatable("tooltip.rematter.config_card.link",
                                    link.pos().getX(), link.pos().getY(), link.pos().getZ()))
                            .withStyle(link.dimensional() ? ChatFormatting.AQUA : ChatFormatting.LIGHT_PURPLE)));
            case "machine" -> data.machineSetup().ifPresent(machine -> {
                tooltip.accept(Component.translatable("tooltip.rematter.config_card.machine",
                        Component.translatable("block.rematter." + machine.sourceKind().id())).withStyle(ChatFormatting.GREEN));
                if (machine.blueprint() != null) {
                    var bp = machine.blueprint();
                    tooltip.accept(Component.translatable("tooltip.rematter.config_card.blueprint",
                            bp.width(), bp.height(), bp.depth(),
                            Component.translatable("screen.rematter.blueprint.shell_style." + bp.shellStyle().id()),
                            bp.ports()).withStyle(ChatFormatting.AQUA));
                }
                if (machine.sourceKind() == MachineKind.INDUSTRIAL_DECOMPOSER && machine.leachingMode() != OreProcessing.LeachingMode.OFF) {
                    tooltip.accept(Component.translatable("screen.rematter.leaching_mode." + machine.leachingMode().id())
                            .withStyle(ChatFormatting.AQUA));
                }
            });
            case "energy_cube" -> data.energyCubeSetup().ifPresent(cube -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.energy_cube",
                            Component.translatable("block.rematter." + cube.sourceTier().id())).withStyle(ChatFormatting.GOLD)));
            case "level_emitter" -> data.levelEmitterSetup().ifPresent(emitter -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.level_emitter",
                            Component.translatable("block.rematter.matter_level_emitter")).withStyle(ChatFormatting.AQUA)));
            case "pressurized_tank" -> data.pressurizedTankSetup().ifPresent(tank -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.pressurized_tank",
                            Component.translatable("block.rematter." + tank.sourceTier().id())).withStyle(ChatFormatting.AQUA)));
            case "pipe_valve" -> data.pipeValveSetup().ifPresent(valve -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.pipe_valve",
                            Component.translatable("block.rematter.pipe_valve")).withStyle(ChatFormatting.AQUA)));
            case "pipe_connector" -> data.pipeConnectorSetup().ifPresent(conn -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.pipe_connector",
                            Component.translatable("screen.rematter.pipe_connector.medium." + conn.medium().id()),
                            Component.translatable("port.rematter.pipe_mode." + conn.sideOverride().getSerializedName()))
                            .withStyle(ChatFormatting.AQUA)));
            case "storage_bin" -> data.storageBinSetup().ifPresent(bin -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.storage_bin",
                            Component.translatable("block.rematter." + bin.sourceTier().id())).withStyle(ChatFormatting.AQUA)));
            case "fluid_pump" -> data.fluidPumpSetup().ifPresent(pump -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.fluid_pump",
                            Component.translatable("block.rematter.fluid_pump")).withStyle(ChatFormatting.AQUA)));
            case "charging_pad" -> data.chargingPadSetup().ifPresent(pad -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.charging_pad",
                            Component.translatable("block.rematter.charging_pad")).withStyle(ChatFormatting.AQUA)));
            case "matter_void" -> data.matterVoidSetup().ifPresent(mv -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.matter_void",
                            Component.translatable("block.rematter.matter_void")).withStyle(ChatFormatting.AQUA)));
            case "matter_monitor" -> data.matterMonitorSetup().ifPresent(monitor -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.matter_monitor",
                            Component.translatable("block.rematter.matter_monitor")).withStyle(ChatFormatting.AQUA)));
            case "monitor_target" -> data.monitorTarget().ifPresent(target -> tooltip.accept(
                    Component.translatable("tooltip.rematter.config_card.monitor_target",
                            target.pos().getX(), target.pos().getY(), target.pos().getZ()).withStyle(ChatFormatting.AQUA)));
            case "cell_filter" -> data.cellFilterSetup().ifPresent(filter -> tooltip.accept(
                    (filter.spec().restricted()
                            ? Component.translatable("tooltip.rematter.config_card.cell_filter", filter.spec().allowed().size())
                            : Component.translatable("tooltip.rematter.config_card.cell_filter_any"))
                            .withStyle(ChatFormatting.AQUA)));
            default -> tooltip.accept(Component.translatable("tooltip.rematter.config_card.empty").withStyle(ChatFormatting.GRAY));
        }
        int applicable = ConfigurationCardData.applicableMaskForKind(data.kind());
        int activeMask = data.applyMask() & applicable;
        if (applicable != 0 && activeMask != applicable) {
            tooltip.accept(Component.translatable("tooltip.rematter.config_card.partial_mask",
                    Integer.bitCount(activeMask), Integer.bitCount(applicable)).withStyle(ChatFormatting.YELLOW));
        }
        tooltip.accept(Component.translatable("tooltip.rematter.config_card.edit_hint").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.accept(Component.translatable("tooltip.rematter.config_card.clear_hint").withStyle(ChatFormatting.DARK_GRAY));
    }
}
