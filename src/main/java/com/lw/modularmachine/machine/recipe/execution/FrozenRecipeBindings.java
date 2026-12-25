package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.machine.structure.CompiledStructure;
import com.lw.modularmachine.machine.structure.StructureRoles;
import com.lw.modularmachine.machine.structure.StructureRoles.ChannelBinding;
import com.lw.modularmachine.machine.structure.definition.LogicalHatchIds;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Frozen logical routing; never resolves a live inventory or changes a paid
 * run.
 */
final class FrozenRecipeBindings {

    private final Map<String, HatchKind> logicalHatches;
    private final Map<String, String> logicalSelectors;
    private final Map<String, String> componentSelectors;
    private final int inputGroup;
    private final Map<String, Integer> logicalInputGroups;
    private final Map<String, Integer> dynamicLengths;
    private final PatternRunSources.Binding patternSource;
    private final Set<HatchKind> patternInputs;
    private volatile VerifiedLayout verifiedLayout;

    // Retain only detached channel declarations. A live host can be replaced without changing its block.
    private record VerifiedLayout(WeakReference<StructureRoles> roles, List<List<ChannelBinding>> composites) {}

    FrozenRecipeBindings(CompoundTag source) {
        if (source.contains("component_selectors") && !source.contains("component_selectors", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid frozen component selector map");
        }
        var selectorTag = source.getCompound("component_selectors");
        var componentMap = new LinkedHashMap<String, String>();
        for (var id : selectorTag.getAllKeys()) {
            if (id.isBlank() || id.length() > 128 || !selectorTag.contains(id, Tag.TAG_STRING) || selectorTag.getString(id).isEmpty()) {
                throw new IllegalArgumentException("Invalid frozen component selector");
            }
            componentMap.put(id, ResourceSelector.require(selectorTag.getString(id)));
        }
        componentSelectors = Map.copyOf(componentMap);
        if (source.contains("dynamic_lengths") && !source.contains("dynamic_lengths", Tag.TAG_COMPOUND)) {
            throw new IllegalArgumentException("Invalid frozen dynamic lengths");
        }
        var frozenLengths = source.getCompound("dynamic_lengths");
        var lengths = new LinkedHashMap<String, Integer>();
        for (String id : frozenLengths.getAllKeys()) {
            if (id.isBlank() || id.length() > 128 || !frozenLengths.contains(id, Tag.TAG_INT) || frozenLengths.getInt(id) < 0) {
                throw new IllegalArgumentException("Invalid frozen dynamic segment length");
            }
            lengths.put(id, frozenLengths.getInt(id));
        }
        dynamicLengths = Map.copyOf(lengths);
        if (source.contains("input_group") && !source.contains("input_group", Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid frozen input group");
        }
        inputGroup = InputGroup.require(source.contains("input_group") ? source.getInt("input_group") : InputGroup.SHARED);
        var patternKinds = EnumSet.noneOf(HatchKind.class);
        if (source.contains("pattern_inputs")) {
            if (!source.contains("pattern_inputs", Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Invalid frozen pattern inputs");
            }
            var pattern = source.getCompound("pattern_inputs");
            patternSource = PatternRunSources.Binding.load(pattern);
            if (!(pattern.get("kinds") instanceof ListTag kinds) || kinds.isEmpty() || kinds.getElementType() != Tag.TAG_STRING || kinds.size() > 3) {
                throw new IllegalArgumentException("Invalid frozen pattern input roles");
            }
            for (var value : kinds) {
                var kind = HatchKind.valueOf(value.getAsString());
                if (kind != HatchKind.ITEM_INPUT && kind != HatchKind.FLUID_INPUT && kind != HatchKind.CHEMICAL_INPUT || !patternKinds.add(kind)) {
                    throw new IllegalArgumentException("Invalid or duplicate frozen pattern input role");
                }
            }
        } else {
            patternSource = null;
        }
        patternInputs = Set.copyOf(patternKinds);
        if (!(source.get("ports") instanceof ListTag hatches) || !hatches.isEmpty() && hatches.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid run port map");
        }
        var mapped = new LinkedHashMap<String, HatchKind>();
        var mappedSelectors = new LinkedHashMap<String, String>();
        var mappedGroups = new LinkedHashMap<String, Integer>();
        // External resources use their own typed witnesses. An explicit empty native
        // map is valid; validateResources still requires every declared native role.
        for (int i = 0; i < hatches.size(); i++) {
            var hatch = hatches.getCompound(i);
            String id = hatch.getString("id");
            if (!Set.of("id", "kind", "selector", "input_group").containsAll(hatch.getAllKeys()) || !hatch.contains("id", Tag.TAG_STRING) || !hatch.contains("kind", Tag.TAG_STRING) || hatch.contains("selector") && !hatch.contains("selector", Tag.TAG_STRING) || hatch.contains("input_group") && !hatch.contains("input_group", Tag.TAG_INT) || id.isBlank() || id.length() > 128 || mapped.put(id, HatchKind.valueOf(hatch.getString("kind"))) != null) {
                throw new IllegalArgumentException("Invalid or duplicate run port identity");
            }
            mappedSelectors.put(id, ResourceSelector.require(hatch.getString("selector")));
            int group = InputGroup.require(hatch.contains("input_group") ? hatch.getInt("input_group") : InputGroup.SHARED);
            var kind = mapped.get(id);
            if (group != InputGroup.SHARED && kind != HatchKind.ITEM_INPUT && kind != HatchKind.FLUID_INPUT && kind != HatchKind.CHEMICAL_INPUT) {
                throw new IllegalArgumentException("Non-groupable frozen port");
            }
            mappedGroups.put(id, group);
        }
        logicalHatches = Map.copyOf(mapped);
        logicalSelectors = Map.copyOf(mappedSelectors);
        logicalInputGroups = Map.copyOf(mappedGroups);
        if (inputGroup > 0 && !mappedGroups.containsValue(inputGroup)) {
            throw new IllegalArgumentException("Frozen input group has no mapped input");
        }
    }

    Map<String, HatchKind> logicalHatches() {
        return logicalHatches;
    }

    int inputGroup() {
        return inputGroup;
    }

    boolean matchesInputGroups(RecipeExecutionTicket ticket) {
        return ticket.inputGroupsMatch(logicalInputGroups);
    }

    void validateResources(CompoundTag declaration, RecipeSelectors selectors, ChemicalRecipeData chemicals) {
        var available = availableSelectors();
        if (declaration.contains("triggered_resources")) {
            for (var value : declaration.getList("triggered_resources", Tag.TAG_COMPOUND)) {
                var row = (CompoundTag) value;
                requireHatch(
                        available,
                        HatchKind.valueOf(
                                row.getString("resource").toUpperCase(Locale.ROOT) + "_" + row.getString("io")
                                        .toUpperCase(Locale.ROOT)),
                        row.getString("selector"));
            }
        }
        if (hasRequiredOutputs(declaration) && !available.containsKey(HatchKind.ITEM_OUTPUT)) {
            throw new IllegalArgumentException("Item requirements lack logical item ports");
        }
        chemicals.inputs().forEach(value -> requireHatch(available, HatchKind.CHEMICAL_INPUT, value.selector()));
        chemicals.perTick().forEach(value -> requireHatch(available, HatchKind.CHEMICAL_INPUT, value.selector()));
        chemicals.outputs().stream().filter(value -> !value.ignoreOutputCheck())
                .forEach(value -> requireHatch(available, HatchKind.CHEMICAL_OUTPUT, value.selector()));
        chemicals.perTickOutputs().forEach(value -> requireHatch(available, HatchKind.CHEMICAL_OUTPUT, value.selector()));
        requireFluidHatches(available, declaration, "fluid_inputs", HatchKind.FLUID_INPUT, selectors.fluidInput());
        requireFluidHatches(available, declaration, "fluid_outputs", HatchKind.FLUID_OUTPUT, selectors.fluidOutput());
        if (declaration.contains("fluid_per_tick")) {
            requireHatch(available, HatchKind.FLUID_INPUT, selectors.fluidPerTick());
        }
        requireFluidHatches(available, declaration, "fluid_per_tick_inputs", HatchKind.FLUID_INPUT, selectors.fluidPerTick());
        requireFluidHatches(available, declaration, "fluid_per_tick_outputs", HatchKind.FLUID_OUTPUT, "");
        if (declaration.getLong("energy_per_tick") > 0) {
            requireHatch(available, HatchKind.ENERGY_INPUT, selectors.energyInput());
        }
        if (declaration.getLong("energy_output_per_tick") > 0) {
            requireHatch(available, HatchKind.ENERGY_OUTPUT, selectors.energyOutput());
        }
    }

    private Map<HatchKind, Set<String>> availableSelectors() {
        var available = new EnumMap<HatchKind, Set<String>>(HatchKind.class);
        logicalHatches.forEach((id, kind) -> {
            // Item presence checks accept any group; routed requirements use only eligible
            // selectors.
            var selectors = available.computeIfAbsent(kind, ignored -> new HashSet<>());
            int group = logicalInputGroups.get(id);
            if (!kind.isInput() || group == InputGroup.SHARED || group == inputGroup) {
                selectors.add(logicalSelectors.get(id));
            }
        });
        for (var kind : patternInputs) {
            available.computeIfAbsent(kind, ignored -> new HashSet<>()).add(patternSource.selector());
        }
        return available;
    }

    private static boolean hasRequiredOutputs(CompoundTag declaration) {
        for (var value : declaration.getList("outputs", Tag.TAG_COMPOUND)) {
            if (!((CompoundTag) value).getBoolean("ignore_output_check")) {
                return true;
            }
        }
        return false;
    }

    private static void requireFluidHatches(Map<HatchKind, Set<String>> available, CompoundTag declaration, String field, HatchKind kind, String defaultSelector) {
        for (var value : declaration.getList(field, Tag.TAG_COMPOUND)) {
            var row = (CompoundTag) value;
            if (!row.getBoolean("ignore_output_check")) {
                requireHatch(available, kind, row.contains("selector") ? row.getString("selector") : defaultSelector);
            }
        }
    }

    private static void requireHatch(Map<HatchKind, Set<String>> available, HatchKind kind, String selector) {
        if (!available.getOrDefault(kind, Set.of()).contains(selector)) {
            throw new IllegalArgumentException("Frozen recipe lacks a matching " + kind.path() + " port");
        }
    }

    boolean matchesDefinition(MachineDefinition definition) {
        if (!dynamicLengths.equals(definition.dynamicLengths())) {
            return false;
        }
        int hatches = 0;
        // A definition without a match can prove only unambiguous declarations.
        var labels = new LinkedHashMap<String, String>();
        for (var part : definition.parts()) {
            var resolved = part.resolvedHatch();
            if (resolved == null && part.rule().alternatives().size() == 1 && part.rule().alternatives().getFirst().block() instanceof HatchBlock block) {
                resolved = block.hatchDefinition();
            }
            if (resolved != null) {
                for (var channel : resolved.channels()) {
                    String id = LogicalHatchIds.of(part.id(), resolved, channel.id());
                    if (!matchesChannel(id, channel.spec().kind(), part.selector())) {
                        return false;
                    }
                    hatches++;
                }
            } else if (part.rule().hatch() != null) {
                if (!matchesChannel(LogicalHatchIds.single(part.id()), part.rule().hatch(), part.selector())) {
                    return false;
                }
                hatches++;
            } else if (!part.selector().isEmpty()) {
                labels.put(part.id(), part.selector());
            }
        }
        return hatches == logicalHatches.size() && componentSelectors.equals(labels);
    }

    private boolean matchesChannel(String id, HatchKind kind, String selector) {
        return logicalHatches.get(id) == kind && selector.equals(logicalSelectors.get(id));
    }

    boolean matchesPattern(CompiledStructure pattern) {
        return matchesDefinition(pattern.definition);
    }

    /** Null denotes an incompatible layout. A single-hatch layout has no composite hosts to recheck. */
    @Nullable
    List<List<ChannelBinding>> compatibleComposites(CompiledStructure pattern, StructureRoles roles) {
        var previous = verifiedLayout;
        if (previous != null && previous.roles().get() == roles) {
            return previous.composites();
        }
        if (!dynamicLengths.equals(pattern.definition.dynamicLengths()) || !componentSelectors.equals(roles.bindings())) {
            return null;
        }
        int hatches = 0;
        var composites = new ArrayList<List<ChannelBinding>>();
        for (int index : pattern.recipePartIndices()) {
            var channels = roles.channels(index);
            for (var channel : channels) {
                if (!matchesChannel(channel.logicalId(), channel.kind(), channel.selector())) {
                    return null;
                }
                hatches++;
            }
            if (channels.size() > 1) {
                composites.add(channels);
            }
        }
        if (hatches != logicalHatches.size()) {
            return null;
        }
        var layout = new VerifiedLayout(new WeakReference<>(roles), List.copyOf(composites));
        verifiedLayout = layout;
        return layout.composites();
    }

    boolean matchesPatternSource(PatternRunSources.Binding binding) {
        return Objects.equals(patternSource, binding);
    }

    boolean sameLayout(FrozenRecipeBindings other) {
        return dynamicLengths.equals(other.dynamicLengths) && logicalHatches.equals(other.logicalHatches) && logicalSelectors.equals(other.logicalSelectors) && componentSelectors.equals(other.componentSelectors) && Objects.equals(patternSource, other.patternSource) && patternInputs.equals(other.patternInputs);
    }
}
