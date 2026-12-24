package com.lw.modularmachine.machine.upgrade.definition;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeStartCost;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import com.mojang.serialization.JavaOps;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Fixed upgrade effect for one ordinary item; definitions never mutate stacks.
 */
public record UpgradeDefinition(
                                ResourceLocation item,
                                UpgradeEntry effect,
                                UpgradeCompatibility compatibility,
                                Map<String, Object> components,
                                ResourceLocation dynamicEffect,
                                ResourceLocation lifecycleHandler,
                                ResourceLocation recipeCheckHandler,
                                UpgradeStartCost startCost,
                                ResourceLocation startDataHandler,
                                ResourceLocation startBusDataHandler,
                                UpgradeRestrictions restrictions,
                                UpgradeStartCost tickCost,
                                ResourceLocation tickDataHandler,
                                ResourceLocation finishDataHandler,
                                ResourceLocation notificationHandler) {

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler, UpgradeStartCost startCost, ResourceLocation startDataHandler, ResourceLocation startBusDataHandler, UpgradeRestrictions restrictions, UpgradeStartCost tickCost, ResourceLocation tickDataHandler, ResourceLocation finishDataHandler) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, startCost,
                startDataHandler, startBusDataHandler, restrictions, tickCost, tickDataHandler, finishDataHandler, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler, UpgradeStartCost startCost, ResourceLocation startDataHandler, ResourceLocation startBusDataHandler, UpgradeRestrictions restrictions) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, startCost,
                startDataHandler, startBusDataHandler, restrictions, new UpgradeStartCost(0, 0), null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler, UpgradeStartCost startCost, ResourceLocation startDataHandler, ResourceLocation startBusDataHandler) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, startCost,
                startDataHandler, startBusDataHandler, UpgradeRestrictions.NONE);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect) {
        this(item, effect, UpgradeCompatibility.unrestricted(), null, null, null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility) {
        this(item, effect, compatibility, null, null, null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components) {
        this(item, effect, compatibility, components, null, null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect) {
        this(item, effect, compatibility, components, dynamicEffect, null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, null, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler, UpgradeStartCost startCost) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, startCost, null);
    }

    public UpgradeDefinition(ResourceLocation item, UpgradeEntry effect, UpgradeCompatibility compatibility, Map<String, Object> components, ResourceLocation dynamicEffect, ResourceLocation lifecycleHandler, ResourceLocation recipeCheckHandler, UpgradeStartCost startCost, ResourceLocation startDataHandler) {
        this(item, effect, compatibility, components, dynamicEffect, lifecycleHandler, recipeCheckHandler, startCost,
                startDataHandler, null);
    }

    public UpgradeDefinition {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(effect, "effect");
        Objects.requireNonNull(compatibility, "compatibility");
        Objects.requireNonNull(restrictions, "restrictions");
        if (restrictions.incompatible().contains(effect.id())) {
            throw new IllegalArgumentException("Upgrade cannot conflict with itself; use max_count");
        }
        if (startCost == null) {
            startCost = new UpgradeStartCost(0, 0);
        }
        if (tickCost == null) {
            tickCost = new UpgradeStartCost(0, 0);
        }
        if (tickDataHandler != null && tickDataHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Runtime upgrade data handler identifier is too long");
        }
        if (finishDataHandler != null && finishDataHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Completion upgrade data handler identifier is too long");
        }
        if (components != null) {
            components = freezeComponents(components);
        }
        if (effect.id().toString().length() > 256) {
            throw new IllegalArgumentException("Upgrade identifier exceeds menu payload limit");
        }
        if (dynamicEffect != null && dynamicEffect.toString().length() > 256) {
            throw new IllegalArgumentException("Dynamic upgrade handler identifier is too long");
        }
        if (lifecycleHandler != null && lifecycleHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Lifecycle upgrade handler identifier is too long");
        }
        if (notificationHandler != null && notificationHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Upgrade notification handler identifier is too long");
        }
        // Only parallel additions cannot be compensated by another slot.
        Math.addExact(1, effect.parallelAdd());
        if (recipeCheckHandler != null && recipeCheckHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Recipe check upgrade handler identifier is too long");
        }
        if (startDataHandler != null && startDataHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Upgrade data handler identifier is too long");
        }
        if (startBusDataHandler != null && startBusDataHandler.toString().length() > 256) {
            throw new IllegalArgumentException("Upgrade bus data handler identifier is too long");
        }
    }

    private static Map<String, Object> freezeComponents(Map<?, ?> source) {
        var copy = new LinkedHashMap<String, Object>();
        source.forEach((key, value) -> copy.put((String) key, freezeValue(value)));
        return Map.copyOf(copy);
    }

    private static Object freezeValue(Object value) {
        if (value instanceof Map<?, ?> map)
            return freezeComponents(map);
        if (value instanceof List<?> list)
            return list.stream().map(UpgradeDefinition::freezeValue).toList();
        if (value instanceof String || value instanceof Boolean || value instanceof Integer || value instanceof Double || value instanceof Long || value instanceof Short || value instanceof Byte || value instanceof Float)
            return value;
        throw new IllegalArgumentException("Unsupported item component value");
    }

    public boolean exactComponents() {
        return components != null;
    }

    public UpgradeDefinition forItem(ResourceLocation boundItem, Map<String, Object> boundComponents) {
        return new UpgradeDefinition(
                boundItem,
                effect,
                compatibility,
                boundComponents,
                dynamicEffect,
                lifecycleHandler,
                recipeCheckHandler,
                startCost,
                startDataHandler,
                startBusDataHandler,
                restrictions,
                tickCost,
                tickDataHandler,
                finishDataHandler,
                notificationHandler);
    }

    public ItemResourceKey compileMatcher(HolderLookup.Provider registries) {
        if (!exactComponents()) {
            throw new IllegalStateException("An item-wide upgrade has no exact component matcher");
        }
        var stack = Map.of("id", item.toString(), "components", components);
        var prototype = ItemStack.SINGLE_ITEM_CODEC.parse(registries.createSerializationContext(JavaOps.INSTANCE), stack)
                .getOrThrow(message -> new IllegalArgumentException(effect.id() + ": Invalid item components: " + message));

        return ItemResourceKey.of(prototype, registries);
    }
}
