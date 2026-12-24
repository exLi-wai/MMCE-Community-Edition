package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.blockentity.appliedthaumaturge.MeEssentiaHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import appeng.api.networking.GridHelper;

@GameTestHolder("mmcece_i5_essentia_proof")
@PrefixGameTestTemplate(false)
public final class MeEssentiaProofLifecycleGameTests {

    private MeEssentiaProofLifecycleGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void directStockProofsEndOnActualNodeCreationGridChangeAndClose(GameTestHelper helper) {
        if (Mods.AE2.isLoaded() && Mods.THAUMATURGE.isLoaded() && Mods.APPLIED_THAUMATURGE.isLoaded()) {
            Scenario.run(helper);
        } else {
            helper.succeed();
        }
    }

    private static final class Scenario {

        private Scenario() {}

        static void run(GameTestHelper helper) {
            var firstPosition = new BlockPos(3, 2, 3);
            var secondPosition = new BlockPos(8, 2, 3);
            helper.setBlock(firstPosition, MachineRegistries.ME_ESSENTIA_STOCK.get());
            helper.setBlock(secondPosition, MachineRegistries.ME_ESSENTIA_STOCK.get());
            var first = (MeEssentiaHatch) helper.getBlockEntity(firstPosition);
            var second = (MeEssentiaHatch) helper.getBlockEntity(secondPosition);
            var beforeCreate = watch(helper, first);
            helper.runAfterDelay(4, () -> {
                var firstNode = first.getGridNode(Direction.UP);
                var secondNode = second.getGridNode(Direction.UP);
                helper.assertTrue(firstNode != null && secondNode != null, "Actual ME hatch nodes did not initialize");
                helper.assertTrue(!beforeCreate.current(), "Creating a direct ME node retained an old input witness");
                var firstGrid = firstNode.getGrid();
                var secondGrid = secondNode.getGrid();
                helper.assertTrue(firstGrid != secondGrid, "Separated test hatches already shared a grid");
                var firstProof = watch(helper, first);
                var secondProof = watch(helper, second);
                var connection = GridHelper.createConnection(firstNode, secondNode);
                try {
                    helper.assertTrue(firstNode.getGrid() == secondNode.getGrid(), "Actual ME connection did not merge grids");
                    if (firstNode.getGrid() != firstGrid) {
                        helper.assertTrue(!firstProof.current(), "First direct stock witness survived its grid replacement");
                    }
                    if (secondNode.getGrid() != secondGrid) {
                        helper.assertTrue(!secondProof.current(), "Second direct stock witness survived its grid replacement");
                    }
                    var merged = firstNode.getGrid();
                    var firstSplit = watch(helper, first);
                    var secondSplit = watch(helper, second);
                    connection.destroy();
                    helper.assertTrue(firstNode.getGrid() != secondNode.getGrid(), "Destroying the ME connection did not split grids");
                    if (firstNode.getGrid() != merged) {
                        helper.assertTrue(!firstSplit.current(), "First direct stock witness survived the actual grid split");
                    }
                    if (secondNode.getGrid() != merged) {
                        helper.assertTrue(!secondSplit.current(), "Second direct stock witness survived the actual grid split");
                    }
                    helper.assertTrue(!firstProof.current() || !secondProof.current(),
                            "A grid round trip revived every original direct stock witness");
                    var closing = watch(helper, first);
                    first.onChunkUnloaded();
                    helper.assertTrue(!closing.current() && first.getGridNode(Direction.UP) == null,
                            "Closing the actual ME node retained a direct stock proof");
                    first.onLoad();
                    var reopening = watch(helper, first);
                    helper.runAfterDelay(4, () -> {
                        helper.assertTrue(first.getGridNode(Direction.UP) != null && first.getGridNode(Direction.UP) != firstNode,
                                "The ME hatch failed to recreate its node");
                        helper.assertTrue(!reopening.current(), "Recreating a node retained a precreation proof");
                        helper.assertTrue(!firstProof.current() || !secondProof.current(), "Reopening revived an obsolete grid proof");
                        helper.succeed();
                    });
                } finally {
                    if (firstNode.getConnections().contains(connection)) {
                        connection.destroy();
                    }
                }
            });
        }

        private static ReplenishmentProof watch(GameTestHelper helper, MeEssentiaHatch hatch) {
            var proof = new ReplenishmentProof();
            helper.assertTrue(!hatch.watchInput(proof), "Direct ME input falsely promised notification-only amount checking");
            helper.assertTrue(proof.current(), "New direct ME stock witness was already invalid");
            return proof;
        }
    }
}
