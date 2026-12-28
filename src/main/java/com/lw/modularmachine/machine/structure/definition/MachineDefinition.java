package com.lw.modularmachine.machine.structure.definition;

import com.lw.modularmachine.api.component.ResourceSelectorBlock;
import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.machine.appearance.MachineComponentType;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchChannel;
import com.lw.modularmachine.machine.component.HatchDefinition;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadPreset;
import com.lw.modularmachine.machine.orientation.OrientationCompilation;
import com.lw.modularmachine.machine.orientation.OrientationPolicy;
import com.lw.modularmachine.machine.orientation.PropertySpace;
import com.lw.modularmachine.machine.orientation.StateOrientationAdapters;
import com.lw.modularmachine.machine.recipe.RecipeModifiers;
import com.lw.modularmachine.machine.recipe.routing.ResourceSelector;
import com.lw.modularmachine.machine.structure.StructureScriptChecks;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.AABB;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;

/**
 * Immutable machine declarations and resolved dynamic layouts. The declared
 * hasFactory flag affects startup registrations; reload does not revoke
 * registered identities or paid recipe runs.
 */
public record MachineDefinition(
                                ResourceLocation id,
                                String translationKey,
                                List<Part> parts,
                                long energyPerTick,
                                OrientationPolicy orientationPolicy,
                                OrientationCompilation orientationCompilation,
                                FactoryThreadPreset factoryPreset,
                                List<RecipeModifier> recipeModifiers,
                                List<StructureModifierDefinition> structureModifiers,
                                int internalParallelism,
                                int maxParallelism,
                                boolean requiresBlueprint,
                                boolean factoryOnly,
                                int color,
                                boolean hideComponentsWhenFormed,
                                AABB controllerBoundingBox,
                                List<DynamicPatternDefinition> dynamicPatterns,
                                Map<String, Integer> dynamicLengths,
                                MachineDefinition source,
                                Set<MachineComponentType> hiddenComponentTypes,
                                boolean hasFactory,
                                boolean parallelizable,
                                int maximumFactoryThreads,
                                String prefix,
                                RecipeFailureAction failureAction) {

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism, boolean requiresBlueprint, boolean factoryOnly, int color, boolean hideComponentsWhenFormed, AABB controllerBoundingBox, List<DynamicPatternDefinition> dynamicPatterns, Map<String, Integer> dynamicLengths, MachineDefinition source, Set<MachineComponentType> hiddenComponentTypes, boolean hasFactory, boolean parallelizable, int maximumFactoryThreads) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, requiresBlueprint, factoryOnly, color,
                hideComponentsWhenFormed, controllerBoundingBox, dynamicPatterns, dynamicLengths, source, hiddenComponentTypes,
                hasFactory, parallelizable, maximumFactoryThreads, "", null);
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism, boolean requiresBlueprint, boolean factoryOnly, int color, boolean hideComponentsWhenFormed, AABB controllerBoundingBox, List<DynamicPatternDefinition> dynamicPatterns, Map<String, Integer> dynamicLengths, MachineDefinition source, Set<MachineComponentType> hiddenComponentTypes, boolean hasFactory) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, requiresBlueprint, factoryOnly, color,
                hideComponentsWhenFormed, controllerBoundingBox, dynamicPatterns, dynamicLengths, source, hiddenComponentTypes,
                hasFactory, MachineConfig.machineParallelDefault(), MachineConfig.defaultFactoryMaxThreads());
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism, boolean requiresBlueprint, boolean factoryOnly, int color, boolean hideComponentsWhenFormed, AABB controllerBoundingBox, List<DynamicPatternDefinition> dynamicPatterns, Map<String, Integer> dynamicLengths, MachineDefinition source, Set<MachineComponentType> hiddenComponentTypes) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, requiresBlueprint, factoryOnly, color,
                hideComponentsWhenFormed, controllerBoundingBox, dynamicPatterns, dynamicLengths, source, hiddenComponentTypes,
                false);
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism, boolean requiresBlueprint, boolean factoryOnly, int color, boolean hideComponentsWhenFormed, AABB controllerBoundingBox, List<DynamicPatternDefinition> dynamicPatterns, Map<String, Integer> dynamicLengths, MachineDefinition source) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, requiresBlueprint, factoryOnly, color,
                hideComponentsWhenFormed, controllerBoundingBox, dynamicPatterns, dynamicLengths, source,
                EnumSet.allOf(MachineComponentType.class));
    }

    public boolean hidesComponent(MachineComponentType type) {
        return hideComponentsWhenFormed && type != null && hiddenComponentTypes.contains(type);
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism, boolean requiresBlueprint, boolean factoryOnly, int color, boolean hideComponentsWhenFormed, AABB controllerBoundingBox) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, requiresBlueprint, factoryOnly, color,
                hideComponentsWhenFormed, controllerBoundingBox, List.of(), Map.of(), null);
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers, int internalParallelism, int maxParallelism) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, internalParallelism, maxParallelism, false, false,
                MachineConfig.defaultCasingColor(), false, new AABB(0, 0, 0, 1, 1, 1));
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers, List<StructureModifierDefinition> structureModifiers) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, structureModifiers, 0, MachineConfig.defaultMaxMachineParallelism());
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset, List<RecipeModifier> recipeModifiers) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset,
                recipeModifiers, List.of());
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation,
                FactoryThreadPreset.defaults(), List.of());
    }

    public MachineDefinition(ResourceLocation id, String translationKey, List<Part> parts, long energyPerTick, OrientationPolicy orientationPolicy, OrientationCompilation orientationCompilation, FactoryThreadPreset factoryPreset) {
        this(id, translationKey, parts, energyPerTick, orientationPolicy, orientationCompilation, factoryPreset, List.of());
    }

    public static final int MAX_TRANSLATION_KEY_LENGTH = 512;

    public static String defaultTranslationKey(ResourceLocation id) {
        return requireTranslationKey(id, "machine." + id.getNamespace() + "." + id.getPath());
    }

    public static String requireTranslationKey(ResourceLocation id, String key) {
        if (key == null || key.length() > MAX_TRANSLATION_KEY_LENGTH) {
            String actual = key == null ? "null" : Integer.toString(key.length());
            throw new IllegalArgumentException(
                    id + ": $.translation_key: length " + actual + ", maximum " + MAX_TRANSLATION_KEY_LENGTH);
        }

        return key;
    }

    public MachineDefinition {
        requireTranslationKey(id, translationKey);
        if (prefix == null || prefix.length() > 512) {
            throw new IllegalArgumentException("Machine prefix exceeds 512 characters");
        }
        hiddenComponentTypes = Set.copyOf(hiddenComponentTypes);
        if ((color & ~0xFFFFFF) != 0) {
            throw new IllegalArgumentException("Machine color must be an RGB value");
        }
        Objects.requireNonNull(controllerBoundingBox, "controllerBoundingBox");
        if (!validBox(controllerBoundingBox)) {
            throw new IllegalArgumentException("Controller bounding box must be finite and inside one block");
        }
        if (internalParallelism < 0 || maxParallelism < 1 || internalParallelism > maxParallelism) {
            throw new IllegalArgumentException("Invalid internal or maximum machine parallelism");
        }
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(orientationPolicy, "orientationPolicy");
        Objects.requireNonNull(orientationCompilation, "orientationCompilation");
        Objects.requireNonNull(factoryPreset, "factoryPreset");
        if (maximumFactoryThreads < 0 || factoryPreset.threads().size() > maximumFactoryThreads) {
            throw new IllegalArgumentException("Factory thread preset exceeds the machine business thread limit");
        }
        recipeModifiers = List.copyOf(recipeModifiers);
        structureModifiers = List.copyOf(structureModifiers);
        dynamicPatterns = List.copyOf(dynamicPatterns);
        dynamicLengths = Map.copyOf(dynamicLengths);
        if (source != null && (source.source() != null || !dynamicPatterns.isEmpty())) {
            throw new IllegalArgumentException("Dynamic layout source must be an original declaration");
        }
        new RecipeModifiers(recipeModifiers);
        parts = List.copyOf(parts);
        for (var part : parts) {
            validateSelector(part);
        }
        var dynamicIds = new HashSet<String>();
        long maximumParts = parts.size();
        for (var pattern : dynamicPatterns) {
            if (!dynamicIds.add(pattern.id())) {
                throw new IllegalArgumentException("Duplicate dynamic pattern ID");
            }
            maximumParts += (long) pattern.start().size() + (long) pattern.maximum() * pattern.body().size() + pattern.end()
                    .size();
            for (var part : pattern.declarationParts()) {
                validateSelector(part);
            }
        }
        if (!dynamicPatterns.isEmpty() && maximumParts > DynamicPatternDefinition.MAX_EXPANDED_PARTS) {
            throw new IllegalArgumentException("Machine exceeds 4194304 expanded parts");
        }
        var modifierIds = new HashSet<String>();
        var structuralRules = new ArrayList<RecipeModifier>();
        for (var modifier : structureModifiers) {
            if (!modifierIds.add(modifier.id())) {
                throw new IllegalArgumentException("Duplicate structure modifier ID");
            }
            structuralRules.addAll(modifier.modifiers());
            for (int index = 0; index < modifier.partIndices().size(); index++) {
                int partIndex = modifier.partIndices().get(index);
                if (partIndex >= parts.size()) {
                    throw new IllegalArgumentException("Structure modifier refers to missing part");
                }
                var original = parts.get(partIndex);
                var condition = modifier.conditions().get(index);
                if (modifier.allowReplacement()) {
                    validateSelector(condition);
                }
                if (original.field() != null || condition.field() != null || original.offset().equals(BlockPos.ZERO) || !original.id().equals(condition.id()) || !original.offset().equals(condition.offset())) {
                    throw new IllegalArgumentException(
                            "Structure modifier cannot bypass a field, replace the origin or move its dependency");
                }
            }
        }
        LogicalHatchIds.validate(parts, structureModifiers, dynamicPatterns);
        new RecipeModifiers(structuralRules);
        if (parts.isEmpty() || energyPerTick < 0) {
            throw new IllegalArgumentException("Invalid fixed definition");
        }
    }

    private static void validateSelector(Part part) {
        var alternatives = part.rule().alternatives();
        if (!part.selector().isEmpty() && part.rule().hatch() == null && (alternatives.isEmpty() || alternatives.stream().anyMatch(
                alternative -> !(alternative.block() instanceof ResourceSelectorBlock) && !(alternative.block() instanceof HatchBlock)))) {
            throw new IllegalArgumentException("Selector requires a resource port, recipe hatch or pattern gateway");
        }
    }

    public boolean allows(MachineOrientation orientation) {
        return orientationCompilation.allows(orientation);
    }

    public int allowedOrientationMask() {
        return orientationCompilation.allowedMask();
    }

    public List<Rule> rulesFor(MachineOrientation orientation) {
        return orientationCompilation.rulesFor(orientation);
    }

    public MachineDefinition sourceDefinition() {
        return source == null ? this : source;
    }

    public boolean hasDynamicPatterns() {
        return !dynamicPatterns.isEmpty();
    }

    /** All declaration templates, without materializing their maximum length. */
    public List<Part> declarationParts() {
        var original = sourceDefinition();
        if (!original.hasDynamicPatterns()) {
            return original.parts();
        }
        var result = new ArrayList<>(original.parts());
        for (var pattern : original.dynamicPatterns()) {
            result.addAll(pattern.declarationParts());
        }
        return List.copyOf(result);
    }

    /**
     * -1 selects each minimum; other values are independently clamped per segment.
     */
    public Map<String, Integer> defaultDynamicLengths(int requestedSize) {
        if (requestedSize < -1) {
            throw new IllegalArgumentException("Dynamic size must be -1 or nonnegative");
        }
        var result = new LinkedHashMap<String, Integer>();
        for (var pattern : sourceDefinition().dynamicPatterns()) {
            result.put(
                    pattern.id(),
                    requestedSize == -1 ? pattern.minimum() : Math.clamp(requestedSize, pattern.minimum(), pattern.maximum()));
        }
        return Map.copyOf(result);
    }

    /** Pure expansion; this immutable layout is not a structure proof. */
    public MachineDefinition resolveDynamic(Map<String, Integer> lengths) {
        var original = sourceDefinition();
        if (original != this) {
            return original.resolveDynamic(lengths);
        }
        Objects.requireNonNull(lengths, "lengths");
        if (lengths.size() != dynamicPatterns.size()) {
            throw new IllegalArgumentException("Dynamic selection must specify every declared pattern");
        }
        if (dynamicPatterns.isEmpty()) {
            return this;
        }
        var resolved = new ArrayList<>(parts);
        var positions = new HashSet<BlockPos>();
        parts.forEach(part -> positions.add(part.offset()));
        for (var pattern : dynamicPatterns) {
            Integer size = lengths.get(pattern.id());
            if (size == null || size < pattern.minimum() || size > pattern.maximum()) {
                throw new IllegalArgumentException("Dynamic size outside declared range: " + pattern.id());
            }
            appendDynamic(resolved, positions, pattern, pattern.start(), "start", 0);
            for (int repetition = 0; repetition < size; repetition++) {
                if ((repetition & 4095) == 0 && Thread.currentThread().isInterrupted()) {
                    throw new CancellationException();
                }
                appendDynamic(resolved, positions, pattern, pattern.body(), "body", repetition);
            }
            appendDynamic(resolved, positions, pattern, pattern.end(), "end", size);
        }
        return new MachineDefinition(
                id,
                translationKey,
                resolved,
                energyPerTick,
                orientationPolicy,
                orientationCompilation.expanded(resolved),
                factoryPreset,
                recipeModifiers,
                structureModifiers,
                internalParallelism,
                maxParallelism,
                requiresBlueprint,
                factoryOnly,
                color,
                hideComponentsWhenFormed,
                controllerBoundingBox,
                List.of(),
                lengths,
                this,
                hiddenComponentTypes,
                hasFactory,
                parallelizable,
                maximumFactoryThreads,
                prefix,
                failureAction);
    }

    private static void appendDynamic(List<Part> target, Set<BlockPos> positions, DynamicPatternDefinition pattern, List<Part> template, String group, int repetition) {
        for (int index = 0; index < template.size(); index++) {
            var part = template.get(index);
            var offset = DynamicPatternDefinition
                    .translated(part.offset(), pattern.startOffset(), pattern.step(), repetition);
            String id = expandedPartId(pattern.id(), group, repetition, part.id());
            if (offset.equals(BlockPos.ZERO) || !positions.add(offset)) {
                throw new IllegalArgumentException("Dynamic layout overlaps a part/controller: " + id + " at " + offset);
            }
            target.add(
                    new Part(
                            id,
                            offset,
                            part.rule(),
                            part.field(),
                            part.propertiesSpace(),
                            part.selector(),
                            part.scriptCondition()));
        }
    }

    static String expandedPartId(String segment, String group, int repetition, String localId) {
        String prefix = "dynamic:" + segment + ":" + group + ":" + repetition + ":";
        if (prefix.length() + localId.length() > LogicalHatchIds.MAX_LENGTH) {
            localId = UUID.nameUUIDFromBytes(localId.getBytes(StandardCharsets.UTF_8)).toString();
        }
        return prefix + localId;
    }

    static boolean validBox(AABB box) {
        return Double.isFinite(box.minX) && Double.isFinite(box.minY) && Double.isFinite(box.minZ) && Double.isFinite(box.maxX) && Double.isFinite(box.maxY) && Double.isFinite(box.maxZ) && box.minX >= 0 && box.minY >= 0 && box.minZ >= 0 && box.maxX <= 1 && box.maxY <= 1 && box.maxZ <= 1 && box.minX <= box.maxX && box.minY <= box.maxY && box.minZ <= box.maxZ;
    }

    public record Part(
                       String id,
                       BlockPos offset,
                       Rule rule,
                       FieldCondition field,
                       PropertySpace propertiesSpace,
                       String selector,
                       StructureScriptChecks.Condition scriptCondition,
                       HatchDefinition resolvedHatch) {

        public Part(String id, BlockPos offset, Rule rule, FieldCondition field, PropertySpace propertiesSpace, String selector, StructureScriptChecks.Condition scriptCondition) {
            this(id, offset, rule, field, propertiesSpace, selector, scriptCondition, null);
        }

        public Part(String id, BlockPos offset, Rule rule, FieldCondition field, PropertySpace propertiesSpace) {
            this(id, offset, rule, field, propertiesSpace, "", null);
        }

        public Part {
            offset = offset.immutable();
            ResourceSelector.require(selector);
        }

        public boolean sameRole(Part other) {
            return Objects.equals(resolvedHatch, other.resolvedHatch) && (resolvedHatch != null || rule.hatch() == other.rule().hatch()) && selector.equals(other.selector);
        }

        public boolean recipeCandidate() {
            return rule.hatch() != null || rule.alternatives().stream().anyMatch(alt -> alt.block() instanceof HatchBlock);
        }

        public boolean acceptsHatch(HatchKind kind) {
            if (resolvedHatch != null) {
                return resolvedHatch.channels().stream().anyMatch(channel -> channel.spec().kind() == kind);
            }
            return rule.declaresHatch(kind);
        }

        /** Resolve only the matched candidate. Combined hatches have no single-kind compatibility view. */
        public Part resolveHatch(Block actual) {
            if (!(actual instanceof HatchBlock hatch)) {
                return this;
            }
            if (rule.hatch() != null) {
                if (!hatch.matchesAlias(rule.hatch())) {
                    return this;
                }
            } else if (rule.alternatives().stream().noneMatch(alt -> alt.block() == actual)) {
                return this;
            }
            var definition = hatch.hatchDefinition();
            var resolvedRule = definition.hasSingleChannel() ? new Rule(hatch.kind(), List.of()) : rule;

            return new Part(id, offset, resolvedRule, field, propertiesSpace, selector, scriptCondition, definition);
        }
    }

    public record Rule(HatchKind hatch, List<Alternative> alternatives, Set<HatchKind> mixedAliases, Set<ResourceLocation> literalIds) {

        public Rule(HatchKind hatch, List<Alternative> alternatives) {
            this(hatch, alternatives, Set.of(), Set.of());
        }

        public Rule {
            alternatives = List.copyOf(alternatives);
            mixedAliases = Set.copyOf(mixedAliases);
            literalIds = Set.copyOf(literalIds);
        }

        /** Aliases declare a single role. Only explicit block IDs declare every channel of their block. */
        boolean declaresHatch(HatchKind kind) {
            return hatch == kind || mixedAliases.contains(kind) || literalBlocks().anyMatch(block -> block instanceof HatchBlock port && port.hasChannel(kind));
        }

        boolean requiresHatch(HatchKind kind) {
            if (hatch != null) {
                return hatch == kind;
            }
            return !alternatives.isEmpty() && mixedAliases.stream().allMatch(alias -> alias == kind) && literalBlocks().allMatch(block -> block instanceof HatchBlock port && port.hasChannel(kind));
        }

        private Stream<Block> literalBlocks() {
            return alternatives.stream().filter(alt -> mixedAliases.isEmpty() || literalIds.contains(alt.snapshot().id())).map(Alternative::block);
        }

        /** Only candidates beyond the typed alias can contribute additional channels. */
        Stream<Block> candidateBlocks() {
            return hatch == null ? alternatives.stream().map(Alternative::block) : HatchBlockVariants.forKind(hatch).additional().values().stream();
        }

        public boolean matches(BlockState state) {
            if (hatch != null) {
                return state.getBlock() instanceof HatchBlock block && block.matchesAlias(hatch);
            }
            for (Alternative alternative : alternatives) {
                if (alternative.matches(state)) {
                    return true;
                }
            }
            return false;
        }
    }

    public record Alternative(
                              StateOrientationAdapters.BlockSnapshot snapshot,
                              Map<Property<?>, Comparable<?>> properties) {

        public Alternative {
            properties = Map.copyOf(properties);
        }

        public Block block() {
            return snapshot.block();
        }

        public boolean matches(BlockState state) {
            if (!state.is(block())) {
                return false;
            }
            for (var entry : properties.entrySet()) {
                if (!state.getValue(entry.getKey()).equals(entry.getValue())) {
                    return false;
                }
            }
            return true;
        }
    }

    public record FieldCondition(String name, long min, long max) {

        public boolean matches(ResourceHatchHost hatch, HatchKind kind) {
            long total = 0;
            for (var channel : hatch.hatchChannels()) {
                if (!channel.resources().schemaSupported()) {
                    return false;
                }
                if (kind != null && channel.kind() != kind) {
                    continue;
                }
                long amount = amount(channel);
                total = amount > Long.MAX_VALUE - total ? Long.MAX_VALUE : total + amount;
            }
            return total >= min && total <= max;
        }

        private long amount(HatchChannel hatch) {
            var resource = hatch.kind().resource();
            return switch (name) {
                case "energy_stored" -> resource == ResourceType.ENERGY ? hatch.resources().energy().committedAmount() : 0;
                case "fluid_amount" -> resource == ResourceType.FLUID ? hatch.resources().fluidTank().getFluidAmount() : 0;
                case "item_count" -> {
                    if (resource != ResourceType.ITEM) {
                        yield 0;
                    }
                    long count = 0;
                    for (int i = 0; i < hatch.resources().inventory().getSlots(); i++) {
                        count += hatch.resources().inventory().getStackInSlot(i).getCount();
                    }
                    yield count;
                }
                default -> throw new IllegalStateException("Uncompiled field");
            };
        }
    }
}
