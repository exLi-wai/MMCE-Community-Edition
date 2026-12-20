package com.lw.modularmachine.machine.structure;

import java.util.function.Predicate;
import com.lw.modularmachine.api.controller.VerificationFailure;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.structure.definition.MachineDefinition;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;

/**
 * Immutable role changes from a detached match. Never retain chunks, entities
 * or inventories.
 */
public final class StructureRoles {
  private final CompiledStructure pattern;
  private final Map<Integer, MachineDefinition.Part> overrides;
  private final Map<Integer, Block> replacementBlocks;
  private final Map<BlockPos, String> selectors;
  private final Map<String, String> bindings;
  private final BlockPos energyInput, energyOutput;

  StructureRoles(CompiledStructure pattern) {
    this(pattern, Map.of(), Map.of());
  }

  private StructureRoles(CompiledStructure pattern, Map<Integer, MachineDefinition.Part> overrides, Map<Integer, Block> blocks) {
    this.pattern = pattern;
    this.overrides = Map.copyOf(overrides);
    replacementBlocks = blocks;
    var labels = new HashMap<BlockPos, String>();
    var routes = new HashMap<>(pattern.componentSelectorBindings());
    overrides.forEach((index, part) -> {
      labels.put(pattern.position(index), part.selector());
      if (part.rule().port() == null && !part.selector().isEmpty()) {
        routes.put(part.id(), part.selector());
      } else {
        routes.remove(part.id());
      }
    });
    selectors = Map.copyOf(labels);
    bindings = Map.copyOf(routes);
    energyInput = energyPort(PortKind.ENERGY_INPUT);
    energyOutput = energyPort(PortKind.ENERGY_OUTPUT);
  }

  /**
   * Every replacement member is captured in this round, including unchanged
   * sections.
   */
  StructureRoles resolve(StructureModifierTracker.Reference reference) {
    if (!reference.belongsTo(pattern.modifierPlan()) || reference.failure() != VerificationFailure.NONE) {
      throw new IllegalArgumentException("Invalid replacement proof");
    }
    if (reference.selected.equals(overrides) && matches(reference)) {
      return this;
    }
    return new StructureRoles(pattern, reference.selected, reference.blocks);
  }

  public MachineDefinition.Part part(int index) {
    return overrides.getOrDefault(index, pattern.definition.parts().get(index));
  }

  public boolean permits(int index, Block block) {
    return replacementBlocks.getOrDefault(index, block) == block;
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
    var block = replacementBlocks.get(index);
    return block == null || type.test(block);
  }

  boolean matches(StructureModifierTracker.Reference reference) {
    return replacementBlocks.equals(reference.blocks);
  }

  public String selector(BlockPos pos) {
    return selectors.getOrDefault(pos, pattern.componentSelector(pos));
  }

  public Map<String, String> bindings() {
    return bindings;
  }

  private BlockPos energyPort(PortKind kind) {
    if (pattern.definition.energyPerTick() == 0) {
      return null;
    }
    BlockPos result = null;
    for (int index : pattern.recipePartIndices()) {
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
