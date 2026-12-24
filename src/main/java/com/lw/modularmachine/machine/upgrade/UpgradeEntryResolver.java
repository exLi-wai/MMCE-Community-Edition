package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

/**
 * Resolves explicit per-stack data before fixed item definitions; unknown items
 * are ignored.
 */
public final class UpgradeEntryResolver {

    private static final String MARKER = "mmcece:factory_upgrade";
    public static final String TYPE_MARKER = "mmcece:upgrade_type";
    // A wrapped list records that the item already had an explicit empty
    // CUSTOM_DATA.
    private static final String TYPES_ON_EMPTY_DATA = "types_on_empty_custom_data";

    private UpgradeEntryResolver() {}

    static List<ResourceLocation> typeIdentifiers(CompoundTag tag) {
        if (tag.contains(TYPE_MARKER, Tag.TAG_STRING)) {
            var id = ResourceLocation.tryParse(tag.getString(TYPE_MARKER));
            return id == null ? List.of() : List.of(id);
        }
        ListTag values;
        if (tag.get(TYPE_MARKER) instanceof CompoundTag marker) {
            if (marker.size() != 1) {
                return List.of();
            }
            values = marker.getList(TYPES_ON_EMPTY_DATA, Tag.TAG_STRING);
        } else {
            values = tag.getList(TYPE_MARKER, Tag.TAG_STRING);
        }
        var ids = new LinkedHashSet<ResourceLocation>();
        for (var value : values) {
            var id = ResourceLocation.tryParse(value.getAsString());
            if (id == null || id.getPath().isEmpty() || id.toString().length() > 256 || !ids.add(id)) {
                return List.of();
            }
        }
        return List.copyOf(ids);
    }

    public static ItemStack withType(ItemStack source, ResourceLocation type) {
        var stack = source.copy();
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        var ids = typeIdentifiers(data);
        if (data.contains(TYPE_MARKER) && ids.isEmpty()) {
            throw new IllegalArgumentException("Invalid upgrade type list");
        }
        if (ids.contains(type) && data.contains(TYPE_MARKER, Tag.TAG_STRING)) {
            return stack;
        }
        var sorted = new TreeSet<>(ids);
        sorted.add(type);
        var values = new ListTag();
        sorted.forEach(id -> values.add(StringTag.valueOf(id.toString())));
        if (data.contains(TYPE_MARKER, Tag.TAG_COMPOUND) || data.isEmpty() && stack.has(DataComponents.CUSTOM_DATA)) {
            var marker = new CompoundTag();
            marker.put(TYPES_ON_EMPTY_DATA, values);
            data.put(TYPE_MARKER, marker);
        } else {
            data.put(TYPE_MARKER, values);
        }
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        return stack;
    }

    public static Optional<UpgradeEntry> resolve(ItemStack stack) {
        return resolveMatched(stack, UpgradeCatalogService.snapshot().match(stack).orElse(null));
    }

    /**
     * Resolve values after the caller has selected the immutable stack definition.
     */
    public static Optional<UpgradeEntry> resolveMatched(ItemStack stack, UpgradeDefinition selected) {
        if (selected != null && selected.dynamicEffect() != null) {
            return Optional.empty();
        }

        return resolveBaseMatched(stack, selected);
    }

    public static Optional<UpgradeEntry> resolveForBus(ItemStack stack, UpgradeDefinition selected, ResourceLocation machine, BlockPos position, int slot, long epoch) {
        return resolveForBus(stack, selected, machine, position, slot, epoch, new CompoundTag());
    }

