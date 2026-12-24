package com.lw.modularmachine.machine.upgrade;

import com.lw.modularmachine.api.upgrade.UpgradeRuntimeData;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeDefinition;
import com.lw.modularmachine.machine.upgrade.definition.UpgradeScriptType;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.server.ServerLifecycleHooks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** Atomic, immutable fixed-item upgrade catalog owned by the server. */
public final class UpgradeCatalogService {

    private record ItemIndex(List<UpgradeDefinition> fallback, Map<ItemResourceKey, List<UpgradeDefinition>> exact) {

        private ItemIndex {
            fallback = List.copyOf(fallback);
            exact.replaceAll((key, group) -> List.copyOf(group));
            exact = Map.copyOf(exact);
        }
    }

    public static final class Snapshot {

        private final long epoch;
        private final List<UpgradeDefinition> definitions;
        private final boolean tickCosts;
        private final boolean tickData;
        private final boolean finishData;
        private final Map<ResourceLocation, List<UpgradeDefinition>> byItem;
        private final Map<ResourceLocation, ItemIndex> indexes;
        private final Map<ResourceLocation, UpgradeScriptType> types;
        private final Set<ResourceLocation> supportedItems;

        private Snapshot(long epoch, List<UpgradeDefinition> definitions, Map<ResourceLocation, List<UpgradeDefinition>> byItem, Map<ResourceLocation, ItemIndex> indexes) {
            this(epoch, definitions, byItem, indexes, Map.of(), Set.of());
        }

        private Snapshot(long epoch, List<UpgradeDefinition> definitions, Map<ResourceLocation, List<UpgradeDefinition>> byItem, Map<ResourceLocation, ItemIndex> indexes, Map<ResourceLocation, UpgradeScriptType> types, Set<ResourceLocation> supportedItems) {
            this.epoch = epoch;
            this.definitions = List.copyOf(definitions);
            var effects = new ArrayList<>(definitions);
            types.values().forEach(type -> effects.add(type.template()));
            tickCosts = effects.stream().anyMatch(definition -> definition.tickCost().present());
            tickData = effects.stream().anyMatch(definition -> definition.tickDataHandler() != null);
            finishData = effects.stream().anyMatch(definition -> definition.finishDataHandler() != null);
            var groups = new LinkedHashMap<ResourceLocation, List<UpgradeDefinition>>();
            byItem.forEach((item, values) -> groups.put(item, List.copyOf(values)));
            this.byItem = Map.copyOf(groups);
            this.indexes = Map.copyOf(indexes);
            this.types = Map.copyOf(types);
            this.supportedItems = Set.copyOf(supportedItems);
        }

        public long epoch() {
            return epoch;
        }

        public List<UpgradeDefinition> definitions() {
            return definitions;
        }

        public boolean hasTickCosts() {
            return tickCosts;
        }

        public boolean hasTickData() {
            return tickData;
        }

        public boolean hasRuntimeUpgrades() {
            return tickCosts || tickData || finishData;
        }

        public boolean hasTickWork() {
            return tickCosts || tickData;
        }

        public boolean hasData(UpgradeRuntimeData.Phase phase) {
            return switch (phase) {
                case TICK -> tickData;
                case FINISHED -> finishData;
            };
        }

        public boolean hasWork(UpgradeRuntimeData.Phase phase) {
            return phase == UpgradeRuntimeData.Phase.TICK ? hasTickWork() : finishData;
        }

        public Map<ResourceLocation, List<UpgradeDefinition>> byItem() {
            return byItem;
        }

        public boolean matchesByItemOnly(ItemStack stack) {
            if (stack.isEmpty()) {
                return true;
            }
            var item = stack.getItem().builtInRegistryHolder().key().location();
            var index = indexes.get(item);
            return !supportedItems.contains(item) && (index == null || index.exact().isEmpty());
        }

