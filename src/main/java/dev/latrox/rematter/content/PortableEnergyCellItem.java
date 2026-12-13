package dev.latrox.rematter.content;

import dev.latrox.rematter.compat.CuriosSupport;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.RootCommitJournal;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

/**
 * Pocket rechargeable FE battery (4 tiers: 4M / 32M / 256M / 2,048M FE) that charges and discharges
 * in any FE dock and optionally recharges FE-capable items in the player's inventory and Curios slots.
 * All auto-charge transfers mutate both the bound source slot and target slot atomically inside the
 * same NeoForge {@link Transaction}, re-validating slot identity before each target and guarding
 * against re-entrancy per physical source slot.
 */
public final class PortableEnergyCellItem extends Item {
    public static final int CAPACITY = 4_000_000;
    public static final int MAX_TRANSFER = 16_000;
    private static final int BAR_COLOR = 0xEA4848;
    private static final int BAR_ACTIVE_COLOR = 0x4FE18E;
    private static final ThreadLocal<Set<String>> ACTIVE_SLOTS = ThreadLocal.withInitial(HashSet::new);
    private final PortableEnergyCellTier tier;

    public PortableEnergyCellItem(Properties properties) {
        this(properties, PortableEnergyCellTier.BASIC);
    }

    public PortableEnergyCellItem(Properties properties, PortableEnergyCellTier tier) {
        super(properties.stacksTo(1));
        this.tier = tier;
    }

    public PortableEnergyCellTier tier() { return tier; }
    public int capacity() { return tier.capacity(); }
    public int maxTransfer() { return tier.maxTransfer(); }

    public static int capacity(ItemStack stack) {
        return stack.getItem() instanceof PortableEnergyCellItem cell ? cell.capacity() : CAPACITY;
    }

    public static int maxTransfer(ItemStack stack) {
        return stack.getItem() instanceof PortableEnergyCellItem cell ? cell.maxTransfer() : MAX_TRANSFER;
    }

    public static int energy(ItemStack stack) {
        return Math.clamp(stack.getOrDefault(PortableEnergyCellData.ENERGY.get(), 0), 0, capacity(stack));
    }

    public static void setEnergy(ItemStack stack, int value) {
        int clamped = Math.clamp(value, 0, capacity(stack));
        if (clamped <= 0) stack.remove(PortableEnergyCellData.ENERGY.get());
        else stack.set(PortableEnergyCellData.ENERGY.get(), clamped);
    }

    public static boolean autoCharge(ItemStack stack) {
        return Boolean.TRUE.equals(stack.get(PortableEnergyCellData.AUTO_CHARGE.get()));
    }

    public static void setAutoCharge(ItemStack stack, boolean enabled) {
        if (!enabled) stack.remove(PortableEnergyCellData.AUTO_CHARGE.get());
        else stack.set(PortableEnergyCellData.AUTO_CHARGE.get(), true);
    }

    public static ItemStack createCharged() {
        return createCharged(PortableEnergyCellTier.BASIC);
    }

    public static ItemStack createCharged(PortableEnergyCellTier tier) {
        var stack = new ItemStack(ModContent.PORTABLE_ENERGY_CELLS.get(tier).get());
        setEnergy(stack, tier.capacity());
        return stack;
    }

    @Override public boolean isBarVisible(ItemStack stack) { return true; }
    @Override public int getBarWidth(ItemStack stack) { return Math.round(13.0F * energy(stack) / capacity()); }
    @Override public int getBarColor(ItemStack stack) { return autoCharge(stack) ? BAR_ACTIVE_COLOR : BAR_COLOR; }