    public static Optional<UpgradeEntry> resolveForBus(ItemStack stack, UpgradeDefinition selected, ResourceLocation machine, BlockPos position, int slot, long epoch, CompoundTag busData) {
        if (selected != null && !selected.compatibility().allows(machine)) {
            return Optional.empty();
        }
        var base = resolveBaseMatched(stack, selected);
        if (base.isEmpty() || selected == null || selected.dynamicEffect() == null) {
            return base;
        }

        var resolved = DynamicUpgradeHandlers
                .evaluate(selected, stack, machine, position, slot, epoch, base.orElseThrow(), busData);
        var declared = base.orElseThrow().recipeModifiers();
        if (!resolved.recipeModifiers().isEmpty() && !resolved.recipeModifiers().equals(declared)) {
            throw new IllegalArgumentException("Dynamic handlers cannot replace declared recipe modifiers");
        }

        var fixed = base.orElseThrow().fixedModifiers();
        if (!resolved.fixedModifiers().isEmpty() && !resolved.fixedModifiers().equals(fixed)) {
            throw new IllegalArgumentException("Dynamic handlers cannot replace declared keyed recipe modifiers");
        }
        return Optional.of(resolved.withRecipeModifiers(declared).withFixedModifiers(fixed));
    }

    private static Optional<UpgradeEntry> resolveBaseMatched(ItemStack stack, UpgradeDefinition selected) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        if (selected != null && !selected.item().equals(stack.getItem().builtInRegistryHolder().key().location())) {
            return Optional.empty();
        }
        var custom = stack.get(DataComponents.CUSTOM_DATA);
        if (custom == null || custom.contains(TYPE_MARKER) || !isMarked(stack)) {
            try {
                return selected == null ? Optional.empty() : Optional.of(selected.effect().multipliedBy(stack.getCount()));
            } catch (IllegalArgumentException | ArithmeticException invalid) {
                return Optional.empty();
            }
        }
        if (selected == null && UpgradeCatalogService.snapshot().byItem()
                .containsKey(stack.getItem().builtInRegistryHolder().key().location())) {
            return Optional.empty();
        }
        var id = stack.getItem().builtInRegistryHolder().key().location();
        try {
            var data = custom.copyTag();
            var entry = new UpgradeEntry(
                    id,
                    intValue(data, "parallel_add", 0),
                    intValue(data, "speed_numerator", 1),
                    intValue(data, "speed_denominator", 1),
                    intValue(data, "energy_numerator", 1),
                    intValue(data, "energy_denominator", 1),
                    intValue(data, "fluid_numerator", 1),
                    intValue(data, "fluid_denominator", 1),
                    selected == null ? List.of() : selected.effect().recipeModifiers(),
                    selected == null ? List.of() : selected.effect().fixedModifiers());

            return Optional.of(entry.multipliedBy(stack.getCount()));
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            return Optional.empty();
        }
    }

    public static boolean compatibleWith(ItemStack stack, ResourceLocation machine) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var snapshot = UpgradeCatalogService.snapshot();
        var selected = snapshot.matches(stack);
        if (!selected.isEmpty()) {
            return selected.stream().anyMatch(definition -> definition.compatibility().allows(machine));
        }
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return (data == null || !data.contains(TYPE_MARKER)) && !snapshot.byItem().containsKey(stack.getItem().builtInRegistryHolder().key().location());
    }

    public static Optional<UpgradeEntry> resolve(ItemStack stack, ResourceLocation machine) {
        if (stack == null || stack.isEmpty()) {
            return Optional.empty();
        }
        var snapshot = UpgradeCatalogService.snapshot();
        var selected = snapshot.match(stack).orElse(null);
        if (selected != null && !selected.compatibility().allows(machine) || selected == null && snapshot.byItem().containsKey(stack.getItem().builtInRegistryHolder().key().location())) {
            return Optional.empty();
        }

        return resolveMatched(stack, selected);
    }

    public static boolean isMarked(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        var custom = stack.get(DataComponents.CUSTOM_DATA);

        return custom != null && custom.copyTag().getBoolean(MARKER);
    }

    static boolean hasNumericOverride(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && !data.contains(TYPE_MARKER) && isMarked(stack);
    }

    public static boolean isUpgrade(ItemStack stack) {
        return stack != null && !stack.isEmpty() && (isMarked(stack) || !UpgradeCatalogService.snapshot().matches(stack).isEmpty());
    }

    private static int intValue(CompoundTag data, String key, int fallback) {
        if (!data.contains(key)) {
            return fallback;
        }
        if (!data.contains(key, Tag.TAG_INT)) {
            throw new IllegalArgumentException("Upgrade field must be an integer: " + key);
        }

        return data.getInt(key);
    }
}
