package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.RecipeResources;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecutionRegistry;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.List;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;

/**
 * The real registry checks all four scaled tables before creating its read-only
 * input planner.
 */
@GameTestHolder("mmcece_chemical_admission_inputs")
@PrefixGameTestTemplate(false)
public final class ChemicalAdmissionInputBudgetGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_chemical_start_budgeted");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");

    private ChemicalAdmissionInputBudgetGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void four_table_admission_resumes_across_ticks_and_scales_input_demand_once(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, () -> {
                var inputs = new ArrayList<ChemicalRequirement>();
                var outputs = new ArrayList<ChemicalRequirement>();
                var ticks = new ArrayList<ChemicalRequirement>();
                var tickOutputs = new ArrayList<ChemicalRequirement>();
                for (int row = 0; row < 65; row++) {
                    inputs.add(new ChemicalRequirement(HYDROGEN, 1, "feed", row % 2 == 0 ? 0 : 0.5));
                    outputs.add(new ChemicalRequirement(HYDROGEN, 1, "product", 1, true));
                    ticks.add(new ChemicalRequirement(HYDROGEN, 1, "feed", 0));
                    tickOutputs.add(new ChemicalRequirement(HYDROGEN, 1, "product", 0.5));
                }
                var data = new ChemicalRecipeData(inputs, outputs, ticks, tickOutputs);
                setChemical(fixture.feed().resources(), new ChemicalStackData(HYDROGEN, 129));
                try (var admission = RecipeResourceExecutionRegistry.prepareAdmission(capture(fixture), resources(data), 2)) {
                    finish(helper, fixture, admission, 129, RecipeResourcePlanning.Status.REJECTED);
                }
                setChemical(fixture.feed().resources(), new ChemicalStackData(HYDROGEN, 130));
                var admission = RecipeResourceExecutionRegistry.prepareAdmission(capture(fixture), resources(data), 2);
                helper.assertTrue(admission.advance(0).workUsed() == 0, "Zero work checked Chemical declaration rows");
                for (int work = 0; work < 100; work++) {
                    helper.assertTrue(
                            admission.advance(1).workUsed() == 1 && admission.status() == RecipeResourcePlanning.Status.PENDING,
                            "Partial four-table scaling granted input authority before the owner funded all rows");
                    assertUnchanged(helper, fixture, 130);
                }
                helper.runAfterDelay(2, () -> checked(helper, () -> {
                    try (admission) {
                        finish(helper, fixture, admission, 130, RecipeResourcePlanning.Status.READY);
                        helper.assertTrue(
                                data.inputs().stream().allMatch(row -> row.amount() == 1) && data.outputs().stream().allMatch(row -> row.amount() == 1) && data.perTick().stream().allMatch(row -> row.amount() == 1) && data.perTickOutputs().stream().allMatch(row -> row.amount() == 1),
                                "Admission overwrote the original declarations or reapplied instances to scaled values");
                        helper.succeed();
                    }
                }));
            }));
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void registry_rejects_delayed_overflow_in_each_table_without_a_participant_or_write(GameTestHelper helper) {
        checked(helper, () -> {
            var fixture = build(helper);
            helper.runAfterDelay(2, () -> checked(helper, () -> {
                setChemical(fixture.feed().resources(), new ChemicalStackData(HYDROGEN, 2));
                var ordinary = List.of(new ChemicalRequirement(HYDROGEN, 1, "feed"));
                for (int category = 0; category < 4; category++) {
                    var overflow = List.of(new ChemicalRequirement(HYDROGEN, Long.MAX_VALUE, "feed", 0, category == 1));
                    var data = new ChemicalRecipeData(
                            category == 0 ? overflow : ordinary,
                            category == 1 ? overflow : List.of(),
                            category == 2 ? overflow : List.of(),
                            category == 3 ? overflow : List.of());
                    try (var admission = RecipeResourceExecutionRegistry.prepareAdmission(capture(fixture), resources(data), 2)) {
                        helper.assertTrue(
                                admission.advance(0).workUsed() == 0 && admission.status() == RecipeResourcePlanning.Status.PENDING,
                                "Overflow was inspected before receiving owner work");
                        finish(helper, fixture, admission, 2, RecipeResourcePlanning.Status.REJECTED);
                    }
                }
                helper.succeed();
            }));
        });
    }

    private static void finish(GameTestHelper helper, Fixture fixture, RecipeResourcePlanning admission, long amount, RecipeResourcePlanning.Status terminal) {
        int visits = 0;
        while (admission.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 4096) {
            var progress = admission.advance(1);
            helper.assertTrue(
                    progress.workUsed() <= 1 && progress.status() == admission.status(),
                    "Chemical admission exceeded the same one-work allowance or published a partial status");
            assertUnchanged(helper, fixture, amount);
        }
        helper.assertTrue(admission.status() == terminal, "Chemical admission did not finish with " + terminal);
    }

    private static RecipeResources resources(ChemicalRecipeData data) {
        return new RecipeResources(List.of(new RecipeResources.Entry<>(RecipeResourceDefinitions.CHEMICAL, data)));
    }

    private static RecipeExecutionTicket capture(Fixture fixture) {
        return RecipeExecutionTicket.capture(fixture.owner()).orElseThrow();
    }

    private static void assertUnchanged(GameTestHelper helper, Fixture fixture, long amount) {
        helper.assertTrue(
                fixture.owner().runningRecipe().isEmpty() && fixture.feed().resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, amount)) && fixture.other().resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, 9)),
                "Read-only scaling or input proof installed a run, consumed stock or mixed selector balances");
    }

    private static Fixture build(GameTestHelper helper) {
        helper.assertTrue(
                ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                "The admission fixture requires real Mekanism hydrogen");
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var inputs = new ArrayList<MachineHatchBlockEntity>();
        for (int index = 0; index < 65; index++) {
            var position = origin.offset(index % 11 - 5, 0, index / 11 + 2);
            level.setBlockAndUpdate(
                    position,
                    MachineRegistries.HATCHES.get("chemical_input_hatch_normal").get().defaultBlockState());
            inputs.add((MachineHatchBlockEntity) level.getBlockEntity(position));
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        for (int attempt = 0; attempt < 400 && RecipeExecutionTicket.capture(owner).isEmpty(); attempt++) {
            StructureService.advance(level, 1024, 128, 50_000_000L);
        }
        helper
                .assertTrue(RecipeExecutionTicket.capture(owner).isPresent(), "The actual admission fixture was not confirmed");
        var other = inputs.getLast();
        setChemical(other.resources(), new ChemicalStackData(HYDROGEN, 9));
        return new Fixture(owner, inputs.get(63), other);
    }

    private static void checked(GameTestHelper helper, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | AssertionError failure) {
            helper.fail("Chemical four-table admission: " + failure);
        }
    }

    private record Fixture(
                           MachineControllerBlockEntity owner,
                           MachineHatchBlockEntity feed,
                           MachineHatchBlockEntity other) {}
}
