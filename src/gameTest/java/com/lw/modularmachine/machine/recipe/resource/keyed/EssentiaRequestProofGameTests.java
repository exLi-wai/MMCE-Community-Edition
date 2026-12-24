package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.blockentity.thaumaturge.PipeEssentiaHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.PublicationCost;
import com.lw.modularmachine.machine.recipe.search.RecipeSearchResource.ReplenishmentProof;
import com.lw.modularmachine.registry.MachineRegistries;
import com.lw.modularmachine.util.Mods;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("mmcece_i5_essentia_proof")
@PrefixGameTestTemplate(false)
public final class EssentiaRequestProofGameTests {

    private EssentiaRequestProofGameTests() {}

    @GameTest(template = "empty16")
    public static void connected_source_replacement_invalidates_publication_and_delivery_is_real_stock(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(3, 2, 3));
        var supplyPosition = position.relative(Direction.EAST);
        level.setBlockAndUpdate(position, MachineRegistries.ESSENTIA_INPUT.get().defaultBlockState());
        level.setBlockAndUpdate(supplyPosition, MachineRegistries.ESSENTIA_OUTPUT.get().defaultBlockState());
        var input = (PipeEssentiaHatch) level.getBlockEntity(position);
        var supply = (PipeEssentiaHatch) level.getBlockEntity(supplyPosition);
        var key = ResourceLocation.parse("thaumaturge:aer");
        supply.acquire(key, 8).resolve(true);
        helper.assertTrue(input.requestSupply(key, 8) == 8, "The adjacent real conduit did not expose supply");
        helper.assertTrue(input.request(key, 5, null) == 5, "Could not seed connected demand");
        var stale = new ReplenishmentProof();
        helper.assertTrue(input.outstandingRequest(key, stale) == 5, "Connected demand was not observed");
        helper.assertTrue(input.available(key) == 0, "A request was counted as local stock");

        level.setBlockAndUpdate(supplyPosition, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(supplyPosition, MachineRegistries.ESSENTIA_OUTPUT.get().defaultBlockState());
        var replacement = (PipeEssentiaHatch) level.getBlockEntity(supplyPosition);
        replacement.acquire(key, 8).resolve(true);
        long initialSpace = replacement.totalSpace();
        var rejected = stale.publishOne(key, 4, 4, new PublicationCost(2), () -> true, guard -> {
            throw new AssertionError("A replacement source must not publish the old request proof");
        });
        helper.assertTrue(rejected.status() == RecipeResourcePlanning.Status.REJECTED,
                "A different conduit with the same connected state revived the old proof");

        var fresh = new ReplenishmentProof();
        helper.assertTrue(input.outstandingRequest(key, fresh) == 5, "Replacement source could not be freshly observed");
        helper.assertTrue(input.request(key, 1, fresh) == 1, "Fresh publisher could not extend demand");
        fresh.invalidate();
        helper.assertTrue(input.outstandingRequest(key, null) == 6, "Ending observation cancelled issued hatch demand");
        helper.startSequence().thenWaitUntil(() -> {
            helper.assertTrue(input.available(key) == 6, "The request did not deliver exactly six real units");
            helper.assertTrue(replacement.totalSpace() == initialSpace + 6, "Delivery did not debit the replacement source exactly");
            helper.assertTrue(input.outstandingRequest(key, null) == 0, "Completed delivery retained demand");
        }).thenSucceed();
    }

    @GameTest(template = "empty16")
    public static void real_hatch_request_observers_are_key_scoped_and_unload_invalidated(GameTestHelper helper) {
        if (!Mods.THAUMATURGE.isLoaded()) {
            helper.succeed();
            return;
        }
        var level = helper.getLevel();
        var position = helper.absolutePos(new BlockPos(3, 2, 3));
        level.setBlockAndUpdate(position, MachineRegistries.ESSENTIA_INPUT.get().defaultBlockState());
        var hatch = (PipeEssentiaHatch) level.getBlockEntity(position);
        var key = ResourceLocation.parse("thaumaturge:aer");
        var unrelatedKey = ResourceLocation.parse("thaumaturge:ignis");
        helper.assertTrue(hatch.request(key, 5, null) == 5, "Could not seed the observed request");
        helper.assertTrue(hatch.request(unrelatedKey, 5, null) == 5, "Could not seed the unrelated request");

        var publisher = new ReplenishmentProof();
        var competitor = new ReplenishmentProof();
        var unrelated = new ReplenishmentProof();
        // No conduit is present, so the outstanding request is not currently
        // serviceable. The hatch still records the key, expiry, and connection
        // observations before returning zero.
        helper.assertTrue(hatch.outstandingRequest(key, publisher) == 0, "An unconnected hatch exposed a request");
        helper.assertTrue(hatch.outstandingRequest(key, competitor) == 0, "An unconnected hatch exposed a request");
        helper.assertTrue(hatch.outstandingRequest(unrelatedKey, unrelated) == 0, "An unconnected hatch exposed a request");
        helper.assertTrue(publisher.current() && competitor.current() && unrelated.current(), "Fresh hatch proofs were stale");

        helper.assertTrue(hatch.request(key, 1, publisher) == 1, "The real hatch refused a same-key request extension");
        helper.assertTrue(publisher.current(), "The publishing proof invalidated itself");
        helper.assertTrue(!competitor.current(), "A competing proof for the changed key remained current");
        helper.assertTrue(unrelated.current(), "A proof for an unrelated key was invalidated");

        hatch.onChunkUnloaded();
        helper.assertTrue(!publisher.current(), "Chunk unload retained the publisher proof");
        helper.assertTrue(!unrelated.current(), "Chunk unload retained an unrelated hatch proof");
        helper.succeed();
    }
}
