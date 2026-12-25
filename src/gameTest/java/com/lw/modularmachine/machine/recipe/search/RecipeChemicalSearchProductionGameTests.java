package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.search.RecipeSearchBinding;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;

/** Focused published-catalog, physical Chemical search and payment checks. */
@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_chemical_search_binding")
@PrefixGameTestTemplate(false)
public final class RecipeChemicalSearchProductionGameTests {

    private static final String NAMESPACE = "mmcece_chemical_search_binding";
    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_chemical_search_production");
    private static final ResourceLocation RECIPE = ResourceLocation.parse("mmcece_test:chemical_search_production");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");
    private static final ResourceLocation CHLORINE = ResourceLocation.parse("mekanism:chlorine");
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 } };

    private RecipeChemicalSearchProductionGameTests() {}

    @SubscribeEvent
    public static void registerProbeRecipe(RegisterMachineRecipesEvent event) {
        boolean enabled = Boolean.getBoolean("mmcece.test.chemicalSearchProduction") || Arrays.stream(System.getProperty("neoforge.enabledGameTestNamespaces", "").split(",")).map(String::trim)
                .anyMatch(NAMESPACE::equals);
        if (!enabled || !ChemicalPlatform.available()) {
            return;
        }
        event.add(
                MachineRecipeBuilder.create(RECIPE, MACHINE, 5).chemicalInput(HYDROGEN, 2, "aux")
                        .ingredientArrayInput(
                                new IngredientArrayData.Group(List.of(choice(OXYGEN, 10), choice(HYDROGEN, 10)), 1, false, "main"))
                        .ingredientArrayInput(new IngredientArrayData.Group(List.of(choice(HYDROGEN, 5)), 1, false, "aux"))
                        .chemicalOutput(CHLORINE, 3).parallelized(false));
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_production", timeoutTicks = 120)
    public static void chemicalSelectorAndQuantityProofReachRealStartupAndOutput(GameTestHelper helper) {
        runProduction(helper, OXYGEN, true);
    }

    @GameTest(templateNamespace = "mmcece_chemical_search_binding", template = "empty16", batch = "chemical_search_production", timeoutTicks = 120)
    public static void secondChemicalAlternativeReachesRealStartupAndOutput(GameTestHelper helper) {
        runProduction(helper, HYDROGEN, false);
    }

    private static void runProduction(GameTestHelper helper, ResourceLocation selectedChemical, boolean checkRejections) {
        var owner = build(helper);
        helper.runAfterDelay(2, () -> {
            settle(helper, owner);
            var catalog = MachineRecipeService.catalogFor(owner).orElseThrow();
            var groups = catalog.chemicalSearchBindings(RECIPE.toString());
            helper.assertTrue(
                    groups.equals(
                            List.of(
                                    new RecipeSearchBinding.ChemicalGroup("main", List.of(OXYGEN, HYDROGEN)),
                                    new RecipeSearchBinding.ChemicalGroup("aux", List.of(HYDROGEN)))),
                    "Published catalog did not retain both required Chemical groups");
            var ticket = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
            var aux = hatch(helper, ticket, "aux");
            var main = hatch(helper, ticket, "main");
            var other = hatch(helper, ticket, "other");
            var outputPosition = ticket.hatches().stream().filter(value -> value.kind() == HatchKind.CHEMICAL_OUTPUT).findFirst()
                    .orElseThrow().position();
            var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(outputPosition);
            setChemical(aux.resources(), new ChemicalStackData(HYDROGEN, 7));
            setChemical(other.resources(), new ChemicalStackData(selectedChemical, 10));
            if (checkRejections) {
                // Both rows fit separately in five units, but their shared tank must pay 2 + 5.
                setChemical(aux.resources(), new ChemicalStackData(HYDROGEN, 5));
                setChemical(main.resources(), new ChemicalStackData(selectedChemical, 10));
                helper.assertTrue(
                        search(helper, owner, catalog).status() == RecipePlanner.Status.NO_MATCH,
                        "Native and IngredientArray rows reused the same Chemical tank balance");
                helper.assertTrue(
                        aux.resources().chemicalTank().getAmount() == 5 && main.resources().chemicalTank().getAmount() == 10 && other.resources().chemicalTank().getAmount() == 10 && owner.runningRecipe().isEmpty(),
                        "Shared-tank shortage changed physical resources or created a run");
                setChemical(aux.resources(), new ChemicalStackData(HYDROGEN, 7));
                setChemical(main.resources(), ChemicalStackData.EMPTY);
                helper.assertTrue(
                        search(helper, owner, catalog).status() == RecipePlanner.Status.NO_MATCH,
                        "Chemical in another selector satisfied the missing main group");
                helper.assertTrue(
                        aux.resources().chemicalTank().getAmount() == 7 && main.resources().chemicalTank().isEmpty() && other.resources().chemicalTank().getAmount() == 10 && owner.runningRecipe().isEmpty(),
                        "Selector mismatch changed physical resources or created a run");
                setChemical(main.resources(), new ChemicalStackData(selectedChemical, 9));
                helper.assertTrue(
                        search(helper, owner, catalog).status() == RecipePlanner.Status.NO_MATCH,
                        "Chemical identity anchor bypassed the exact required quantity");
                helper.assertTrue(
                        aux.resources().chemicalTank().getAmount() == 7 && main.resources().chemicalTank().getAmount() == 9 && other.resources().chemicalTank().getAmount() == 10 && owner.runningRecipe().isEmpty(),
                        "Rejected Chemical search changed physical resources or created a run");
            }
            setChemical(main.resources(), new ChemicalStackData(selectedChemical, 10));
            var captured = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
            helper.assertTrue(
                    captured.hatches().stream().anyMatch(
                            value -> value.kind() == HatchKind.CHEMICAL_INPUT && value.selector().equals("main") && value.chemical().equals(new ChemicalStackData(selectedChemical, 10))),
                    "Real Chemical input contents did not reach the search capture");
            var result = search(helper, owner, catalog);
            helper.assertTrue(
                    result.status() == RecipePlanner.Status.SELECTED && result.plan().orElseThrow().recipe().id().equals(RECIPE.toString()),
                    "Published Chemical recipe was not selected: " + result.status());
            var started = result.plan().orElseThrow().start(4096);
            helper.assertTrue(started.committed(), "Published Chemical recipe failed startup: " + started);
            helper.assertTrue(
                    aux.resources().chemicalTank().isEmpty() && main.resources().chemicalTank().isEmpty() && other.resources().chemicalTank().getStack().equals(new ChemicalStackData(selectedChemical, 10)),
                    "Chemical startup did not pay native and group rows exactly within their selectors");
            helper.assertTrue(
                    owner.runningRecipe().orElseThrow().parallelInstances() == 1,
                    "Chemical production fixture unexpectedly started multiple instances");
            helper.runAfterDelay(8, () -> {
                helper.assertTrue(
                        output.resources().chemicalTank().getStack().equals(new ChemicalStackData(CHLORINE, 3)),
                        "Paid Chemical run did not produce exactly three chlorine");
                helper.assertTrue(owner.runningRecipe().isEmpty(), "Chemical run did not finish");
                helper.assertTrue(
                        other.resources().chemicalTank().getStack().equals(new ChemicalStackData(selectedChemical, 10)),
                        "Completing the Chemical run consumed another selector's inventory");
                helper.succeed();
            });
        });
    }

    private static MachineControllerBlockEntity build(GameTestHelper helper) {
        helper.assertTrue(ChemicalPlatform.available(), "Chemical production checks require the Mekanism integration");
        for (var chemical : List.of(HYDROGEN, OXYGEN, CHLORINE)) {
            helper.assertTrue(ChemicalPlatform.contains(chemical), "Required Mekanism chemical is unavailable: " + chemical);
        }
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        for (int index = 0; index < OFFSETS.length; index++) {
            var offset = OFFSETS[index];
            var block = MachineRegistries.HATCHES
                    .get(index == OFFSETS.length - 1 ? "chemical_output_hatch_normal" : "chemical_input_hatch_normal");
            helper.assertTrue(block != null, "Chemical hatch was not registered");
            level.setBlockAndUpdate(origin.offset(offset[0], offset[1], offset[2]), block.get().defaultBlockState());
        }
        var owner = (MachineControllerBlockEntity) level.getBlockEntity(origin);
        owner.bindMachine(MACHINE);
        return owner;
    }

    private static void settle(GameTestHelper helper, MachineControllerBlockEntity owner) {
        var level = helper.getLevel();
        StructureService.register(owner);
        for (int attempt = 0; attempt < 200; attempt++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(level)) {
                return;
            }
            StructureService.advance(level, 512, 64, 50_000_000L);
        }
        helper.fail("Chemical production fixture structure did not settle");
    }

    private static RecipeSearch.Result search(GameTestHelper helper, MachineControllerBlockEntity owner, RecipeCatalog catalog) {
        var search = RecipeSearch.begin(owner, catalog, Set.of(RECIPE.toString())).orElseThrow();
        var result = search.advance(4096);
        for (int visit = 0; result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 64; visit++) {
            result = search.advance(4096);
        }
        helper.assertTrue(
                result.status() != RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Chemical search did not finish within the focused test bound");
        return result;
    }

    private static MachineHatchBlockEntity hatch(GameTestHelper helper, RecipeExecutionTicket ticket, String selector) {
        var position = ticket.hatches().stream()
                .filter(value -> value.kind() == HatchKind.CHEMICAL_INPUT && value.selector().equals(selector)).findFirst()
                .orElseThrow().position();
        return (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(position);
    }

    private static IngredientArrayData.Choice choice(ResourceLocation chemical, long amount) {
        return new IngredientArrayData.Choice(
                "chemical",
                Optional.empty(),
                Optional.empty(),
                Optional.of(chemical),
                amount,
                1,
                Optional.empty(),
                List.of());
    }
}
