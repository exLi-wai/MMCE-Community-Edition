package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.ae2.PatternMirrorBlock;
import com.lw.modularmachine.block.ae2.PatternProviderBlock;
import com.lw.modularmachine.block.mmcece.SmartInterfaceBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import net.minecraft.core.BlockPos;

/**
 * Pure metadata built alongside the layout; transferred to the main thread
 * once.
 */
final class PreparedStructure {
  final CompiledStructure pattern;
  final IncrementalVerifier verifier;
  final StructureModifierTracker modifiers;
  final int[] interfaceParts, parallelParts, gatewayParts, upgradeParts;
  final StructureRoles roles;
  final Object2IntMap<BlockPos> interfaceIndices;

  PreparedStructure(CompiledStructure pattern, long started) {
    this.pattern = pattern;
    verifier = new IncrementalVerifier(pattern.groups(), started);
    modifiers = new StructureModifierTracker(pattern, started);
    roles = new StructureRoles(pattern);
    interfaceParts = pattern.componentIndices(SmartInterfaceBlock.class::isInstance);
    var indices = new Object2IntOpenHashMap<BlockPos>();
    for (int index : interfaceParts) {
      indices.put(pattern.position(index), index);
    }
    interfaceIndices = Object2IntMaps.unmodifiable(indices);
    gatewayParts = pattern.componentIndices(block -> block instanceof PatternProviderBlock || block instanceof PatternMirrorBlock);
    upgradeParts = pattern.componentIndices(UpgradeBusBlock.class::isInstance);
    parallelParts = pattern.componentIndices(ParallelControllerBlock.class::isInstance);
  }
}