        public Optional<UpgradeDefinition> match(ItemStack stack) {
            var selected = matches(stack);
            return selected.size() == 1 ? Optional.of(selected.getFirst()) : Optional.empty();
        }

        public List<UpgradeDefinition> matches(ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                return List.of();
            }
            var item = stack.getItem().builtInRegistryHolder().key().location();
            var index = indexes.get(item);
            var custom = stack.get(DataComponents.CUSTOM_DATA);
            if (!supportedItems.contains(item) || custom == null || !custom.contains(UpgradeEntryResolver.TYPE_MARKER)) {
                return fixedGroup(index, stack, null);
            }
            var tag = custom.copyTag();
            var explicit = UpgradeEntryResolver.typeIdentifiers(tag);
            if (explicit.isEmpty()) {
                return List.of();
            }
            var selected = new TreeMap<ResourceLocation, UpgradeDefinition>();
            if (!tag.contains(UpgradeEntryResolver.TYPE_MARKER, Tag.TAG_STRING)) {
                fixedGroup(index, stack, tag).forEach(definition -> selected.put(definition.effect().id(), definition));
            }
            for (var id : explicit) {
                var type = types.get(id);
                if (type == null) {
                    return List.of();
                }
                selected.computeIfAbsent(id, ignored -> type.template().forItem(item, null));
            }
            return List.copyOf(selected.values());
        }

        private static List<UpgradeDefinition> fixedGroup(ItemIndex index, ItemStack stack, CompoundTag appendedData) {
            if (index == null) {
                return List.of();
            }
            if (index.exact().isEmpty()) {
                return index.fallback();
            }
            if (appendedData != null) {
                boolean hadEmptyData = appendedData.contains(UpgradeEntryResolver.TYPE_MARKER, Tag.TAG_COMPOUND);
                appendedData.remove(UpgradeEntryResolver.TYPE_MARKER);
                stack = stack.copyWithCount(1);
                if (appendedData.isEmpty() && !hadEmptyData) {
                    stack.remove(DataComponents.CUSTOM_DATA);
                } else {
                    stack.set(DataComponents.CUSTOM_DATA, CustomData.of(appendedData));
                }
            }
            return index.exact().getOrDefault(ItemResourceKey.of(stack), index.fallback());
        }

        public Map<ResourceLocation, UpgradeScriptType> types() {
            return types;
        }

