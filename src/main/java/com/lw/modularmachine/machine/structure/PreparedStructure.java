package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import java.util.stream.IntStream;
import net.minecraft.core.BlockPos;

/**
 * Pure metadata built alongside the layout; transferred to the main thread
 * once.
 */
final class PreparedStructure {
  final CompiledStructure pattern;
  final IncrementalVerifier verifier;
  final StructureModifierTracker modifiers;
  final int[] interfaceParts, parallelParts;
  final Object2IntMap<BlockPos> interfaceIndices;

  PreparedStructure(CompiledStructure pattern, long started) {
    this.pattern = pattern;
    verifier = new IncrementalVerifier(pattern.groups(), started);
    modifiers = new StructureModifierTracker(pattern, started);
    interfaceParts = IntStream.range(0, pattern.definition.parts().size())
        .filter(index -> !pattern.definition.parts().get(index).interfaceType().isEmpty()).toArray();
    var indices = new Object2IntOpenHashMap<BlockPos>();
    for (int index : interfaceParts) {
      indices.put(pattern.position(index), index);
    }
    interfaceIndices = Object2IntMaps.unmodifiable(indices);
    parallelParts = IntStream.range(0, pattern.definition.parts().size())
        .filter(
            index -> pattern.definition.parts().get(index).rule().alternatives().stream()
                .anyMatch(alternative -> alternative.block() instanceof ParallelControllerBlock))
        .toArray();
  }
}
