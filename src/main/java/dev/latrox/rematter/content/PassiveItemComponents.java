package dev.latrox.rematter.content;

import dev.latrox.rematter.chemistry.ChemistryRegistry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * Runtime ItemStack validation against the authoritative chemistry catalogue's passive metadata allowlist.
 * Effective prototype/patch enchantments (including {@code STORED_ENCHANTMENTS}), durability damage,
 * removed default components ({@code Optional.empty()} in the patch), unregistered types, and any
 * non-allowlisted component are strictly rejected.
 */
public final class PassiveItemComponents {
    private PassiveItemComponents() {}

    /** True when {@code stack} carries effective enchantments or stored enchantments (prototype or patch). */
    public static boolean hasEnchantmentState(ItemStack stack) {
        if (stack.isEmpty()) return false;
        if (stack.isEnchanted()) return true;
        var stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        return stored != null && !stored.isEmpty();
    }

    /** True when {@code stack} is non-empty, unenchanted, undamaged, and its patch contains only present allowlisted passive metadata. */
    public static boolean hasOnlyPassiveComponents(ItemStack stack, ChemistryRegistry registry) {
        if (stack.isEmpty() || registry == null) return false;
        if (hasEnchantmentState(stack) || stack.isDamaged()) return false;
        if (stack.isDamageableItem() && stack.getDamageValue() != 0) return false;
        var patch = stack.getComponentsPatch();
        if (patch.isEmpty()) return true;
        for (var entry : patch.entrySet()) {
            if (entry.getValue().isEmpty()) return false;
            if (!isAllowedType(entry.getKey(), registry)) return false;
        }
        return true;
    }

    /** True when {@code stack} is empty or carries only present allowlisted passive metadata. */
    public static boolean isEmptyOrPassive(ItemStack stack, ChemistryRegistry registry) {
        return stack.isEmpty() || hasOnlyPassiveComponents(stack, registry);
    }

    /** True when {@code type} is registered and present in {@code registry}'s passive metadata allowlist. */
    public static boolean isAllowedType(DataComponentType<?> type, ChemistryRegistry registry) {
        if (type == null || registry == null) return false;
        Identifier key = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type);
        return key != null && registry.allowsPassiveComponent(key.toString());
    }
}
