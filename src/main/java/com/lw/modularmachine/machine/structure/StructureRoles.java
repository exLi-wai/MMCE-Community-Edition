package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.machine.component.HatchChannelSpec;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.structure.definition.LogicalHatchIds;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import it.unimi.dsi.fastutil.ints.IntAVLTreeSet;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntImmutableList;
import it.unimi.dsi.fastutil.ints.IntList;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Immutable role changes from a detached match. Never retain chunks, entities
 * or inventories.
 */
public final class StructureRoles {

    private static final int PAGE_SIZE = 256;

    public record ChannelBinding(
                                 int partIndex,
                                 BlockPos position,
                                 String partId,
                                 String logicalId,
                                 String channelId,
                                 HatchKind kind,
                                 String selector) {}

    private record Match(Block block, MachineDefinition.Part part) {}

    private final CompiledStructure pattern;
    private final Match[][] pages;
    private final Map<BlockPos, String> selectors;
    private final Map<String, String> bindings;
    private final IntList energyParts;
    private final ChannelBinding energyInput, energyOutput;

    StructureRoles(CompiledStructure pattern) {
        this.pattern = pattern;
        pages = new Match[Math.ceilDiv(pattern.definition.parts().size(), PAGE_SIZE)][];
        selectors = Map.of();
        bindings = pattern.componentSelectorBindings();
        var energy = new IntArrayList();
        for (int index : pattern.recipePartIndices()) {
            if (hasEnergy(part(index))) {
                energy.add(index);
            }
        }
        energyParts = new IntImmutableList(energy);
        energyInput = fixedEnergyChannel(HatchKind.ENERGY_INPUT);
        energyOutput = fixedEnergyChannel(HatchKind.ENERGY_OUTPUT);
    }

    private StructureRoles(StructureRoles previous, Update update) {
        pattern = previous.pattern;
        pages = update.pages;
        selectors = update.selectors == null ? previous.selectors : Map.copyOf(update.selectors);
        bindings = update.bindings == null ? previous.bindings : Map.copyOf(update.bindings);
        energyParts = update.energy == null ? previous.energyParts : new IntImmutableList(update.energy);
        energyInput = update.energyChanged ? fixedEnergyChannel(HatchKind.ENERGY_INPUT) : previous.energyInput;
        energyOutput = update.energyChanged ? fixedEnergyChannel(HatchKind.ENERGY_OUTPUT) : previous.energyOutput;
    }

    /**
     * Replacements are captured as complete groups. Only a full reference (no check
     * list) needs to enumerate every other mixed position.
     */
    static StructureRoles resolve(CompiledStructure pattern, StructureRoles previous, int[] checks, IntFunction<BlockState> states, Map<Integer, Block> blocks, Map<Integer, MachineDefinition.Part> selected) {
        var base = previous == null ? new StructureRoles(pattern) : previous;
        if (base.pattern != pattern) {
            throw new IllegalArgumentException("Roles belong to a different layout");
        }
        var update = base.new Update();
        blocks.forEach((index, block) -> update.match(index, block, selected.get(index)));
        pattern.forEachAlternativeHatch(checks, index -> update.mixed(index, states));

        return update.pages == base.pages ? base : new StructureRoles(base, update);
    }

    /**
     * Copy the page table and each changed page once, never mutate the published
     * proof.
     */
    private final class Update {

        private Match[][] pages = StructureRoles.this.pages;
        private Map<BlockPos, String> selectors;
        private Map<String, String> bindings;
        private IntAVLTreeSet energy;
        private boolean energyChanged;

        void mixed(int index, IntFunction<BlockState> states) {
            if (pattern.modifierPlan().replacements.containsKey(index)) {
                return;
            }
            var state = states.apply(index);
            if (state != null && state.getBlock() != resolvedBlock(index)) {
                match(index, state.getBlock(), null);
            }
        }

        void match(int index, Block block, MachineDefinition.Part replacement) {
            var base = pattern.definition.parts().get(index);
            var next = replacement == null ? base : replacement;
            if (replacement == null && pattern.hasAlternativeHatch(index)) {
                next = base.resolveHatch(block);
            }
            var old = part(index);
            if (resolvedBlock(index) == block && old.equals(next)) {
                return;
            }
            put(index, new Match(block, next));
            updateSelectors(index, base, old, next);
            boolean from = hasEnergy(old);
            boolean to = hasEnergy(next);
            if (from || to) {
                energyChanged = true;
                // Direction changes affect fixed transfers, but keep the same recipe index.
                if (from != to) {
                    if (energy == null) {
                        energy = new IntAVLTreeSet(energyParts);
                    }
                    if (to) {
                        energy.add(index);
                    } else {
                        energy.remove(index);
                    }
                }
            }
        }

        private void put(int index, Match match) {
            if (pages == StructureRoles.this.pages) {
                pages = pages.clone();
            }
            int page = index / PAGE_SIZE;
            if (pages[page] == StructureRoles.this.pages[page]) {
                pages[page] = pages[page] == null ? new Match[PAGE_SIZE] : pages[page].clone();
            }
            pages[page][index % PAGE_SIZE] = match;
        }

