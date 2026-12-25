package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.execution.RecipeStartPlan;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.BitSet;
import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

@GameTestHolder("mmcece_i6_mirror_production")
@PrefixGameTestTemplate(false)
public final class RecipeSelectionProofGameTests {

    private RecipeSelectionProofGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void onlyItemEligibleCompetitorsWatchTheirTankSelectors(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        checkWaterDelivery(helper, ticket, Items.GOLD_INGOT, "", true);
        checkWaterDelivery(helper, ticket, Items.DIRT, "other", true);
        checkWaterDelivery(helper, ticket, Items.DIRT, "", false);
        helper.succeed();
    }

    private static void checkWaterDelivery(GameTestHelper helper, RecipeExecutionTicket ticket, Item required, String selector, boolean remainsCurrent) {
        var machine = ticket.owner().structureMachineId();
        var registries = helper.getLevel().registryAccess();
        var hatch = ticket.hatches().stream().filter(value -> value.kind() == HatchKind.FLUID_INPUT).findFirst().orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position());
        var first = ResourceLocation.parse("mmcece_test:water");
        var second = ResourceLocation.parse("mmcece_test:dirt");
        var selected = MachineRecipeCompiler.compile(
                MachineRecipeBuilder.create(second, machine, 5).itemInput(new ItemStack(Items.DIRT), 1)
                        .itemOutput(new ItemStack(Items.BRICK), 1).build(registries));
        setFluid(input.resources(), FluidStack.EMPTY);
        var higher = MachineRecipeCompiler.compile(
                MachineRecipeBuilder.create(first, machine, 5).priority(10).itemInput(new ItemStack(required), 1)
                        .fluidInput(new FluidStack(Fluids.WATER, 100), 1, selector).itemOutput(new ItemStack(Items.STONE), 1)
                        .build(registries));
        var catalog = RecipeCatalog.fromDefinitions(
                machine,
                List.of(higher.compile(first, registries), selected.compile(second, registries)),
                Map.of(first.toString(), higher, second.toString(), selected),
                () -> true,
                null,
                List.of());
        try (var search = RecipeSearch.begin(ticket.owner(), catalog, null).orElseThrow()) {
            var result = search.advance(65_536);
            var plan = result.plan().orElseThrow();
            helper.assertValueEqual(plan.recipe().id(), second.toString(), "Only the item recipe can initially start");
            setFluid(input.resources(), new FluidStack(Fluids.WATER, 100));
            helper.assertValueEqual(
                    plan.validateForStart(),
                    remainsCurrent,
                    "Water delivery with required item " + required + " and selector '" + selector + "'");
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void replenishmentChecksEarlierRanksAndTheBatchCeiling(GameTestHelper helper) {
        checkBatchCeiling(helper, false);
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void saturatedTagInputStillWatchesHigherRanks(GameTestHelper helper) {
        checkBatchCeiling(helper, true);
    }

    private static void checkBatchCeiling(GameTestHelper helper, boolean tagInput) {
        var fixture = RecipeResourceRegressionGameTests.build(helper, false);
        var hatch = fixture.hatches().stream().filter(value -> value.kind() == HatchKind.ITEM_INPUT).findFirst().orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position());
        var inventory = input.resources().inventory();
        inventory.setStackInSlot(0, new ItemStack(Items.IRON_INGOT, 4));
        inventory.setStackInSlot(1, new ItemStack(Items.COBBLESTONE, 1));
        var ticket = RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
        var machine = ticket.owner().structureMachineId();
        var registries = helper.getLevel().registryAccess();
        var first = ResourceLocation.parse("mmcece_test:higher_priority");
        var second = ResourceLocation.parse("mmcece_test:parallel_selection");
        var higher = MachineRecipeCompiler.compile(
                MachineRecipeBuilder.create(first, machine, 5).priority(10).itemInput(new ItemStack(Items.GOLD_INGOT), 2)
                        .itemOutput(new ItemStack(Items.STONE), 1).build(registries));
        var builder = MachineRecipeBuilder.create(second, machine, 5).parallelized(true);
        if (tagInput) {
            builder.itemInput(
                    new ItemInputMatcher.Tag(
                            ResourceLocation.parse("c:ingots/iron"),
                            List.of(ResourceLocation.parse("minecraft:iron_ingot"))),
                    2);
        } else {
            builder.itemInput(new ItemStack(Items.IRON_INGOT), 2);
        }
        var selected = MachineRecipeCompiler.compile(builder.itemOutput(new ItemStack(Items.BRICK), 1).build(registries));
        var catalog = RecipeCatalog.fromDefinitions(
                machine,
                List.of(higher.compile(first, registries), selected.compile(second, registries)),
                Map.of(first.toString(), higher, second.toString(), selected),
                () -> true,
                null,
                List.of());
        var index = catalog.startupItems();
        var capture = new RecipeSearchResources(catalog).new GroupItems(ticket);
        capture.advance(1024);
        var update = index.update(null, capture.snapshot().inputs(), null);
        update.advance(1024);
        var quantities = update.result();
        helper.assertTrue(quantities.candidates().equals(BitSet.valueOf(new long[] { 2 })), "Expected only the second rank");
        var full = new RecipeSelectionProof(catalog, index, ticket, 2);
        var room = new RecipeSelectionProof(catalog, index, ticket, 3);
        full.include(ticket, quantities, quantities.candidates(), new BitSet(), true, 1);
        room.include(ticket, quantities, quantities.candidates(), new BitSet(), true, 1);
        if (tagInput) {
            var plan = RecipeStartPlan
                    .prepared(ticket, catalog, catalog.recipes().candidates().get(1), List.of(), List.of(), 0, null);
            try {
                for (var proof : List.of(full, room)) {
                    RecipeStartPlan.InputLimit result;
                    int steps = 0;
                    do {
                        result = proof.prepareParallelInputs(plan, 1);
                        helper.assertTrue(result.workUsed() <= 1 && ++steps < 1024, "Tag proof must respect the visit budget");
                    } while (!result.complete());
                    helper.assertValueEqual(result.maximum(), 2, "Four ingots admit only two instances");
                }
            } finally {
                plan.close();
            }
        }

        inventory.setStackInSlot(1, new ItemStack(Items.COBBLESTONE, 5));
        helper.assertTrue(full.current() && room.current(), "Unrelated replenishment invalidated the batch");
        inventory.setStackInSlot(2, new ItemStack(Items.IRON_INGOT, 1));
        helper.assertTrue(full.current(), "Further matching stock cannot expand a full batch");
        if (!tagInput) {
            helper.assertTrue(room.current(), "Partial replenishment cannot add one more exact instance");
        }
        inventory.setStackInSlot(2, new ItemStack(Items.IRON_INGOT, 2));
        helper.assertTrue(full.current() && !room.current(), "Only the larger ceiling permits another instance");
        inventory.setStackInSlot(1, new ItemStack(Items.GOLD_INGOT, 1));
        helper.assertTrue(full.current(), "One gold ingot cannot restore the higher-priority recipe's two-item demand");
        inventory.setStackInSlot(1, new ItemStack(Items.GOLD_INGOT, 2));
        helper.assertTrue(!full.current(), "Restoring a higher rank must invalidate even a full batch");
        helper.succeed();
    }
}
