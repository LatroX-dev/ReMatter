package dev.latrox.rematter.energy;

import com.mojang.serialization.MapCodec;
import dev.latrox.rematter.content.ModContent;
import java.util.List;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.TypedEntityData;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

/** Portable FE buffers retain their entire stored state when broken, without copying it through creative picks. */
public final class EnergyCubeBlock extends Block implements EntityBlock {
    public static final EnumProperty<Direction> FACING=BlockStateProperties.HORIZONTAL_FACING;
    public static final IntegerProperty CHARGE=IntegerProperty.create("charge",0,8);
    public enum Flow implements net.minecraft.util.StringRepresentable {
        NONE, IN, OUT;
        @Override public String getSerializedName(){return name().toLowerCase(java.util.Locale.ROOT);}
    }
    public static final EnumProperty<Flow> FLOW=EnumProperty.create("flow",Flow.class);
    private final EnergyCubeTier tier;
    private final MapCodec<EnergyCubeBlock> codec;
    public EnergyCubeBlock(EnergyCubeTier tier,Properties properties){
        super(properties);this.tier=tier;codec=simpleCodec(p->new EnergyCubeBlock(tier,p));
        registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(CHARGE,0).setValue(FLOW,Flow.NONE));
    }
    public EnergyCubeTier tier(){return tier;}
    @Override protected MapCodec<? extends Block> codec(){return codec;}
    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){builder.add(FACING,CHARGE,FLOW);}
    @Override public @Nullable BlockState getStateForPlacement(BlockPlaceContext context){return defaultBlockState().setValue(FACING,context.getHorizontalDirection().getOpposite());}
    @Override protected BlockState rotate(BlockState state,Rotation rotation){return state.setValue(FACING,rotation.rotate(state.getValue(FACING)));}
    @Override protected BlockState mirror(BlockState state,Mirror mirror){return rotate(state,mirror.getRotation(state.getValue(FACING)));}
    @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){ return new EnergyCubeBlockEntity(pos,state); }
    @Override public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
        return level.isClientSide()||type!=ModContent.ENERGY_CUBE_ENTITY.get()?null:(world,pos,blockState,entity)->((EnergyCubeBlockEntity)entity).serverTick();
    }
    @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,@Nullable LivingEntity placer,ItemStack stack){
        super.setPlacedBy(level,pos,state,placer,stack);
        if(!level.isClientSide()&&level.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube)cube.placedBy(placer,stack);
    }
    @Override protected InteractionResult useWithoutItem(BlockState state,Level level,BlockPos pos,Player player,BlockHitResult hit){
        if(level.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube){
            if(!level.isClientSide()&&cube.interact(player)){
                if(player.isShiftKeyDown()){
                    var side=dev.latrox.rematter.content.MachinePortMode.Side.local(state.getValue(FACING),hit.getDirection());
                    if(cube.cycleSide(player,side)){
                        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("port.rematter.side_mode",side.label(),cube.sideMode(side).label()));
                        dev.latrox.rematter.content.ModSounds.play(level,pos,dev.latrox.rematter.content.ModSounds.PORT_CYCLE);
                    }
                }else if(player instanceof ServerPlayer server){
                    server.openMenu(cube,buffer->{buffer.writeBlockPos(pos);buffer.writeVarInt(tier.ordinal());buffer.writeUtf(cube.customName(),dev.latrox.rematter.content.CustomNames.MAX_LENGTH);});
                }
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }
    @Override protected boolean hasAnalogOutputSignal(BlockState state){return true;}
    @Override protected int getAnalogOutputSignal(BlockState state,Level level,BlockPos pos,Direction direction){
        return level.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube?dev.latrox.rematter.content.MachineComparators.energyCube(cube):0;
    }
    private record DropPlan(List<ItemStack> drops, boolean lossless) {}

    /** True only when breaking this Cube can produce every drop stack losslessly within Minecraft's real NbtAccounter wire quota. */
    public boolean canDropLosslessly(EnergyCubeBlockEntity cube, HolderLookup.Provider registries) {
        return planStoredDrops(cube, registries).lossless();
    }

    private DropPlan planStoredDrops(EnergyCubeBlockEntity cube, HolderLookup.Provider registries) {
        var result = new ItemStack(this);
        result.applyComponents(cube.collectComponents());
        dev.latrox.rematter.content.CustomNames.applyToStack(result, cube.customName());
        var data = cube.saveCustomOnly(registries);
        if (!cube.locked()) { data.remove("owner"); data.remove("security"); }
        if (EnergyCubeData.fitsDropBudget(data)) {
            var direct = result.copy();
            direct.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(cube.getType(), data));
            if (EnergyCubeData.fitsItemStackDropBudget(direct, registries)) {
                return new DropPlan(List.of(direct), true);
            }
        }
        var drops = new java.util.ArrayList<ItemStack>();
        boolean lossless = true;
        if (!cube.locked()) {
            for (int i = 0; i < cube.getContainerSize(); i++) {
                ItemStack slot = cube.getItem(i);
                if (slot.isEmpty()) continue;
                if (EnergyCubeData.fitsItemStackDropBudget(slot, registries)) {
                    drops.add(slot.copy());
                } else {
                    lossless = false;
                }
            }
            var emptyItems = new net.minecraft.nbt.ListTag();
            for (int i = 0; i < tier.chargingSlots(); i++) emptyItems.add(new net.minecraft.nbt.CompoundTag());
            data.put("items", emptyItems);
            if (data.contains("discharge_items")) {
                var emptyDischarge = new net.minecraft.nbt.ListTag();
                for (int i = 0; i < tier.dischargingSlots(); i++) emptyDischarge.add(new net.minecraft.nbt.CompoundTag());
                data.put("discharge_items", emptyDischarge);
            }
            if (EnergyCubeData.fitsDropBudget(data)) {
                var candidate = result.copy();
                candidate.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(cube.getType(), data));
                if (EnergyCubeData.fitsItemStackDropBudget(candidate, registries)) {
                    result = candidate;
                } else {
                    lossless = false;
                }
            } else {
                lossless = false;
            }
        } else {
            drops.addAll(EnergyCubeData.rescueOversizedLockedData(data, registries));
            if (EnergyCubeData.fitsDropBudget(data)) {
                var candidate = result.copy();
                candidate.set(DataComponents.BLOCK_ENTITY_DATA, TypedEntityData.of(cube.getType(), data));
                if (EnergyCubeData.fitsItemStackDropBudget(candidate, registries)) {
                    result = candidate;
                } else {
                    lossless = false;
                }
            } else {
                lossless = false;
            }
        }
        drops.addFirst(result);
        return new DropPlan(List.copyOf(drops), lossless);
    }

    public List<ItemStack> storedDrops(EnergyCubeBlockEntity cube, HolderLookup.Provider registries) {
        var plan = planStoredDrops(cube, registries);
        if (!plan.lossless()) {
            dev.latrox.rematter.ReMatter.LOGGER.warn(
                    "Dropped oversized Energy Cube at {} without unserializable NBT to prevent wire NbtAccounter overflow",
                    cube.getBlockPos());
        }
        return plan.drops();
    }
    public ItemStack storedDrop(EnergyCubeBlockEntity cube,HolderLookup.Provider registries){
        return storedDrops(cube, registries).getFirst();
    }
    @Override protected List<ItemStack> getDrops(BlockState state,LootParams.Builder builder){
        return builder.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof EnergyCubeBlockEntity cube
                ?storedDrops(cube,builder.getLevel().registryAccess()):List.of(new ItemStack(this));
    }
    @Override public ItemStack getCloneItemStack(LevelReader level,BlockPos pos,BlockState state,boolean includeData,Player player){
        // Vanilla appends BE data after this hook. A data pick must stop before that append, even for the owner.
        return includeData?ItemStack.EMPTY:new ItemStack(this);
    }
    @Override public boolean canEntityDestroy(BlockState state, net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.world.entity.Entity entity) {
        if (level instanceof net.minecraft.server.level.ServerLevel sl
                && sl.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube) {
            if (cube.owner() != null || cube.locked() || !canDropLosslessly(cube, sl.registryAccess())) {
                return false;
            }
        }
        return super.canEntityDestroy(state, level, pos, entity);
    }
    @Override public BlockState playerWillDestroy(Level level,BlockPos pos,BlockState state,Player player){
        if(!level.isClientSide()&&player.isCreative()&&level.getBlockEntity(pos) instanceof EnergyCubeBlockEntity cube&&cube.hasStoredContents())
            for (var drop : storedDrops(cube, level.registryAccess())) popResource(level, pos, drop);
        return super.playerWillDestroy(level,pos,state,player);
    }
}