        private void updateSelectors(int index, MachineDefinition.Part base, MachineDefinition.Part old, MachineDefinition.Part next) {
            if (!old.selector().equals(next.selector())) {
                if (selectors == null) {
                    selectors = new HashMap<>(StructureRoles.this.selectors);
                }
                if (base.selector().equals(next.selector())) {
                    selectors.remove(pattern.position(index));
                } else {
                    selectors.put(pattern.position(index), next.selector());
                }
            }
            String route = binding(next);
            if (!binding(old).equals(route)) {
                if (bindings == null) {
                    bindings = new HashMap<>(StructureRoles.this.bindings);
                }
                if (route.isEmpty()) {
                    bindings.remove(next.id());
                } else {
                    bindings.put(next.id(), route);
                }
            }
        }

        private static String binding(MachineDefinition.Part part) {
            return part.rule().hatch() == null && part.resolvedHatch() == null ? part.selector() : "";
        }
    }

    private Match match(int index) {
        var page = pages[index / PAGE_SIZE];
        return page == null ? null : page[index % PAGE_SIZE];
    }

    public MachineDefinition.Part part(int index) {
        var matched = match(index);
        return matched == null ? pattern.definition.parts().get(index) : matched.part();
    }

    /** Ordered physical positions, then declaration order within the matched block. */
    public Stream<ChannelBinding> channels() {
        return pattern.recipePartIndices().stream().flatMap(index -> channels(index).stream());
    }

    /** Derive immutable bindings from the same paged proof as part(), without rescanning unchanged positions. */
    public List<ChannelBinding> channels(int index) {
        var part = part(index);
        var definition = part.resolvedHatch();
        if (definition != null) {
            return definition.channels().stream().map(channel -> new ChannelBinding(
                    index,
                    pattern.position(index),
                    part.id(),
                    LogicalHatchIds.of(part.id(), definition, channel.id()),
                    channel.id(),
                    channel.spec().kind(),
                    part.selector())).toList();
        }
        if (part.rule().hatch() == null) {
            return List.of();
        }
        // Until a concrete block is captured, only the alias's default channel is known.
        return List.of(new ChannelBinding(
                index,
                pattern.position(index),
                part.id(),
                LogicalHatchIds.single(part.id()),
                HatchChannelSpec.SINGLE_CHANNEL_ID,
                part.rule().hatch(),
                part.selector()));
    }

    private Block resolvedBlock(int index) {
        var matched = match(index);
        return matched == null ? null : matched.block();
    }

    public boolean permits(int index, Block block) {
        var resolved = resolvedBlock(index);
        return resolved == null || resolved == block;
    }

    /**
     * One result per indexed position in declaration order. An inactive replacement
     * still costs one step. The cursor retains only the immutable layout and roles.
     */
    public Iterator<Optional<BlockPos>> indexedCandidates(Block block) {
        var indices = pattern.componentIndices(Set.of(block)).iterator();
        return new Iterator<>() {

            @Override
            public boolean hasNext() {
                return indices.hasNext();
            }

            @Override
            public Optional<BlockPos> next() {
                int index = indices.next();
                return permits(index, block) ? Optional.of(pattern.position(index)) : Optional.empty();
            }
        };
    }

    public boolean permits(int index, Predicate<Block> type) {
        var block = resolvedBlock(index);
        return block == null || type.test(block);
    }

    boolean matches(StructureModifierTracker.Reference reference) {
        return reference.roles != null && reference.roles.pattern == pattern && Arrays.deepEquals(pages, reference.roles.pages);
    }

    public String selector(BlockPos pos) {
        return selectors.getOrDefault(pos, pattern.componentSelector(pos));
    }

    public Map<String, String> bindings() {
        return bindings;
    }

    /**
     * Matched FE hatches in declaration order, including multi-hatch recipe machines.
     */
    public List<Integer> energyPartIndices() {
        return energyParts;
    }

    private static boolean hasEnergy(MachineDefinition.Part part) {
        if (part.resolvedHatch() != null) {
            return part.acceptsHatch(HatchKind.ENERGY_INPUT) || part.acceptsHatch(HatchKind.ENERGY_OUTPUT);
        }
        var kind = part.rule().hatch();

        return kind == HatchKind.ENERGY_INPUT || kind == HatchKind.ENERGY_OUTPUT;
    }

    /** Dynamic parts are appended after the fixed declaration. They may serve recipes but never a fixed transfer. */
    private ChannelBinding fixedEnergyChannel(HatchKind kind) {
        if (pattern.definition.energyPerTick() == 0) {
            return null;
        }
        int fixedParts = pattern.definition.sourceDefinition().parts().size();
        ChannelBinding result = null;
        for (int index : energyParts) {
            for (var channel : channels(index)) {
                if (channel.kind() != kind) {
                    continue;
                }
                if (result != null || index >= fixedParts) {
                    return null;
                }
                result = channel;
            }
        }
        return result;
    }

    public ChannelBinding energyInputChannel() {
        return energyInput;
    }

    public ChannelBinding energyOutputChannel() {
        return energyOutput;
    }

    public BlockPos energyInput() {
        return energyInput == null ? null : energyInput.position();
    }

    public BlockPos energyOutput() {
        return energyOutput == null ? null : energyOutput.position();
    }
}
