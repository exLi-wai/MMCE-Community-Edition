package com.lw.modularmachine.machine.recipe;

import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemAmount;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RegisterMachineRecipesEvent;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.RecipeDeclarationExecutionFixture;
import com.lw.modularmachine.machine.recipe.execution.RecipeExecutionTicket;
import com.lw.modularmachine.machine.recipe.execution.RecipeIngredientArrayResolution;
import com.lw.modularmachine.machine.recipe.execution.RecipeItemInputAllocation;
import com.lw.modularmachine.machine.recipe.execution.RecipeResourceRegressionGameTests;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.resource.data.FluidRecipeData;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.items.ItemStackHandler;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;

import java.util.List;
import java.util.Optional;

@EventBusSubscriber(modid = "mmcece")
@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class MachineRecipeDeclarationGameTests {

    private static final ResourceLocation JAVA_ID = ResourceLocation.parse("typed_test:java");

    @SubscribeEvent
    public static void addJavaRecipe(RegisterMachineRecipesEvent event) {
        if (Boolean.getBoolean("mmcece.adapter.kubejsSmoke")) {
            event.add(
                    MachineRecipeBuilder.create(JAVA_ID, ResourceLocation.parse("mmcece:test_missing_resource_ports"), 20)
                            .energyPerTick(32).itemInput(new ItemStack(Items.DIRT), 1)
                            .itemOutput(new ItemStack(Items.IRON_INGOT), 1));
        }
    }

    @GameTest(template = "empty16")
    public static void selectedCatalystIsCheckedBeforeStartAndOmittedFromPaidRunRestore(GameTestHelper helper) {
        var ticket = RecipeResourceRegressionGameTests.build(helper, false);
        var registries = helper.getLevel().registryAccess();
        var source = RecipeTestDefinitions.decode(
                JsonParser
                        .parseString(
                                """
                                        {"machine":"mmcece:test_recipe_resources","duration":5,
                                         "inputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":2,"match":"item"}],
                                         "ingredient_arrays":[{"optional":true,"chance":0,"alternatives":[{"resource":"item","item":{"id":"minecraft:diamond"},"amount":1}]}],
                                         "outputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}]}
                                        """)
                        .getAsJsonObject(),
                registries);
        var selected = RecipeIngredientArrayResolution.resolve(
                MachineRecipeCompiler.compile(source),
                List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.empty())),
                registries);
        assertSelectedCatalystRows(helper, selected.inputs());
        helper
                .assertTrue(selected.ingredientArrays().inputs().isEmpty(), "Selected source has no unresolved catalyst group");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipe.STREAM_CODEC.encode(buffer, selected);
            assertSelectedCatalystRows(helper, MachineRecipe.STREAM_CODEC.decode(buffer).inputs());
        } finally {
            buffer.release();
        }
        var inputHatch = ticket.hatches().stream().filter(hatch -> hatch.kind() == HatchKind.ITEM_INPUT).findFirst()
                .orElseThrow();
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(inputHatch.position());
        var namedIron = new ItemStack(Items.IRON_INGOT, 2);
        namedIron.set(DataComponents.CUSTOM_NAME, Component.literal("selected input"));
        var inventory = new ItemStackHandler(2);
        inventory.setStackInSlot(0, namedIron);
        inventory.setStackInSlot(1, new ItemStack(Items.DIAMOND));
        var tag = input.saveWithFullMetadata(registries);
        tag.getCompound("mmcece").put("items", inventory.serializeNBT(registries));
        input.loadWithComponents(tag, registries);
        ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        var allocation = RecipeItemInputAllocation.capture(selected, ticket, 1, true).orElseThrow();
        var deductions = RecipeDeclarationExecutionFixture.deductions(allocation, new long[] { 2, 0 });
        helper.assertTrue(
                deductions.size() == 1 && deductions.getFirst().count() == 2 && deductions.getFirst().slot().slot() == 0 && deductions.getFirst().key().matches(namedIron),
                "Selected catalyst is required by the full proof but receives no physical debit");
        helper.assertTrue(
                input.resources().inventory().getStackInSlot(0).getCount() == 2 && input.resources().inventory().getStackInSlot(1).is(Items.DIAMOND) && input.resources().inventory().getStackInSlot(1).getCount() == 1,
                "Read-only catalyst preparation preserves the complete physical stock");
        var run = RecipeDeclarationExecutionFixture.freeze(JAVA_ID, selected, 0, registries, ticket.hatches(), -1);
        var restored = FrozenRecipeRun.read(run.save(), registries);
        helper.assertValueEqual(restored.save().getInt("schema"), 5, "Paid run schema");
        var items = restored.resourceData(registries).get(RecipeResourceDefinitions.ITEM);
        helper.assertTrue(
                items.inputs().isEmpty() && items.payments().isEmpty(),
                "Paid recovery does not retain the consumed input or catalyst startup proof");
        helper.assertTrue(
                items.outputs().size() == 1 && items.outputs().getFirst().ingredientStack().is(Items.DIRT),
                "Paid recovery retains the frozen completion output");
        var rows = restored.save().getCompound("definition").getList("inputs", Tag.TAG_COMPOUND);
        helper.assertTrue(rows.isEmpty(), "Paid run persists an empty startup-item vector");
        var frozen = restored.definition();
        helper.assertTrue(
                !frozen.contains("ingredient_arrays") && !frozen.contains("item_payments") && !frozen.contains("item_callbacks") && !frozen.contains("modifiers"),
                "Paid run contains no live startup-item selection, payment or callback declarations");
        helper.succeed();
    }

    private static void assertSelectedCatalystRows(GameTestHelper helper, List<ItemAmount> rows) {
        helper.assertValueEqual(rows.size(), 2, "Direct and selected catalyst logical rows");
        var namedIron = new ItemStack(Items.IRON_INGOT);
        namedIron.set(DataComponents.CUSTOM_NAME, Component.literal("component probe"));
        var direct = rows.getFirst();
        helper.assertTrue(
                direct.ingredientStack().is(Items.IRON_INGOT) && direct.ignoresComponents() && direct.amount() == 2 && direct.chance() == 1,
                "Direct iron keeps its quantity and component-insensitive match");
        var catalyst = rows.getLast();
        var matcher = catalyst.matcher().orElseThrow();
        var namedDiamond = new ItemStack(Items.DIAMOND);
        namedDiamond.set(DataComponents.CUSTOM_NAME, Component.literal("different catalyst"));
        helper.assertTrue(
                matcher instanceof ItemInputMatcher.Exact && matcher.matches(new ItemStack(Items.DIAMOND)) && !matcher.matches(namedDiamond) && !matcher.matches(namedIron) && catalyst.amount() == 1 && catalyst.chance() == 0 && catalyst.allocation().effective(false) == ItemAllocationMode.MIXED,
                "Selected catalyst keeps exact components, full presence and zero consumption");
    }

    @GameTest(template = "empty16")
    public static void adapterReadingSourceComponentsCannotChangeAnotherContextOrTheCatalog(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var machine = ResourceLocation.parse("typed_test:machine");
        var fluid = new FluidStack(Fluids.WATER, 100);
        fluid.set(DataComponents.CUSTOM_NAME, Component.literal("feed"));
        var builder = MachineRecipeBuilder.create(JAVA_ID, machine, 5).fluidInput(fluid)
                .itemOutput(new ItemStack(Items.DIRT), 1);
        var original = MachineRecipeCompiler.compile(builder.build(registries));
        var sources = List.<RecipeHolder<?>>of(new RecipeHolder<>(JAVA_ID, original));
        var settings = new RecipeAdapterImport("read", machine, List.of(), true, 0, 0, 0);
        var first = new RecipeAdapterContext(machine, settings, registries, sources);
        var second = new RecipeAdapterContext(machine, settings, registries, sources);
        var firstRecipe = (MachineRecipe) first.sources().getFirst().value();
        var read = firstRecipe.fluidInputRequirements().getFirst().stack();
        ((MutableComponent) read.get(DataComponents.CUSTOM_NAME)).append(" edited");

        var secondRecipe = (MachineRecipe) second.sources().getFirst().value();
        for (var unchanged : List.of(original, secondRecipe)) {
            var stack = unchanged.fluidInputRequirements().getFirst().stack();
            helper.assertValueEqual(stack.get(DataComponents.CUSTOM_NAME).getString(), "feed", "Isolated source component");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void publishedFluidDisplaysCannotChangeModifierResults(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var coolant = new FluidStack(Fluids.WATER, 250);
        coolant.set(DataComponents.CUSTOM_NAME, Component.literal("Coolant"));
        var source = MachineRecipeBuilder.create(JAVA_ID, ResourceLocation.parse("typed_test:machine"), 20).energyPerTick(1)
                .fluidOutput(coolant).build(registries);
        var decoded = MachineRecipeCompiler.capture(source, registries);
        var defaults = MachineRecipeCompiler.currentDefaults();
        var rules = List.of(
                new RecipeModifier(
                        RecipeModifier.Target.FLUID,
                        RecipeModifier.Io.OUTPUT,
                        RecipeModifier.Operation.MULTIPLY,
                        2,
                        false));
        for (var declaration : List.of(source, decoded)) {
            var template = new RecipeModifierTemplate(declaration, List.of(), null);
            var recipe = MachineRecipeCompiler.compile(declaration);
            for (int amount : List.of(250, 500, 500)) {
                var display = recipe.fluidOutputs().getFirst();
                var name = (MutableComponent) display.get(DataComponents.CUSTOM_NAME);
                helper.assertValueEqual(display.getAmount(), amount, "Fluid amount from original declaration");
                helper.assertValueEqual(name.getString(), "Coolant", "Fluid name from original declaration");
                helper.assertFalse(name.getStyle().isItalic(), "Previous display edit changed a modifier result");
                name.setStyle(name.getStyle().withItalic(true));
                recipe = template.resolve(rules, false, defaults);
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void groupAndTriggerDisplaysCannotChangeUpgradeSources(GameTestHelper helper) {
        var json = JsonParser
                .parseString(
                        """
                                {"type":"mmcece:machine","machine":"typed_test:machine","duration":20,"energy_per_tick":1,
                                "inputs":[],"outputs":[],
                                "ingredient_arrays":[{"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2}]},
                                                     {"alternatives":[{"resource":"fluid","fluid":{"id":"minecraft:water","amount":1},"amount":50}]}],
                                "random_item_outputs":[{"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":1}]}],
                                "triggered_resources":[{"resource":"item","io":"output","tick":5,"amount":1,"item":{"id":"minecraft:iron_ingot"}},
                                                       {"resource":"fluid","io":"output","tick":5,"amount":50,"fluid":{"id":"minecraft:water","amount":1}}]}
                                """)
                .getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        var name = Component.literal("original");
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.CUSTOM_NAME, name);
        var ops = registries.createSerializationContext(JsonOps.INSTANCE);
        var components = ItemStack.SINGLE_ITEM_CODEC.encodeStart(ops, stack).getOrThrow().getAsJsonObject()
                .get("components");
        for (var field : List.of("ingredient_arrays", "random_item_outputs", "triggered_resources")) {
            for (var entry : json.getAsJsonArray(field)) {
                var row = entry.getAsJsonObject();
                if (row.has("alternatives")) {
                    row = row.getAsJsonArray("alternatives").get(0).getAsJsonObject();
                }
                row.getAsJsonObject(row.get("resource").getAsString()).add("components", components.deepCopy());
            }
        }
        var declaration = RecipeTestDefinitions.decode(json, registries);
        var template = new RecipeModifierTemplate(declaration, List.of(), null);
        var recipe = MachineRecipeCompiler.compile(declaration);
        var rules = List.of(
                new RecipeModifier(
                        RecipeModifier.Target.DURATION,
                        RecipeModifier.Io.INPUT,
                        RecipeModifier.Operation.MULTIPLY,
                        2,
                        false));
        for (int tick : List.of(5, 10, 10)) {
            var groups = recipe.ingredientArrays();
            var triggers = recipe.triggeredResources().rows();
            helper.assertValueEqual(triggers.getFirst().tick(), tick, "Trigger tick scaled from its declaration");
            for (var displayed : List.of(
                    groups.inputs().getFirst().alternatives().getFirst().item().orElseThrow().getHoverName(),
                    groups.inputs().getLast().alternatives().getFirst().fluid().orElseThrow().get(DataComponents.CUSTOM_NAME),
                    groups.randomOutputs().getFirst().alternatives().getFirst().item().orElseThrow().getHoverName(),
                    triggers.getFirst().item().orElseThrow().getHoverName(),
                    triggers.getLast().fluid().orElseThrow().get(DataComponents.CUSTOM_NAME))) {
                helper.assertValueEqual(displayed.getString(), "original", "Captured prototype name");
                helper.assertFalse(displayed.getStyle().isItalic(), "Display style escaped into upgrade resolution");
                ((MutableComponent) displayed).setStyle(displayed.getStyle().withItalic(true));
            }
            recipe = template.resolve(rules, false, MachineRecipeCompiler.currentDefaults());
        }
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void fixedAndRandomOutputsShareExactItemIdentity(GameTestHelper helper) {
        var source = JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":5,"inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:iron_ingot"},"amount":4611686018427387903}],
                 "random_item_outputs":[{"alternatives":[{"resource":"item","item":{"id":"minecraft:iron_ingot"},"amount":2}]}]}
                """).getAsJsonObject();
        var registries = helper.getLevel().registryAccess();
        var group = source.getAsJsonArray("random_item_outputs").get(0).getAsJsonObject();
        var item = group.getAsJsonArray("alternatives").get(0).getAsJsonObject().getAsJsonObject("item");
        var shared = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(source, registries));
        helper.assertValueEqual(
                RecipeDeclarationExecutionFixture.randomOutputLimit(shared, 2, true),
                1,
                "Same key combines fixed and random amounts");

        group.addProperty("selector", "other");
        var routed = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(source, registries));
        helper.assertValueEqual(
                RecipeDeclarationExecutionFixture.randomOutputLimit(routed, 2, true),
                2,
                "Different selectors keep independent totals");

        group.addProperty("selector", "");
        item.add("components", JsonParser.parseString("{\"minecraft:custom_model_data\":7}"));
        var decorated = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(source, registries));
        helper.assertValueEqual(
                RecipeDeclarationExecutionFixture.randomOutputLimit(decorated, 2, true),
                2,
                "Different components keep independent totals");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void explicitFluidResourceReplacesAllConvenienceRows(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var builder = MachineRecipeBuilder.create(
                ResourceLocation.parse("typed_test:mmcece/fluid_override"),
                ResourceLocation.parse("typed_test:machine"),
                5).itemOutput(new ItemStack(Items.DIRT), 1);
        var water = new FluidStack(Fluids.WATER, 1);
        for (int row = 0; row <= 256; row++) {
            builder.fluidInput(water);
        }
        var replacement = new FluidRecipeData(
                List.of(new FluidRequirement(new FluidStack(Fluids.LAVA, 250), 1)),
                List.of(),
                List.of(),
                List.of());
        builder.setResource(RecipeResourceDefinitions.FLUID, replacement).fluidOutput(water);

        var recipe = MachineRecipeCompiler.compile(builder.build(registries));
        helper.assertValueEqual(recipe.fluidInputRequirements().size(), 1, "Replacement input count");
        var input = recipe.fluidInputRequirements().getFirst().stack();
        helper.assertTrue(input.getFluid() == Fluids.LAVA && input.getAmount() == 250, "Replacement fluid and amount");
        helper.assertTrue(recipe.fluidOutputRequirements().isEmpty(), "Only the explicit resource supplies fluid rows");
        helper.succeed();
    }

    @GameTest(template = "empty16")
    public static void java_and_kubejs_publish_equivalent_recipes(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.adapter.kubejsSmoke")) {
            helper.succeed();
            return;
        }
        var server = helper.getLevel().getServer();
        var data = MachineRecipeService
                .definition(server, ResourceLocation.parse("mmcece:mmcece/test_missing_resource_energy")).orElseThrow();
        for (var id : List.of(JAVA_ID, ResourceLocation.parse("typed_test:kjs"))) {
            var definition = MachineRecipeService.definition(server, id).orElseThrow();
            helper.assertTrue(data.sameDefinition(definition), "Different compiled values for " + id);
            helper.assertTrue(
                    server.getRecipeManager().byKey(id).orElseThrow().value() == definition,
                    "Manager and execution catalog published different recipes for " + id);
        }
        helper.succeed();
    }
}
