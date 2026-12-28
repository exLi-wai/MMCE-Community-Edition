package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.api.controller.VerificationState;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.block.HatchBlock;
import com.lw.modularmachine.block.StatedMachineComponentBlock;
import com.lw.modularmachine.block.ae2.PatternMirrorBlock;
import com.lw.modularmachine.block.ae2.PatternProviderBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import com.lw.modularmachine.blockentity.ae2.PatternMirrorBlockEntity;
import com.lw.modularmachine.blockentity.ae2.PatternProviderBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.ParallelControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchBlockVariants;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.component.ResourceHatchHost;
import com.lw.modularmachine.machine.orientation.OrientationCompilation;
import com.lw.modularmachine.machine.orientation.PropertySpace;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.longs.Long2IntLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntMap;
import it.unimi.dsi.fastutil.longs.Long2IntMaps;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.objects.Object2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMaps;
import it.unimi.dsi.fastutil.objects.ObjectOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectSets;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.IntConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Immutable absolute layout. Production uses Builder; synchronous constructors
 * are convenience APIs.
 */
public final class CompiledStructure {

    public final MachineDefinition definition;
    public final BlockPos origin;
    public final MachineOrientation orientation;

    /** Compatibility view; never use this alone for a production ticket. */
    public final Direction facing;

    private final List<BlockPos> positions;
    private final IntList recipePartIndices;
    private final BitSet alternativeHatches;
    private final Set<BlockPos> recipePartPositions;
    private final Object2ObjectMap<Block, IntList> componentIndices;
    private final Object2ObjectMap<BlockPos, String> componentSelectors;
    private final Map<String, String> componentSelectorBindings;
    private final Long2IntMap sectionGroups;
    private final Set<BlockPos> contentPositions;
    private final int[][] groups;
    private final BlockPos energyInputPosition;
    private final BlockPos energyOutputPosition;
    private final int minX, minY, minZ, maxX, maxY, maxZ;
    private final boolean[] rotateProperties;
    private final Rotation inverseRotation;
    private final List<MachineDefinition.Rule> resolvedRules;
    private final StructureModifierTracker.Plan modifierPlan;
    private final BitSet workingSensitiveParts;

    public CompiledStructure(MachineDefinition definition, BlockPos origin, Direction facing) {
        this(definition, origin, MachineOrientation.of(facing, 0));
    }

    public CompiledStructure(MachineDefinition definition, BlockPos origin, MachineOrientation orientation) {
        this(prepareFully(definition, origin, orientation));
    }

    private CompiledStructure(Data data) {
        definition = data.definition;
        origin = data.origin;
        orientation = data.orientation;
        facing = orientation.front();
        positions = data.positions;
        recipePartIndices = data.recipePartIndices;
        alternativeHatches = data.alternativeHatches;
        var recipePositions = new ObjectOpenHashSet<BlockPos>(recipePartIndices.size());
        for (int index : recipePartIndices) {
            recipePositions.add(positions.get(index));
        }
        recipePartPositions = ObjectSets.unmodifiable(recipePositions);
        componentIndices = data.componentIndices;
        componentSelectors = data.componentSelectors;
        componentSelectorBindings = data.componentSelectorBindings;
        sectionGroups = data.sections;
        contentPositions = data.contents;
        groups = data.groups;
        energyInputPosition = data.input;
        energyOutputPosition = data.output;
        minX = data.minX;
        minY = data.minY;
        minZ = data.minZ;
        maxX = data.maxX;
        maxY = data.maxY;
        maxZ = data.maxZ;
        rotateProperties = data.rotateProperties;
        resolvedRules = data.rules;
        modifierPlan = data.modifiers;
        workingSensitiveParts = data.workingSensitiveParts;
        inverseRotation = definition.parts().stream().anyMatch(
                part -> part.propertiesSpace() == PropertySpace.LEGACY && part.rule().alternatives().stream()
                        .anyMatch(alternative -> !alternative.properties().isEmpty())) ? switch (facing) {
                            case NORTH -> Rotation.NONE;
                            case EAST -> Rotation.COUNTERCLOCKWISE_90;
                            case SOUTH -> Rotation.CLOCKWISE_180;
                            case WEST -> Rotation.CLOCKWISE_90;
                            default -> throw new IllegalArgumentException("Legacy definitions only support horizontal roll zero");
                        } : Rotation.NONE;
    }

