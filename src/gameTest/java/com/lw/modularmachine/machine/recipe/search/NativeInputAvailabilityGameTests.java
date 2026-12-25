package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.resource.RecipeResourcePlanning;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.chemical.ChemicalPlatform;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.builtin.ChemicalRecipeSearchResource;
import com.lw.modularmachine.machine.recipe.search.builtin.FluidRecipeSearchResource;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import java.util.List;
import java.util.Map;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setChemical;
import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;

/**
 * Actual captured input availability keeps exact quantities separate from
 * identity indexes.
 */
@GameTestHolder("mmcece_native_input_availability")
@PrefixGameTestTemplate(false)
public final class NativeInputAvailabilityGameTests {

    private static final ResourceLocation FLUID_MACHINE = ResourceLocation.parse("mmcece:test_tick_input_budgeted");
    private static final ResourceLocation CHEMICAL_MACHINE = ResourceLocation
            .parse("mmcece:test_chemical_start_budgeted");
    private static final ResourceLocation FLUID_RECIPE = ResourceLocation
            .parse("mmcece_test:captured_fluid_availability");
    private static final ResourceLocation CHEMICAL_RECIPE = ResourceLocation
            .parse("mmcece_test:captured_chemical_availability");
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");

    private NativeInputAvailabilityGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void captured_fluid_rows_share_exact_component_capacity_and_keep_their_snapshot(GameTestHelper helper) {
        checked(helper, "Fluid availability setup", () -> {
            var owner = build(helper, true);
            helper.runAfterDelay(2, () -> checked(helper, "Captured Fluid availability", () -> {
                settle(helper, owner);
                var empty = RecipeExecutionTicket.capture(owner).orElseThrow();
                var hatches = empty.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.FLUID_INPUT).toList();
                helper.assertTrue(hatches.size() == 65, "The real Fluid capture must contain all 65 typed inputs");
                var firstNamed = (MachineHatchBlockEntity) helper.getLevel()
                        .getBlockEntity(hatches.get(hatches.size() - 3).position());
                var named = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatches.get(hatches.size() - 2).position());
                var plain = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatches.getLast().position());
                setFluid(firstNamed.resources(), water(1, true));
                setFluid(named.resources(), water(2, true));
                setFluid(plain.resources(), water(5, false));

                var duplicateRows = List.of(fluid(2, true, ""), fluid(2, true, ""), fluid(5, false, ""));
                var duplicate = definition(helper, FLUID_MACHINE, duplicateRows, List.of());
                var catalog = catalog(FLUID_RECIPE, duplicate);
                var original = RecipeExecutionTicket.capture(owner).orElseThrow();
                var resources = new RecipeSearchResources(catalog);
                var fluids = resources.fluids(original);
                var captured = new FluidRecipeSearchResource(catalog).capture(original, resources);
                helper.assertTrue(
                        !fluids.inputsAvailable(duplicateRows, "") && !captured.available(FLUID_RECIPE.toString(), duplicate),
                        "Two exact Fluid rows reused the same three units of component-bearing water");
                helper.assertTrue(
                        fluids.inputsAvailable(List.of(fluid(3, true, ""), fluid(5, false, "")), ""),
                        "Independent exact Fluid component keys did not retain their physical amounts");
                helper.assertTrue(
                        !fluids.inputsAvailable(List.of(fluid(4, true, "")), "") && !fluids.inputsAvailable(List.of(fluid(6, false, "")), ""),
                        "Water with different components was pooled into one exact availability key");
                helper.assertTrue(
                        !fluids.inputsAvailable(List.of(fluid(1, true, "other")), ""),
                        "An explicit Fluid selector was satisfied by unmarked storage");

                setFluid(named.resources(), water(3, true));
                helper.assertTrue(
                        !fluids.inputsAvailable(duplicateRows, "") && !captured.available(FLUID_RECIPE.toString(), duplicate),
                        "Replenishing a live Fluid hatch rewrote the original captured amount index");
                var fresh = RecipeExecutionTicket.capture(owner).orElseThrow();
                var freshResources = new RecipeSearchResources(catalog);
                var freshCaptured = new FluidRecipeSearchResource(catalog).capture(fresh, freshResources);
                helper.assertTrue(
                        freshResources.fluids(fresh).inputsAvailable(duplicateRows, "") && freshCaptured.available(FLUID_RECIPE.toString(), duplicate),
                        "A new captured Fluid index did not observe the replenished exact resource");
                helper.assertTrue(
                        FluidStack.matches(firstNamed.resources().fluidTank().getFluid(), water(1, true)) && FluidStack.matches(named.resources().fluidTank().getFluid(), water(3, true)) && FluidStack.matches(plain.resources().fluidTank().getFluid(), water(5, false)),
                        "Read-only Fluid availability changed either physical input");
                assertNoRun(helper, owner);
                helper.succeed();
            }));
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void captured_chemical_rows_accumulate_within_their_selector_and_keep_their_snapshot(GameTestHelper helper) {
        checked(helper, "Chemical availability setup", () -> {
            helper.assertTrue(
                    ChemicalPlatform.available() && ChemicalPlatform.contains(HYDROGEN),
                    "Chemical availability requires actual Mekanism hydrogen");
            var owner = build(helper, false);
            helper.runAfterDelay(2, () -> checked(helper, "Captured Chemical availability", () -> {
                settle(helper, owner);
                var empty = RecipeExecutionTicket.capture(owner).orElseThrow();
                var hatches = empty.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.CHEMICAL_INPUT).toList();
                helper.assertTrue(hatches.size() == 65, "The real Chemical capture must contain all 65 typed inputs");
                var feedViews = hatches.stream().filter(hatch -> hatch.selector().equals("feed")).toList();
                var firstFeed = (MachineHatchBlockEntity) helper.getLevel()
                        .getBlockEntity(feedViews.get(feedViews.size() - 2).position());
                var feedView = feedViews.getLast();
                var otherView = hatches.stream().filter(hatch -> hatch.selector().equals("other")).findFirst().orElseThrow();
                var feed = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(feedView.position());
                var other = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(otherView.position());
                setChemical(firstFeed.resources(), new ChemicalStackData(HYDROGEN, 1));
                setChemical(feed.resources(), new ChemicalStackData(HYDROGEN, 2));
                setChemical(other.resources(), new ChemicalStackData(HYDROGEN, 9));
                var duplicate = definition(
                        helper,
                        CHEMICAL_MACHINE,
                        List.of(),
                        List.of(new ChemicalRequirement(HYDROGEN, 2, "feed"), new ChemicalRequirement(HYDROGEN, 2, "feed")));
                var exactFeed = definition(
                        helper,
                        CHEMICAL_MACHINE,
                        List.of(),
                        List.of(new ChemicalRequirement(HYDROGEN, 3, "feed")));
                var bothSelectors = definition(
                        helper,
                        CHEMICAL_MACHINE,
                        List.of(),
                        List.of(new ChemicalRequirement(HYDROGEN, 3, "feed"), new ChemicalRequirement(HYDROGEN, 9, "other")));
                var catalog = catalog(CHEMICAL_RECIPE, duplicate);
                var original = RecipeExecutionTicket.capture(owner).orElseThrow();
                var captured = new ChemicalRecipeSearchResource(catalog).capture(original, new RecipeSearchResources(catalog));
                helper.assertTrue(
                        !captured.available(CHEMICAL_RECIPE.toString(), duplicate),
                        "Duplicate Chemical rows reused a physical balance or borrowed another selector's hydrogen");
                helper.assertTrue(
                        captured.available(CHEMICAL_RECIPE.toString(), exactFeed) && captured.available(CHEMICAL_RECIPE.toString(), bothSelectors),
                        "Captured Chemical availability lost an independently sufficient exact selector balance");

                setChemical(feed.resources(), new ChemicalStackData(HYDROGEN, 3));
                helper.assertTrue(
                        !captured.available(CHEMICAL_RECIPE.toString(), duplicate),
                        "Replenishing a live Chemical hatch rewrote the original captured amount index");
                var fresh = RecipeExecutionTicket.capture(owner).orElseThrow();
                var freshCaptured = new ChemicalRecipeSearchResource(catalog)
                        .capture(fresh, new RecipeSearchResources(catalog));
                helper.assertTrue(
                        freshCaptured.available(CHEMICAL_RECIPE.toString(), duplicate),
                        "A new Chemical capture did not observe enough exact stock for both rows");
                helper.assertTrue(
                        firstFeed.resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, 1)) && feed.resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, 3)) && other.resources().chemicalTank().getStack().equals(new ChemicalStackData(HYDROGEN, 9)),
                        "Read-only Chemical availability changed either physical input");
                assertNoRun(helper, owner);
                helper.succeed();
            }));
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void coarse_fluid_availability_defers_to_the_exact_budgeted_output_layout(GameTestHelper helper) {
        checked(helper, "Fluid output feasibility setup", () -> {
            var owner = build(helper, true);
            helper.runAfterDelay(2, () -> checked(helper, "Captured Fluid output feasibility", () -> {
                settle(helper, owner);
                var initial = RecipeExecutionTicket.capture(owner).orElseThrow();
                var outputs = initial.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.FLUID_OUTPUT)
                        .map(hatch -> (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(hatch.position())).toList();
                helper.assertTrue(outputs.size() == 65, "The output fixture did not capture all 65 actual Fluid hatches");
                int capacity = outputs.getFirst().resources().fluidTank().getCapacity();
                helper.assertTrue(
                        capacity >= 6 && capacity % 2 == 0 && outputs.stream().allMatch(hatch -> hatch.resources().fluidTank().getCapacity() == capacity),
                        "The native output fixture requires equal, even hatch capacities");
                for (var hatch : outputs) {
                    setFluid(hatch.resources(), new FluidStack(Fluids.LAVA, capacity));
                }
                setFluid(outputs.getFirst().resources(), FluidStack.EMPTY);
                setFluid(outputs.getLast().resources(), water(capacity / 2, false));
                var feasible = outputDefinition(
                        helper,
                        List.of(
                                fluid(capacity / 2, false, ""),
                                new FluidRequirement(new FluidStack(Fluids.LAVA, capacity), 1, false, "")));
                var feasibleCatalog = catalog(FLUID_RECIPE, feasible);
                var feasibleTicket = RecipeExecutionTicket.capture(owner).orElseThrow();
                var feasibleCapture = new FluidRecipeSearchResource(feasibleCatalog)
                        .capture(feasibleTicket, new RecipeSearchResources(feasibleCatalog));
                helper.assertTrue(
                        feasibleCapture.available(FLUID_RECIPE.toString(), feasible),
                        "A greedy coarse check rejected water that fits its existing tank while lava uses the empty tank");
                finishOutputPlanning(helper, owner, feasibleCapture, feasible, outputs, RecipeResourcePlanning.Status.READY);

                for (var hatch : outputs) {
                    setFluid(hatch.resources(), new FluidStack(Fluids.LAVA, capacity));
                }
                setFluid(outputs.getFirst().resources(), FluidStack.EMPTY);
                setFluid(outputs.getLast().resources(), FluidStack.EMPTY);
                int firstAmount = Math.toIntExact(2L * capacity / 3);
                int thirdAmount = Math.toIntExact(2L * capacity - 2L * firstAmount);
                helper.assertTrue(
                        firstAmount > 0 && firstAmount < capacity && thirdAmount > 0 && thirdAmount < capacity,
                        "Each of the three distinct exact Fluid demands must fit individually into one tank");
                var impossible = outputDefinition(
                        helper,
                        List.of(
                                fluid(firstAmount, false, ""),
                                new FluidRequirement(new FluidStack(Fluids.LAVA, firstAmount), 1, false, ""),
                                fluid(thirdAmount, true, "")));
                var impossibleCatalog = catalog(FLUID_RECIPE, impossible);
                var impossibleTicket = RecipeExecutionTicket.capture(owner).orElseThrow();
                var impossibleCapture = new FluidRecipeSearchResource(impossibleCatalog)
                        .capture(impossibleTicket, new RecipeSearchResources(impossibleCatalog));
                helper.assertTrue(
                        impossibleCapture.available(FLUID_RECIPE.toString(), impossible),
                        "Coarse Fluid input availability unexpectedly became the authoritative output allocator");
                finishOutputPlanning(
                        helper,
                        owner,
                        impossibleCapture,
                        impossible,
                        outputs,
                        RecipeResourcePlanning.Status.REJECTED);
                helper.succeed();
            }));
        });
    }

    private static void finishOutputPlanning(GameTestHelper helper, StructureService.StructureSubject owner, RecipeSearchResource.Captured captured, MachineRecipe definition, List<MachineHatchBlockEntity> outputs, RecipeResourcePlanning.Status expected) {
        var images = outputs.stream().map(
                hatch -> new OutputImage(hatch.resources().fluidTank().getFluid().copy(), hatch.resources().resourceRevision()))
                .toList();
        try (var planning = captured.outputs(FLUID_RECIPE.toString(), definition)) {
            var zero = planning.advance(0);
            helper.assertTrue(
                    zero.status() == RecipeResourcePlanning.Status.PENDING && zero.workUsed() == 0,
                    "Zero-work exact Fluid output planning completed or consumed owner work");
            assertOutputImages(helper, owner, outputs, images);
            int visits = 0;
            while (planning.status() == RecipeResourcePlanning.Status.PENDING && visits++ < 8192) {
                var progress = planning.advance(1);
                helper.assertTrue(
                        progress.workUsed() <= 1 && progress.status() == planning.status(),
                        "Exact Fluid output continuation exceeded its one-work progress contract");
                assertOutputImages(helper, owner, outputs, images);
            }
            helper.assertTrue(
                    visits > 1 && planning.status() == expected,
                    "Exact Fluid output planning did not produce the bounded expected result: " + planning.status());
        }
        assertOutputImages(helper, owner, outputs, images);
    }

    private static void assertOutputImages(GameTestHelper helper, StructureService.StructureSubject owner, List<MachineHatchBlockEntity> outputs, List<OutputImage> images) {
        for (int index = 0; index < outputs.size(); index++) {
            var hatch = outputs.get(index);
            var before = images.get(index);
            helper.assertTrue(
                    hatch.resources().resourceRevision() == before.revision() && FluidStack.matches(hatch.resources().fluidTank().getFluid(), before.fluid()),
                    "Read-only exact Fluid planning changed output contents, components, or resource revision");
        }
        assertNoRun(helper, owner);
    }

    private static RecipeCatalog catalog(ResourceLocation id, MachineRecipe definition) {
        var candidate = new RecipeCandidate<ItemResourceKey>(id.toString(), 0, List.of(), List.of());

        return RecipeCatalog.fromDefinitions(
                definition.machineId(),
                List.of(candidate),
                Map.of(id.toString(), definition),
                () -> true,
                null,
                List.of());
    }

    private static MachineRecipe definition(GameTestHelper helper, ResourceLocation machine, List<FluidRequirement> fluids, List<ChemicalRequirement> chemicals) {
        var declaration = JsonParser.parseString("""
                {"machine":"%s","duration":100,"parallelized":false,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """.formatted(machine)).getAsJsonObject();
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        if (!fluids.isEmpty()) {
            var rows = new JsonArray();
            for (var row : fluids) {
                rows.add(FluidRequirement.CODEC.encodeStart(ops, row.capture(helper.getLevel().registryAccess())).getOrThrow());
            }
            declaration.add("fluid_inputs", rows);
        }
        if (!chemicals.isEmpty()) {
            var rows = new JsonArray();
            for (var row : chemicals) {
                rows.add(ChemicalRequirement.CODEC.encodeStart(ops, row).getOrThrow());
            }
            var fields = new JsonObject();
            fields.add("inputs", rows);
            declaration.add("chemicals", fields);
        }

        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(declaration, helper.getLevel().registryAccess()));
    }

    private static MachineRecipe outputDefinition(GameTestHelper helper, List<FluidRequirement> outputs) {
        var declaration = JsonParser.parseString("""
                {"machine":"mmcece:test_tick_input_budgeted","duration":100,"parallelized":false,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
        var ops = helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE);
        var rows = new JsonArray();
        for (var row : outputs) {
            rows.add(FluidRequirement.CODEC.encodeStart(ops, row.capture(helper.getLevel().registryAccess())).getOrThrow());
        }
        declaration.add("fluid_outputs", rows);

        return MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(declaration, helper.getLevel().registryAccess()));
    }

    private static FluidRequirement fluid(int amount, boolean named, String selector) {
        return new FluidRequirement(water(amount, named), 1, false, selector);
    }

    private static FluidStack water(int amount, boolean named) {
        var stack = new FluidStack(Fluids.WATER, amount);
        if (named) {
            stack.set(DataComponents.CUSTOM_NAME, Component.literal("exact captured water"));
        }

        return stack;
    }

    private static StructureService.StructureSubject build(GameTestHelper helper, boolean fluids) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 3, 7));
        level.setBlockAndUpdate(
                origin,
                fluids ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        level.setBlockAndUpdate(
                origin.offset(-1, 0, 0),
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        level.setBlockAndUpdate(
                origin.offset(1, 0, 0),
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        if (fluids) {
            level.setBlockAndUpdate(
                    origin.offset(0, 1, 1),
                    MachineRegistries.HATCHES.get("energy_input_hatch_normal").get().defaultBlockState());
        }
        var blocks = fluids ? List.of(
                "fluid_input_hatch_normal",
                "chemical_input_hatch_normal",
                "fluid_output_hatch_normal",
                "chemical_output_hatch_normal") : List.of("chemical_input_hatch_normal");
        for (int layer = 0; layer < blocks.size(); layer++) {
            for (int index = 0; index < 65; index++) {
                level.setBlockAndUpdate(
                        origin.offset(index % 11 - 5, layer, index / 11 + 2),
                        MachineRegistries.HATCHES.get(blocks.get(layer)).get().defaultBlockState());
            }
        }
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity factory) {
            factory.bindMachine(FLUID_MACHINE);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(CHEMICAL_MACHINE);
        }
        settle(helper, owner);

        return owner;
    }

    private static void settle(GameTestHelper helper, StructureService.StructureSubject owner) {
        for (int visit = 0; visit < 800; visit++) {
            var registration = owner.structureRegistration();
            if (registration != null && registration.canCommit(helper.getLevel())) {
                return;
            }
            StructureService.advance(helper.getLevel(), 4096, 256, 50_000_000L);
        }
        helper.fail("Native input availability fixture did not form its actual structure");
    }

    private static void assertNoRun(GameTestHelper helper, StructureService.StructureSubject owner) {
        boolean idle = owner instanceof FactoryControllerBlockEntity factory ? factory.runState().view()
                .isEmpty() : ((MachineControllerBlockEntity) owner).runningRecipe().isEmpty();
        helper.assertTrue(idle, "Read-only availability created a paid run without startup item input");
    }

    private static void checked(GameTestHelper helper, String context, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | AssertionError failure) {
            helper.fail(context + ": " + failure);
        }
    }

    private record OutputImage(FluidStack fluid, long revision) {}
}
