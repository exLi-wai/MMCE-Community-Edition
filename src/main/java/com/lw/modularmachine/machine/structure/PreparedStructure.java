package com.lw.modularmachine.machine.structure;

import com.lw.modularmachine.block.ae2.PatternMirrorBlock;
import com.lw.modularmachine.block.ae2.PatternProviderBlock;
import com.lw.modularmachine.block.mmcece.UpgradeBusBlock;
import com.lw.modularmachine.block.mmcece.controller.ParallelControllerBlock;

/**
 * Pure metadata built alongside the layout; transferred to the main thread
 * once.
 */
final class PreparedStructure {

    final CompiledStructure pattern;
    final IncrementalVerifier verifier;
    final StructureModifierTracker modifiers;
    final int[] parallelParts, gatewayParts, upgradeParts;
    final StructureRoles roles;

    PreparedStructure(CompiledStructure pattern, long started) {
        this.pattern = pattern;
        verifier = new IncrementalVerifier(pattern.groups(), started);
        modifiers = new StructureModifierTracker(pattern, started);
        roles = new StructureRoles(pattern);
        gatewayParts = pattern
                .componentIndices(block -> block instanceof PatternProviderBlock || block instanceof PatternMirrorBlock);
        upgradeParts = pattern.componentIndices(UpgradeBusBlock.class::isInstance);
        parallelParts = pattern.componentIndices(ParallelControllerBlock.class::isInstance);
    }
}