    private static Data prepareFully(MachineDefinition definition, BlockPos origin, MachineOrientation orientation) {
        Builder builder = new Builder(definition, origin, orientation);
        while (!builder.complete()) {
            if (Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            builder.advance(4096);
        }

        return builder.data;
    }

    public static Builder prepare(MachineDefinition definition, BlockPos origin, MachineOrientation orientation) {
        return new Builder(definition, origin, orientation);
    }

    /**
     * Pure relocation of a shared origin template; no rule preparation or world
     * access.
     */
    CompiledStructure relocate(BlockPos target) {
        if (target.equals(origin)) {
            return this;
        }
        var shifted = new ArrayList<BlockPos>(positions.size());
        var sections = new Long2IntLinkedOpenHashMap();
        var contents = new ObjectOpenHashSet<BlockPos>();
        var selectors = new Object2ObjectLinkedOpenHashMap<BlockPos, String>();
        var indices = new ArrayList<IntList>();
        int lowX = Integer.MAX_VALUE, lowY = Integer.MAX_VALUE, lowZ = Integer.MAX_VALUE;
        int highX = Integer.MIN_VALUE, highY = Integer.MIN_VALUE, highZ = Integer.MIN_VALUE;
        BlockPos input = null, output = null;
        for (int index = 0; index < positions.size(); index++) {
            if ((index & 4095) == 0 && Thread.currentThread().isInterrupted()) {
                throw new CancellationException();
            }
            var local = positions.get(index).subtract(origin);
            var pos = new BlockPos(
                    Math.addExact(target.getX(), local.getX()),
                    Math.addExact(target.getY(), local.getY()),
                    Math.addExact(target.getZ(), local.getZ()));
            shifted.add(pos);
            long section = SectionPos.asLong(pos);
            int group = sections.getOrDefault(section, -1);
            if (group < 0) {
                group = indices.size();
                sections.put(section, group);
                indices.add(new IntArrayList());
            }
            indices.get(group).add(index);
            var part = definition.parts().get(index);
            if (!part.selector().isEmpty()) {
                selectors.put(pos, part.selector());
            }
            if (watchesContents(part) || modifierPlan.contentParts.contains(index)) {
                contents.add(pos);
            }
            if (part.rule().hatch() == HatchKind.ENERGY_INPUT) {
                input = pos;
            }
            if (part.rule().hatch() == HatchKind.ENERGY_OUTPUT) {
                output = pos;
            }
            lowX = Math.min(lowX, pos.getX());
            lowY = Math.min(lowY, pos.getY());
            lowZ = Math.min(lowZ, pos.getZ());
            highX = Math.max(highX, pos.getX());
            highY = Math.max(highY, pos.getY());
            highZ = Math.max(highZ, pos.getZ());
        }
        return new CompiledStructure(
                new Data(
                        definition,
                        target.immutable(),
                        orientation,
                        List.copyOf(shifted),
                        recipePartIndices,
                        alternativeHatches,
                        componentIndices,
                        Object2ObjectMaps.unmodifiable(selectors),
                        componentSelectorBindings,
                        Long2IntMaps.unmodifiable(sections),
                        ObjectSets.unmodifiable(contents),
                        indices.stream().map(IntList::toIntArray).toArray(int[][]::new),
                        input,
                        output,
                        rotateProperties,
                        resolvedRules,
                        modifierPlan,
                        workingSensitiveParts,
                        lowX,
                        lowY,
                        lowZ,
                        highX,
                        highY,
                        highZ));
    }

    BlockState snapshotState(int index, BlockState state) {
        return rotateProperties[index] ? state.rotate(inverseRotation) : state;
    }

    CheckResult matchSnapshot(int index, BlockState state, CheckResult details) {
        if (state == null) {
            return CheckResult.UNAVAILABLE;
        }
        return resolvedRules.get(index).matches(state) ? details : CheckResult.MISMATCH;
    }

    private record Data(
                        MachineDefinition definition,
                        BlockPos origin,
                        MachineOrientation orientation,
                        List<BlockPos> positions,
                        IntList recipePartIndices,
                        BitSet alternativeHatches,
                        Object2ObjectMap<Block, IntList> componentIndices,
                        Object2ObjectMap<BlockPos, String> componentSelectors,
                        Map<String, String> componentSelectorBindings,
                        Long2IntMap sections,
                        Set<BlockPos> contents,
                        int[][] groups,
                        BlockPos input,
                        BlockPos output,
                        boolean[] rotateProperties,
                        List<MachineDefinition.Rule> rules,
                        StructureModifierTracker.Plan modifiers,
                        BitSet workingSensitiveParts,
                        int minX,
                        int minY,
                        int minZ,
                        int maxX,
                        int maxY,
                        int maxZ) {}

    /**
     * Pure preparation, resumable before any subscriptions or production authority
     * are published.
     */
    public static final class Builder {

        private final MachineDefinition definition;
        private final BlockPos origin;
        private final MachineOrientation orientation;
        private final OrientationCompilation.RulePreparation rules;
        private final StructureModifierTracker.Builder modifiers;
        private final List<BlockPos> positions = new ArrayList<>();
        private final IntList recipePartIndices = new IntArrayList();
        private final BitSet alternativeHatches = new BitSet();
        private final Object2ObjectMap<Block, IntList> componentIndices = new Object2ObjectLinkedOpenHashMap<>();
        private final Object2ObjectMap<BlockPos, String> componentSelectors = new Object2ObjectLinkedOpenHashMap<>();
        private final Map<String, String> componentSelectorBindings = new LinkedHashMap<>();
        private final Long2IntMap sections = new Long2IntLinkedOpenHashMap();
        private final Set<BlockPos> contents = new ObjectOpenHashSet<>();
        private final List<IntList> groupIndices = new ArrayList<>();
        private final boolean[] rotateProperties;
        private final BitSet workingSensitiveParts = new BitSet();
        private int cursor;
        private int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        private int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        private BlockPos input, output;
        private Data data;
        private CompiledStructure result;

        private Builder(MachineDefinition definition, BlockPos origin, MachineOrientation orientation) {
            if (definition.hasDynamicPatterns()) {
                throw new IllegalArgumentException("Resolve dynamic structure lengths before compiling a layout");
            }
            this.definition = definition;
            this.origin = origin.immutable();
            this.orientation = orientation;
            rules = definition.orientationCompilation().prepareRules(orientation);
            modifiers = new StructureModifierTracker.Builder(definition, orientation);
            rotateProperties = new boolean[definition.parts().size()];
        }

        private void indexBlocks(MachineDefinition.Rule rule) {
            for (var alternative : rule.alternatives()) {
                var indices = componentIndices.computeIfAbsent(alternative.block(), ignored -> new IntArrayList());
                if (indices.isEmpty() || indices.getInt(indices.size() - 1) != cursor) {
                    indices.add(cursor);
                }
            }
        }

        public boolean complete() {
            return data != null;
        }

        public int preparedPositions() {
            return cursor;
        }

        public CompiledStructure result() {
            if (!complete()) {
                throw new IllegalStateException("Layout is still preparing");
            }
            if (result == null) {
                result = new CompiledStructure(data);
            }
            return result;
        }

        public int advance(int budget) {
            if (budget < 0) {
                throw new IllegalArgumentException("Negative preparation budget");
            }
            if (complete() || budget == 0) {
                return 0;
            }
            int used = rules.advance(budget);
            used += modifiers.advance(budget - used);
            while (used < budget && cursor < definition.parts().size()) {
                var part = definition.parts().get(cursor);
                boolean recipeCandidate = part.recipeCandidate();
                if (recipeCandidate && (part.rule().hatch() == null || !HatchBlockVariants.forKind(part.rule().hatch()).additional().isEmpty())) {
                    alternativeHatches.set(cursor);
                }
                indexBlocks(rules.result().get(cursor));
                var plan = modifiers.result();
                for (int conditionIndex : plan.replacements.getOrDefault(cursor, IntLists.emptyList())) {
                    var condition = plan.conditions.get(conditionIndex);
                    recipeCandidate |= condition.declaration().recipeCandidate();
                    indexBlocks(condition.rule());
                }
                if (recipeCandidate) {
                    recipePartIndices.add(cursor);
                }
                if (watchesWorkingState(rules.result().get(cursor), part.scriptCondition()) || modifiers.result().workingSensitiveParts.contains(cursor)) {
                    workingSensitiveParts.set(cursor);
                }
                BlockPos offset = orientation.toWorldOffset(part.offset());
                BlockPos position = new BlockPos(
                        Math.addExact(origin.getX(), offset.getX()),
                        Math.addExact(origin.getY(), offset.getY()),
                        Math.addExact(origin.getZ(), offset.getZ()));
                positions.add(position);
                if (!part.selector().isEmpty()) {
                    componentSelectors.put(position, part.selector());
                    if (part.rule().hatch() == null) {
                        componentSelectorBindings.put(part.id(), part.selector());
                    }
                }
                long section = SectionPos.asLong(position);
                int group = sections.getOrDefault(section, -1);
                if (group < 0) {
                    group = groupIndices.size();
                    sections.put(section, group);
                    groupIndices.add(new IntArrayList());
                }
                groupIndices.get(group).add(cursor);
                if (watchesContents(part) || modifiers.result().contentParts.contains(cursor)) {
                    contents.add(position);
                }
                if (part.rule().hatch() == HatchKind.ENERGY_INPUT) {
                    input = position;
                }
                if (part.rule().hatch() == HatchKind.ENERGY_OUTPUT) {
                    output = position;
                }
                rotateProperties[cursor] = part.propertiesSpace() == PropertySpace.LEGACY && orientation != MachineOrientation.IDENTITY && part.rule().alternatives().stream().anyMatch(alt -> !alt.properties().isEmpty());
                minX = Math.min(minX, position.getX());
                minY = Math.min(minY, position.getY());
                minZ = Math.min(minZ, position.getZ());
                maxX = Math.max(maxX, position.getX());
                maxY = Math.max(maxY, position.getY());
                maxZ = Math.max(maxZ, position.getZ());
                cursor++;
                used++;
            }
            if (rules.complete() && modifiers.complete() && cursor == definition.parts().size()) {
                // Bounded final freezing: at most 4096 entries, no world reads or external
                // callbacks.
                int[][] groups = groupIndices.stream().map(IntList::toIntArray).toArray(int[][]::new);
                componentIndices.replaceAll((block, indices) -> new IntImmutableList(indices));
                data = new Data(
                        definition,
                        origin,
                        orientation,
                        List.copyOf(positions),
                        new IntImmutableList(recipePartIndices),
                        alternativeHatches,
                        Object2ObjectMaps.unmodifiable(new Object2ObjectLinkedOpenHashMap<>(componentIndices)),
                        Object2ObjectMaps.unmodifiable(new Object2ObjectLinkedOpenHashMap<>(componentSelectors)),
                        Map.copyOf(componentSelectorBindings),
                        Long2IntMaps.unmodifiable(new Long2IntLinkedOpenHashMap(sections)),
                        ObjectSets.unmodifiable(new ObjectOpenHashSet<>(contents)),
                        groups,
                        input,
                        output,
                        rotateProperties,
                        rules.result(),
                        modifiers.result(),
                        workingSensitiveParts,
                        minX,
                        minY,
                        minZ,
                        maxX,
                        maxY,
                        maxZ);
            }
            return used;
        }
    }

    /**
     * Kept for old callers; this method still represents horizontal roll-zero
     * rotation only.
     */
    public static BlockPos rotate(BlockPos position, Direction facing) {
        if (facing.getAxis() == Direction.Axis.Y) {
            throw new IllegalArgumentException("Only horizontal controllers are supported");
        }
        return MachineOrientation.of(facing, 0).toWorldOffset(position);
    }

    public CheckResult checkBase(ServerLevel level, int index) {
        BlockPos pos = positions.get(index);
        return checkPart(
                level,
                pos,
                definition.parts().get(index),
                resolvedRules.get(index),
                rotateProperties[index] ? inverseRotation : Rotation.NONE);
    }

    /** Shared main-thread predicate for fixed layouts and dynamic length probes. */
    static CheckResult checkPart(ServerLevel level, BlockPos pos, MachineDefinition.Part part, MachineDefinition.Rule rule, Rotation inverse) {
        if (level.isOutsideBuildHeight(pos) || !level.hasChunkAt(pos)) {
            return CheckResult.UNAVAILABLE;
        }
        var state = level.getBlockState(pos);
        if (inverse != Rotation.NONE) {
            state = state.rotate(inverse);
        }
        if (!rule.matches(state)) {
            return CheckResult.MISMATCH;
        }
        if (part.scriptCondition() != null && !part.scriptCondition().matches(level, pos, level.getBlockState(pos))) {
            return CheckResult.MISMATCH;
        }
        return checkDetails(state, part, () -> level.getBlockEntity(pos));
    }

    static CheckResult checkDetails(BlockState state, MachineDefinition.Part part, Supplier<BlockEntity> entityAt) {
        // These are the same entity/schema fences for base and replacement matches.
        // Discovery and business behavior remain with each component's owner.
        if (state.getBlock() instanceof HatchBlock block) {
            if (!(entityAt.get() instanceof ResourceHatchHost hatch)) {
                return CheckResult.UNAVAILABLE;
            }
            if (!supportedChannels(block, hatch)) {
                return CheckResult.UNSUPPORTED;
            }
            return part.field() == null || part.field().matches(hatch, part.rule().hatch()) ? CheckResult.MATCH : CheckResult.MISMATCH;
        }
        return switch (state.getBlock()) {
            case ParallelControllerBlock ignored -> schema(entityAt.get(), ParallelControllerBlockEntity.class, ParallelControllerBlockEntity::schemaSupported);
            case PatternProviderBlock ignored -> schema(entityAt.get(), PatternProviderBlockEntity.class, PatternProviderBlockEntity::schemaSupported);
            case PatternMirrorBlock ignored -> schema(entityAt.get(), PatternMirrorBlockEntity.class, PatternMirrorBlockEntity::schemaSupported);
            default -> CheckResult.MATCH;
        };
    }

    private static boolean supportedChannels(HatchBlock block, ResourceHatchHost host) {
        var definition = block.hatchDefinition();
        if (definition.hasSingleChannel()) {
            return host.resources().kind() == block.kind() && host.resources().schemaSupported();
        }
        var channels = host.hatchChannels();
        if (channels.size() != definition.channels().size()) {
            return false;
        }
        for (int index = 0; index < channels.size(); index++) {
            var actual = channels.get(index);
            var expected = definition.channels().get(index);
            if (actual.host() != host || !expected.id().equals(actual.id()) || !expected.spec().equals(actual.spec()) || !actual.resources().schemaSupported()) {
                return false;
            }
        }

        return true;
    }

    private static <T> CheckResult schema(BlockEntity entity, Class<T> type, Predicate<T> supported) {
        if (!type.isInstance(entity)) {
            return CheckResult.UNAVAILABLE;
        }
        return supported.test(type.cast(entity)) ? CheckResult.MATCH : CheckResult.UNSUPPORTED;
    }

    CheckResult checkReplacement(ServerLevel level, int index) {
        var pos = position(index);
        return checkDetails(level.getBlockState(pos), definition.parts().get(index), () -> level.getBlockEntity(pos));
    }

    /**
     * Independent single-position reference; production uses its published group
     * proof.
     */
    public CheckResult check(ServerLevel level, int index) {
        var base = checkBase(level, index);
        if (!modifierPlan.replacements.containsKey(index) || base == CheckResult.UNAVAILABLE || base == CheckResult.UNSUPPORTED) {
            return base;
        }
        var reference = modifierReference(level);
        if (reference.failure() == VerificationFailure.MISMATCH) {
            return CheckResult.MISMATCH;
        }
        if (reference.failure() == VerificationFailure.CHUNK_UNAVAILABLE) {
            return CheckResult.UNAVAILABLE;
        }
        if (reference.failure() != VerificationFailure.NONE) {
            throw new IllegalStateException("Structure modifier reference failed: " + reference.failure());
        }

        return base == CheckResult.MISMATCH && modifierPlan.allows(index, reference) ? checkReplacement(level, index) : base;
    }

    StructureModifierTracker.Plan modifierPlan() {
        return modifierPlan;
    }

    boolean watchesWorkingState(int part) {
        return workingSensitiveParts.get(part);
    }

    static boolean watchesWorkingState(MachineDefinition.Rule rule, StructureScriptChecks.Condition script) {
        return script != null && script.needsData() || rule != null && rule.alternatives().stream().anyMatch(
                alternative -> alternative.properties().containsKey(StatedMachineComponentBlock.WORKING_STATE));
    }

    static boolean watchesContents(MachineDefinition.Part part) {
        return part.field() != null || part.scriptCondition() != null && part.scriptCondition().needsData();
    }

    /**
     * Selection-only incremental scan; its result never authorizes a resource
     * commit.
     */
    public Discovery discover(long now) {
        return new Discovery(now);
    }

    public final class Discovery {

        private final StructureModifierTracker modifiers;
        private int index;
        private boolean failed;

        private Discovery(long now) {
            modifiers = new StructureModifierTracker(CompiledStructure.this, now);
        }

        public int advance(ServerLevel level, int budget, long now, int timeout) {
            int used = modifiers.advance(level, budget, now, timeout);
            if (modifiers.invalid()) {
                failed = true;
            }
            while (!failed && modifiers.canCommit() && used < budget && index < definition.parts().size()) {
                CheckResult result = checkBase(level, index);
                failed = result != CheckResult.MATCH && (result != CheckResult.MISMATCH || !modifiers.allows(index) || checkReplacement(level, index) != CheckResult.MATCH);
                index++;
                used++;
            }
            return used;
        }

        public boolean complete() {
            return failed || index == definition.parts().size();
        }

        public boolean matched() {
            return !failed && complete();
        }
    }

    public StructureModifierTracker.Reference modifierReference(ServerLevel level) {
        return modifierPlan.reference(level, this);
    }

    public FullScanReference.Result fullScan(ServerLevel level) {
        return fullScan(level, modifierReference(level));
    }

    public FullScanReference.Result fullScan(ServerLevel level, StructureModifierTracker.Reference reference) {
        if (!reference.belongsTo(modifierPlan)) {
            throw new IllegalArgumentException("Reference belongs to a different structure");
        }
        if (reference.failure() != VerificationFailure.NONE) {
            return new FullScanReference.Result(
                    VerificationState.INVALID,
                    reference.failure(),
                    reference.failedPart(),
                    reference.checks());
        }
        var result = FullScanReference.scan(definition.parts().size(), index -> {
            var base = checkBase(level, index);

            return base == CheckResult.MISMATCH && modifierPlan.allows(index, reference) ? checkReplacement(level, index) : base;
        });

        return new FullScanReference.Result(
                result.state(),
                result.failure(),
                result.failedIndex(),
                result.checks() + reference.checks());
    }

    public int[][] groups() {
        return Arrays.stream(groups).map(int[]::clone).toArray(int[][]::new);
    }

    public LongSet sections() {
        return sectionGroups.keySet();
    }

    public int groupFor(BlockPos pos) {
        return sectionGroups.getOrDefault(SectionPos.asLong(pos), -1);
    }

    public boolean contains(BlockPos pos) {
        return pos.getX() >= minX && pos.getX() <= maxX && pos.getY() >= minY && pos.getY() <= maxY && pos.getZ() >= minZ && pos.getZ() <= maxZ;
    }

    public BlockPos position(int index) {
        return positions.get(index);
    }

    /** Candidate resource hatches, once per position in definition order. */
    public List<Integer> recipePartIndices() {
        return recipePartIndices;
    }

    boolean hasAlternativeHatch(int index) {
        return alternativeHatches.get(index);
    }

    /**
     * A full world reference has no capture list. Detached checks visit only
     * captured indices.
     */
    void forEachAlternativeHatch(int[] checks, IntConsumer action) {
        if (alternativeHatches.isEmpty()) {
            return;
        }
        if (checks == null) {
            for (int i = alternativeHatches.nextSetBit(0); i >= 0; i = alternativeHatches.nextSetBit(i + 1)) {
                action.accept(i);
            }
            return;
        }
        for (int index : checks) {
            if (alternativeHatches.get(index)) {
                action.accept(index);
            }
        }
    }

    /** Exact routing metadata from this immutable, oriented layout. */
    public String componentSelector(BlockPos position) {
        return componentSelectors.getOrDefault(position, "");
    }

    public Map<String, String> componentSelectorBindings() {
        return componentSelectorBindings;
    }

    boolean hasRecipePartAt(BlockPos pos) {
        return recipePartPositions.contains(pos);
    }

    public int[] componentIndices(Predicate<Block> accepts) {
        var indices = new IntAVLTreeSet();
        componentIndices.forEach((block, candidates) -> {
            if (accepts.test(block)) {
                indices.addAll(candidates);
            }
        });
        return indices.toIntArray();
    }

    public List<Integer> componentIndices(Set<? extends Block> blocks) {
        if (blocks.size() == 1) {
            return componentIndices.getOrDefault(blocks.iterator().next(), IntLists.emptyList());
        }
        var indices = new IntAVLTreeSet();
        for (var block : blocks) {
            indices.addAll(componentIndices.getOrDefault(block, IntLists.emptyList()));
        }
        return new IntImmutableList(indices);
    }

    public BlockPos energyInputPosition() {
        return energyInputPosition;
    }

    public BlockPos energyOutputPosition() {
        return energyOutputPosition;
    }

    public boolean watchesContentsAt(BlockPos pos) {
        return contentPositions.contains(pos);
    }

    public boolean chunksAvailable(ServerLevel level) {
        for (long section : sectionGroups.keySet()) {
            if (!level.hasChunk(SectionPos.x(section), SectionPos.z(section))) {
                return false;
            }
        }
        return true;
    }
}