    @Override
    public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
        return slotChanged || !ItemStack.isSameItem(oldStack, newStack);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player.isSpectator() || !player.isShiftKeyDown()) return InteractionResult.PASS;
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide()) {
            boolean next = !autoCharge(stack);
            setAutoCharge(stack, next);
            player.sendOverlayMessage(Component.translatable(next
                    ? "message.rematter.portable_energy_cell.mode_on"
                    : "message.rematter.portable_energy_cell.mode_off"));
            ModSounds.play(level, player.blockPosition(), next ? ModSounds.ENERGY_CELL_ON : ModSounds.ENERGY_CELL_OFF);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity entity, @Nullable EquipmentSlot slot) {
        if (!autoCharge(stack) || !(entity instanceof Player player) || player.isSpectator()) return;
        if (Transaction.getCurrentOpenedTransaction() != null) return;
        int slotIdx = findInventorySlot(player.getInventory(), stack);
        if (slotIdx < 0) return;
        var wrapper = VanillaContainerWrapper.of(player.getInventory());
        ItemAccess sourceAccess = ItemAccess.forHandlerIndexStrict(wrapper, slotIdx);
        chargePlayerFromAccess(player, sourceAccess, () -> player.getInventory().getItem(slotIdx),
                "inv:" + player.getUUID() + ":" + slotIdx, stack.getItem(), slotIdx, true);
    }

    /** Called by the optional Curios integration when worn in a Curios slot, bound to the real Curios ItemAccess. */
    public static void tickInCurio(Player player, ItemAccess sourceAccess, String slotKey, ItemStack stack) {
        tickInCurio(player, sourceAccess, null, slotKey, stack);
    }

    /** Called by the optional Curios integration with a live slot-stack probe to detect identical-value replacement batteries. */
    public static void tickInCurio(Player player, ItemAccess sourceAccess, @Nullable Supplier<ItemStack> liveSlotStack,
                                   String slotKey, ItemStack stack) {
        if (player.level().isClientSide() || !autoCharge(stack) || player.isSpectator()) return;
        if (Transaction.getCurrentOpenedTransaction() != null) return;
        chargePlayerFromAccess(player, sourceAccess, liveSlotStack, slotKey, stack.getItem(), -1, true);
    }

    /** Charges player inventory items and any Curios-equipped items atomically from a battery in the player's inventory. */
    public static int chargePlayerItems(ItemStack batteryStack, Player player) {
        if (batteryStack.isEmpty() || !(batteryStack.getItem() instanceof PortableEnergyCellItem)) return 0;
        if (Transaction.getCurrentOpenedTransaction() != null) return 0;
        int slotIdx = findInventorySlot(player.getInventory(), batteryStack);
        if (slotIdx < 0) return 0;
        var wrapper = VanillaContainerWrapper.of(player.getInventory());
        ItemAccess sourceAccess = ItemAccess.forHandlerIndexStrict(wrapper, slotIdx);
        return chargePlayerFromAccess(player, sourceAccess, () -> player.getInventory().getItem(slotIdx),
                "inv:" + player.getUUID() + ":" + slotIdx, batteryStack.getItem(), slotIdx, false);
    }

    /** Distributes up to the cell's per-tick transfer limit atomically within an Inventory. */
    public static int chargeInventoryItems(ItemStack batteryStack, Inventory inventory) {
        if (batteryStack.isEmpty() || !(batteryStack.getItem() instanceof PortableEnergyCellItem)) return 0;
        if (Transaction.getCurrentOpenedTransaction() != null) return 0;
        int slotIdx = findInventorySlot(inventory, batteryStack);
        if (slotIdx < 0) return 0;
        var wrapper = VanillaContainerWrapper.of(inventory);
        ItemAccess sourceAccess = ItemAccess.forHandlerIndexStrict(wrapper, slotIdx);
        String key = "inv:" + (inventory.player != null ? inventory.player.getUUID() : System.identityHashCode(inventory)) + ":" + slotIdx;
        return chargeInventoryFromAccess(inventory, sourceAccess, () -> inventory.getItem(slotIdx), key, batteryStack.getItem(), slotIdx, false);
    }

    /** Atomic transactional transfer from a bound {@link ItemAccess} source to a single target {@link EnergyHandler}. */
    public static int chargeTargetAtomically(ItemAccess sourceAccess, Item expectedItem, boolean requireAutoCharge,
                                             String sourceSlotKey, EnergyHandler sink, int budget) {
        return chargeHandlersAtomically(sourceAccess, null, expectedItem, requireAutoCharge, sourceSlotKey, java.util.List.of(sink), budget);
    }

    /** Multi-target atomic transfer mirroring the exact auto-charge source-identity and slot-reference re-validation loop. */
    static int chargeHandlersAtomically(ItemAccess sourceAccess, @Nullable Supplier<ItemStack> liveSlotStack,
                                        Item expectedItem, boolean requireAutoCharge,
                                        String sourceSlotKey, java.util.List<EnergyHandler> sinks, int budget) {
        if (budget <= 0 || sinks.isEmpty() || Transaction.getCurrentOpenedTransaction() != null) return 0;
        var active = ACTIVE_SLOTS.get();
        if (!active.add(sourceSlotKey)) return 0;
        try {
            ItemResource expectedRes = sourceAccess.getResource();
            var expectedStack = new AtomicReference<>(liveSlotStack != null ? liveSlotStack.get() : null);
            if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return 0;
            EnergyHandler source = sourceAccess.getCapability(Capabilities.Energy.ITEM);
            if (source == null) return 0;
            int remaining = (int) Math.min(budget, source.getAmountAsLong());
            int sentTotal = 0;
            for (EnergyHandler sink : sinks) {
                if (remaining <= 0) break;
                if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return sentTotal;
                int moved = transferExact(sourceAccess, expectedRes, liveSlotStack, expectedStack, expectedItem, requireAutoCharge, source, sink, remaining);
                if (moved > 0) {
                    expectedRes = debitedResource(expectedRes, expectedItem, moved);
                    remaining -= moved;
                    sentTotal += moved;
                }
            }
            return sentTotal;
        } finally {
            active.remove(sourceSlotKey);
        }
    }

    private static int chargePlayerFromAccess(Player player, ItemAccess sourceAccess, @Nullable Supplier<ItemStack> liveSlotStack,
                                              String sourceSlotKey, Item expectedItem, int skipInventorySlot, boolean requireAutoCharge) {
        var active = ACTIVE_SLOTS.get();
        if (!active.add(sourceSlotKey)) return 0;
        try {
            ItemResource expectedRes = sourceAccess.getResource();
            var expectedStack = new AtomicReference<>(liveSlotStack != null ? liveSlotStack.get() : null);
            if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return 0;
            EnergyHandler source = sourceAccess.getCapability(Capabilities.Energy.ITEM);
            if (source == null) return 0;
            int maxRate = expectedItem instanceof PortableEnergyCellItem cell ? cell.maxTransfer() : MAX_TRANSFER;
            int remaining = (int) Math.min(maxRate, source.getAmountAsLong());
            if (remaining <= 0) return 0;

            int sentTotal = 0;
            var inventory = player.getInventory();
            var wrapper = VanillaContainerWrapper.of(inventory);
            int size = inventory.getContainerSize();
            for (int i = 0; i < size && remaining > 0; i++) {
                if (i == skipInventorySlot) continue;
                if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return sentTotal;
                ItemStack candidate = inventory.getItem(i);
                if (!isChargeableCandidate(candidate)) continue;
                EnergyHandler sink = ItemAccess.forHandlerIndexStrict(wrapper, i).getCapability(Capabilities.Energy.ITEM);
                if (sink == null || sink.getAmountAsLong() >= sink.getCapacityAsLong()) continue;
                int moved = transferExact(sourceAccess, expectedRes, liveSlotStack, expectedStack, expectedItem, requireAutoCharge, source, sink, remaining);
                if (moved > 0) {
                    expectedRes = debitedResource(expectedRes, expectedItem, moved);
                    remaining -= moved;
                    sentTotal += moved;
                }
            }

            if (remaining > 0) {
                for (CuriosSupport.CurioTarget target : CuriosSupport.energyTargets(player)) {
                    if (remaining <= 0) break;
                    if (sourceSlotKey.equals(target.slotKey())) continue;
                    if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return sentTotal;
                    if (!isChargeableCandidate(target.stack())) continue;
                    EnergyHandler sink = target.access().getCapability(Capabilities.Energy.ITEM);
                    if (sink == null || sink.getAmountAsLong() >= sink.getCapacityAsLong()) continue;
                    int moved = transferExact(sourceAccess, expectedRes, liveSlotStack, expectedStack, expectedItem, requireAutoCharge, source, sink, remaining);
                    if (moved > 0) {
                        expectedRes = debitedResource(expectedRes, expectedItem, moved);
                        remaining -= moved;
                        sentTotal += moved;
                    }
                }
            }
            return sentTotal;
        } finally {
            active.remove(sourceSlotKey);
        }
    }

    private static int chargeInventoryFromAccess(Inventory inventory, ItemAccess sourceAccess, @Nullable Supplier<ItemStack> liveSlotStack,
                                                 String sourceSlotKey, Item expectedItem, int skipSlot, boolean requireAutoCharge) {
        var active = ACTIVE_SLOTS.get();
        if (!active.add(sourceSlotKey)) return 0;
        try {
            ItemResource expectedRes = sourceAccess.getResource();
            var expectedStack = new AtomicReference<>(liveSlotStack != null ? liveSlotStack.get() : null);
            if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return 0;
            EnergyHandler source = sourceAccess.getCapability(Capabilities.Energy.ITEM);
            if (source == null) return 0;
            int maxRate = expectedItem instanceof PortableEnergyCellItem cell ? cell.maxTransfer() : MAX_TRANSFER;
            int remaining = (int) Math.min(maxRate, source.getAmountAsLong());
            if (remaining <= 0) return 0;

            int sentTotal = 0;
            var wrapper = VanillaContainerWrapper.of(inventory);
            int size = inventory.getContainerSize();
            for (int i = 0; i < size && remaining > 0; i++) {
                if (i == skipSlot) continue;
                if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStack.get(), expectedItem, requireAutoCharge)) return sentTotal;
                ItemStack candidate = inventory.getItem(i);
                if (!isChargeableCandidate(candidate)) continue;
                EnergyHandler sink = ItemAccess.forHandlerIndexStrict(wrapper, i).getCapability(Capabilities.Energy.ITEM);
                if (sink == null || sink.getAmountAsLong() >= sink.getCapacityAsLong()) continue;
                int moved = transferExact(sourceAccess, expectedRes, liveSlotStack, expectedStack, expectedItem, requireAutoCharge, source, sink, remaining);
                if (moved > 0) {
                    expectedRes = debitedResource(expectedRes, expectedItem, moved);
                    remaining -= moved;
                    sentTotal += moved;
                }
            }
            return sentTotal;
        } finally {
            active.remove(sourceSlotKey);
        }
    }

    /**
     * Mutates both {@code source} and {@code sink} in the EXACT SAME NeoForge {@link Transaction},
     * verifying both immutable {@link ItemResource} value equality and live slot {@link ItemStack}
     * reference identity before and after every step to stop both value-changing and identical-value swaps.
     */
    private static int transferExact(ItemAccess sourceAccess, ItemResource expectedRes,
                                     @Nullable Supplier<ItemStack> liveSlotStack, AtomicReference<ItemStack> expectedStackRef,
                                     Item expectedItem, boolean requireAutoCharge,
                                     EnergyHandler source, EnergyHandler sink, int maxBudget) {
        int available = (int) Math.min(maxBudget, source.getAmountAsLong());
        if (available <= 0) return 0;
        int simInserted;
        try (var sim = Transaction.openRoot()) {
            simInserted = sink.insert(available, sim);
        }
        if (simInserted <= 0) return 0;
        if (!isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStackRef.get(), expectedItem, requireAutoCharge)) return 0;

        int targetAmt = (int) Math.min(simInserted, source.getAmountAsLong());
        for (int attempt = 0; attempt < 2 && targetAmt > 0; attempt++) {
            int inserted = 0;
            boolean swappedInTx = false;
            try (var tx = Transaction.openRoot()) {
                int extracted = source.extract(targetAmt, tx);
                if (extracted <= 0) return 0;
                ItemStack inTxStack = liveSlotStack != null ? liveSlotStack.get() : null;
                if (liveSlotStack != null) {
                    // Runs in FIFO onRootCommit order AFTER source's commit (e.g. VanillaContainerWrapper)
                    // and BEFORE sink's onRootCommit, capturing the exact committed slot ItemStack reference!
                    new RootCommitJournal(() -> expectedStackRef.set(liveSlotStack.get())).updateSnapshots(tx);
                }
                inserted = sink.insert(extracted, tx);
                if (liveSlotStack != null && liveSlotStack.get() != inTxStack) {
                    swappedInTx = true;
                } else if (inserted == extracted) {
                    tx.commit();
                    return inserted;
                }
            }
            if (swappedInTx) return 0;
            if (liveSlotStack != null) {
                expectedStackRef.set(liveSlotStack.get());
            }
            if (inserted <= 0 || inserted >= targetAmt
                    || !isValidSource(sourceAccess, expectedRes, liveSlotStack, expectedStackRef.get(), expectedItem, requireAutoCharge)) {
                return 0;
            }
            targetAmt = inserted;
        }
        return 0;
    }

    private static ItemResource debitedResource(ItemResource before, Item expectedItem, int moved) {
        int cap = expectedItem instanceof PortableEnergyCellItem cell ? cell.capacity() : CAPACITY;
        int prev = Math.clamp(before.getOrDefault(PortableEnergyCellData.ENERGY.get(), 0), 0, cap);
        int next = Math.max(0, prev - moved);
        return next <= 0
                ? before.without(PortableEnergyCellData.ENERGY.get())
                : before.with(PortableEnergyCellData.ENERGY.get(), next);
    }

    private static boolean isValidSource(ItemAccess sourceAccess, ItemResource expectedRes,
                                         @Nullable Supplier<ItemStack> liveSlotStack, @Nullable ItemStack expectedStack,
                                         Item expectedItem, boolean requireAutoCharge) {
        if (liveSlotStack != null && liveSlotStack.get() != expectedStack) {
            return false;
        }
        ItemResource res = sourceAccess.getResource();
        if (res.isEmpty() || !res.equals(expectedRes) || res.getItem() != expectedItem || sourceAccess.getAmount() != 1) {
            return false;
        }
        return !requireAutoCharge || Boolean.TRUE.equals(res.get(PortableEnergyCellData.AUTO_CHARGE.get()));
    }

    private static boolean isChargeableCandidate(ItemStack candidate) {
        return !candidate.isEmpty()
                && !(candidate.getItem() instanceof PortableEnergyCellItem)
                && !(candidate.getItem() instanceof dev.latrox.rematter.energy.EnergyCubeItem);
    }

    private static int findInventorySlot(Inventory inventory, ItemStack target) {
        int size = inventory.getContainerSize();
        for (int i = 0; i < size; i++) {
            if (inventory.getItem(i) == target) return i;
        }
        return -1;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("tooltip.rematter.portable_energy_cell.energy", energy(stack), capacity())
                .withStyle(ChatFormatting.RED));
        boolean active = autoCharge(stack);
        tooltip.accept(Component.translatable(active
                        ? "tooltip.rematter.portable_energy_cell.auto_on"
                        : "tooltip.rematter.portable_energy_cell.auto_off")
                .withStyle(active ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        tooltip.accept(Component.translatable("tooltip.rematter.portable_energy_cell.toggle_hint")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