        public Set<ResourceLocation> supportedItems() {
            return supportedItems;
        }
    }

    private static volatile Snapshot current = new Snapshot(0, List.of(), Map.of(), Map.of());

    private UpgradeCatalogService() {}

    public static Snapshot snapshot() {
        return current;
    }

    static void invalidateDynamicEffects() {
        var previous = current;
        current = new Snapshot(
                Math.incrementExact(previous.epoch()),
                previous.definitions(),
                previous.byItem(),
                previous.indexes,
                previous.types,
                previous.supportedItems);
    }

    static boolean knownItem(ResourceLocation item) {
        return BuiltInRegistries.ITEM.containsKey(item) && BuiltInRegistries.ITEM.get(item) != Items.AIR;
    }

    public static void replaceDefinitions(Collection<UpgradeDefinition> definitions) {
        replaceDefinitions(definitions, Map.of(), Set.of());
    }

    public static void replaceDefinitions(Collection<UpgradeDefinition> definitions, Map<ResourceLocation, UpgradeScriptType> types, Set<ResourceLocation> supportedItems) {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server == null || !server.isSameThread()) {
            throw new IllegalStateException("Upgrade definitions require the server thread and registry lookup");
        }
        replaceDefinitions(definitions, server.registryAccess(), types, supportedItems);
    }

    static void replaceDefinitions(Collection<UpgradeDefinition> definitions, HolderLookup.Provider registries) {
        replaceDefinitions(definitions, registries, Map.of(), Set.of());
    }

    private static void replaceDefinitions(Collection<UpgradeDefinition> definitions, HolderLookup.Provider registries, Map<ResourceLocation, UpgradeScriptType> types, Set<ResourceLocation> supportedItems) {
        var server = ServerLifecycleHooks.getCurrentServer();
        if (server != null && !server.isSameThread()) {
            throw new IllegalStateException("Upgrade definitions published outside server thread");
        }
        var ordered = definitions.stream().sorted(Comparator.comparing(definition -> definition.effect().id())).toList();
        var grouped = new LinkedHashMap<ResourceLocation, List<UpgradeDefinition>>();
        var identifiers = new HashSet<ResourceLocation>();
        identifiers.addAll(types.keySet());
        for (var entry : types.entrySet()) {
            if (!entry.getKey().equals(entry.getValue().type().id())) {
                throw new IllegalArgumentException("Upgrade type identity disagrees with its catalog key");
            }
        }
        for (var item : supportedItems) {
            if (!knownItem(item)) {
                throw new IllegalArgumentException("Unknown supported upgrade item: " + item);
            }
        }
        for (var definition : ordered) {
            var type = types.get(definition.effect().id());
            if (!knownItem(definition.item()) || !identifiers.add(definition.effect().id()) && type == null || type != null && !definition.equals(type.template().forItem(definition.item(), definition.components()))) {
                throw new IllegalArgumentException("Unknown item or duplicate fixed upgrade ID: " + definition.item());
            }
            grouped.computeIfAbsent(definition.item(), ignored -> new ArrayList<>()).add(definition);
        }
        var effects = new ArrayList<>(ordered);
        types.values().forEach(type -> effects.add(type.template()));
        for (var definition : effects) {
            for (var incompatible : definition.restrictions().incompatible()) {
                if (!identifiers.contains(incompatible)) {
                    throw new IllegalArgumentException(
                            definition.effect().id() + ": Unknown incompatible upgrade " + incompatible);
                }
            }
        }
        var indexes = new LinkedHashMap<ResourceLocation, ItemIndex>();
        for (var group : grouped.entrySet()) {
            var fallback = new ArrayList<UpgradeDefinition>();
            var exact = new LinkedHashMap<ItemResourceKey, List<UpgradeDefinition>>();
            var seen = new IdentityHashMap<List<UpgradeDefinition>, Set<ResourceLocation>>();
            for (var definition : group.getValue()) {
                List<UpgradeDefinition> matches = fallback;
                if (definition.exactComponents()) {
                    try {
                        var key = definition.compileMatcher(registries);
                        matches = exact.computeIfAbsent(key, ignored -> new ArrayList<>());
                    } catch (RuntimeException invalid) {
                        throw new IllegalArgumentException(definition.effect().id() + ": Invalid exact upgrade matcher", invalid);
                    }
                }
                if (!seen.computeIfAbsent(matches, ignored -> new HashSet<>()).add(definition.effect().id())) {
                    throw new IllegalArgumentException("Duplicate upgrade binding: " + definition.effect().id());
                }
                matches.add(definition);
            }
            indexes.put(group.getKey(), new ItemIndex(fallback, exact));
        }
        current = new Snapshot(Math.incrementExact(current.epoch()), ordered, grouped, indexes, types, supportedItems);
    }

    @SubscribeEvent
    public static void stopped(ServerStoppedEvent event) {
        DynamicUpgradeHandlers.clearOnServerStop();
        UpgradeLifecyclePublisher.clearOnServerStop();
        UpgradeNotificationPublisher.clearOnServerStop();
        UpgradeRecipeCheckHandlers.clearOnServerStop();
        UpgradeItemDataHandlers.clearOnServerStop();
        UpgradeBusDataHandlers.clearOnServerStop();
        UpgradeRuntimeDataHandlers.clearOnServerStop();
        UpgradeScriptHandlers.clearOnServerStop();
        UpgradeDescriptionService.clear();
        UpgradeCallbackGuard.clear();
        current = new Snapshot(Math.incrementExact(current.epoch()), List.of(), Map.of(), Map.of());
    }
}
