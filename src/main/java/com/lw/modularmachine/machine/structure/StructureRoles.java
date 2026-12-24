package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.machine.component.PortKind;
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

/**
 * Immutable role changes from a detached match. Never retain chunks, entities
 * or inventories.
 */
public final class StructureRoles {

    private static final int PAGE_SIZE = 256;

    private record Match(Block block, MachineDefinition.Part part) {}

    private final CompiledStructure pattern;
    private final Match[][] pages;
    private final Map<BlockPos, String> selectors;
    private final Map<String, String> bindings;
    private final IntList energyParts;
    private final BlockPos energyInput, energyOutput;

    StructureRoles(CompiledStructure pattern) {
        this.pattern = pattern;
        pages = new Match[Math.ceilDiv(pattern.definition.parts().size(), PAGE_SIZE)][];
        selectors = Map.of();
        bindings = pattern.componentSelectorBindings();
        var energy = new IntArrayList();
        for (int index : pattern.recipePartIndices()) {
            if (Update.isEnergy(part(index).rule().port())) {
                energy.add(index);
            }
        }
        energyParts = new IntImmutableList(energy);
        energyInput = energyPort(PortKind.ENERGY_INPUT);
        energyOutput = energyPort(PortKind.ENERGY_OUTPUT);
    }

    private StructureRoles(StructureRoles previous, Update update) {
        pattern = previous.pattern;
        pages = update.pages;
        selectors = update.selectors == null ? previous.selectors : Map.copyOf(update.selectors);
        bindings = update.bindings == null ? previous.bindings : Map.copyOf(update.bindings);
        energyParts = update.energy == null ? previous.energyParts : new IntImmutableList(update.energy);
        energyInput = update.energyChanged ? energyPort(PortKind.ENERGY_INPUT) : previous.energyInput;
        energyOutput = update.energyChanged ? energyPort(PortKind.ENERGY_OUTPUT) : previous.energyOutput;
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
        pattern.forEachAlternativePort(checks, index -> update.mixed(index, states));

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
            if (replacement == null && pattern.hasAlternativePort(index)) {
                next = base.resolvePort(block);
            }
            var old = part(index);
            if (resolvedBlock(index) == block && old.equals(next)) {
                return;
            }
            put(index, new Match(block, next));
            updateSelectors(index, base, old, next);
            var from = old.rule().port();
            var to = next.rule().port();
            if (from != to && (isEnergy(from) || isEnergy(to))) {
                energyChanged = true;
                // Direction changes affect fixed transfers, but keep the same recipe index.
                if (isEnergy(from) != isEnergy(to)) {
                    if (energy == null) {
                        energy = new IntAVLTreeSet(energyParts);
                    }
                    if (isEnergy(to)) {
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

        private static boolean isEnergy(PortKind kind) {
            return kind == PortKind.ENERGY_INPUT || kind == PortKind.ENERGY_OUTPUT;
        }

        private static String binding(MachineDefinition.Part part) {
            return part.rule().port() == null ? part.selector() : "";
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
     * Matched FE ports in declaration order, including multi-port recipe machines.
     */
    public List<Integer> energyPartIndices() {
        return energyParts;
    }

    private BlockPos energyPort(PortKind kind) {
        if (pattern.definition.energyPerTick() == 0) {
            return null;
        }
        BlockPos result = null;
        for (int index : energyParts) {
            if (part(index).rule().port() == kind) {
                if (result != null) {
                    return null;
                }
                result = pattern.position(index);
            }
        }
        return result;
    }

    public BlockPos energyInput() {
        return energyInput;
    }

    public BlockPos energyOutput() {
        return energyOutput;
    }
}
