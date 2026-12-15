package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.Phase;
import dev.latrox.rematter.chemistry.SubstanceId;
import dev.latrox.rematter.chemistry.SubstanceKey;
import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.transfer.fluid.FluidResource;

/**
 * Portable Pressurized Tank BlockItem preserving stored fluids, ReMatter substances, external Mekanism chemicals,
 * typed TankFilter, Void Excess, Transfer Mode, and port configuration across break/place and tier upgrades.
 */
public final class ChemicalTankItem extends BlockItem implements ItemDetails {
    private static final int BAR_COLOR = 0x57CDDB;
    private static final int PRIMAL_BAR_COLOR = 0x8A5CFF;
    private final PressurizedTankTier tier;

    public ChemicalTankItem(ChemicalTankBlock block, Properties properties) {
        super(block, properties.stacksTo(1));
        this.tier = block.tier();
    }

    public PressurizedTankTier tier() { return tier; }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        ItemStack stack = context.getItemInHand();
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data != null) {
            if (data.type() != ModContent.CHEMICAL_TANK_ENTITY.get()
                    || !ChemicalTankBlockEntity.validatePortableTag(
                            data.copyTagWithoutId(), tier, tier.capacity(), context.getLevel().registryAccess())) {
                return InteractionResult.FAIL;
            }
        }
        return super.place(context);
    }

    public long storedAmount(ItemStack stack) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null || data.type() != ModContent.CHEMICAL_TANK_ENTITY.get()) return 0L;
        CompoundTag raw = data.copyTagWithoutId();
        if (!ChemicalTankBlockEntity.validatePortableTag(raw, tier, tier.capacity(), null)) return 0L;
        if (!(raw.get("amount") instanceof LongTag)) return 0L;
        return Math.clamp(raw.getLongOr("amount", 0L), 0L, tier.capacity());
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return storedAmount(stack) > 0L;
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        return Math.max(1, Math.round(13.0F * storedAmount(stack) / Math.max(1L, tier.capacity())));
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return tier == PressurizedTankTier.PRIMAL ? PRIMAL_BAR_COLOR : BAR_COLOR;
    }

    @Override
    public void appendDetails(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        var data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) return;
        CompoundTag raw = data.copyTagWithoutId();
        if (data.type() != ModContent.CHEMICAL_TANK_ENTITY.get()
                || !ChemicalTankBlockEntity.validatePortableTag(raw, tier, tier.capacity(), context.registries())) {
            tooltip.accept(Component.translatable("tooltip.rematter.pressurized_tank.locked").withStyle(ChatFormatting.RED));
            return;
        }
        long amount = raw.getLongOr("amount", 0L);
        String capStr = String.format(Locale.US, "%,d", tier.capacity());
        if (amount > 0L) {
            String amtStr = String.format(Locale.US, "%,d", amount);
            if (raw.contains("fluid")) {
                var ops = context.registries() != null
                        ? context.registries().createSerializationContext(NbtOps.INSTANCE)
                        : NbtOps.INSTANCE;
                FluidResource fluid = FluidResource.CODEC.parse(ops, raw.get("fluid")).result().orElse(FluidResource.EMPTY);
                Component name;
                if (!fluid.isEmpty()) {
                    name = ChemicalTankBlockEntity.fluidDisplayName(fluid);
                } else if (raw.get("fluid") instanceof CompoundTag fTag
                        && fTag.get("id") instanceof net.minecraft.nbt.StringTag idTag) {
                    Identifier fid = Identifier.tryParse(idTag.value());
                    Fluid base = fid != null && BuiltInRegistries.FLUID.containsKey(fid) ? BuiltInRegistries.FLUID.getValue(fid) : Fluids.EMPTY;
                    name = base != Fluids.EMPTY ? FluidResource.of(base).getHoverName() : Component.literal(idTag.value());
                } else {
                    name = Component.literal("?");
                }
                tooltip.accept(Component.translatable("tooltip.rematter.pressurized_tank.stored_fluid",
                        name, amtStr, capStr).withStyle(ChatFormatting.AQUA));
            } else if (raw.contains("sub_id") && raw.contains("sub_phase")) {
                try {
                    var key = new SubstanceKey(SubstanceId.parse(raw.getStringOr("sub_id", "")),
                            Phase.valueOf(raw.getStringOr("sub_phase", "").toUpperCase(Locale.ROOT)));
                    Component subName = Component.translatable("substance." + key.id().namespace() + "." + key.id().path());
                    tooltip.accept(Component.translatable("tooltip.rematter.pressurized_tank.stored_matter",
                            subName, amtStr, capStr).withStyle(ChatFormatting.AQUA));
                } catch (IllegalArgumentException ignored) {}
            } else if (raw.contains("ext_chem")) {
                tooltip.accept(Component.translatable("tooltip.rematter.pressurized_tank.stored_chemical",
                        raw.getStringOr("ext_chem", ""), amtStr, capStr).withStyle(ChatFormatting.AQUA));
            }
        }
        TankFilter filter = TankFilter.readNbtStrict(raw);
        if (filter != null && !filter.isNone()) {
            tooltip.accept(Component.translatable("tooltip.rematter.pressurized_tank.filter",
                    formatFilterName(filter)).withStyle(ChatFormatting.GRAY));
        }
        if (raw.getBooleanOr("void_excess", false)) {
            tooltip.accept(Component.translatable("screen.rematter.chemical_tank.void_excess.on").withStyle(ChatFormatting.GOLD));
        }
        String mode = raw.getStringOr("mode", "");
        if (!mode.isEmpty() && !"buffer".equals(mode)) {
            tooltip.accept(Component.translatable("screen.rematter.chemical_tank.mode." + mode).withStyle(ChatFormatting.GRAY));
        }
    }

    private static Component formatFilterName(TankFilter filter) {
        return switch (filter.kind()) {
            case NONE -> Component.empty();
            case MATTER -> Component.translatable("substance." + filter.matter().id().namespace() + "." + filter.matter().id().path());
            case FLUID -> {
                Identifier id = filter.resourceId();
                if (id != null && BuiltInRegistries.FLUID.containsKey(id)) {
                    Fluid f = BuiltInRegistries.FLUID.getValue(id);
                    if (f != Fluids.EMPTY) yield FluidResource.of(f).getHoverName();
                }
                yield Component.literal(id == null ? "" : id.toString());
            }
            case CHEMICAL -> Component.literal(filter.resourceId() == null ? "" : filter.resourceId().toString());
        };
    }
}
