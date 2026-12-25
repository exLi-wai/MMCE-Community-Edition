package com.lw.modularmachine.gametest;

import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.IngredientArrayData;
import com.lw.modularmachine.api.recipe.ItemAllocationMode;
import com.lw.modularmachine.api.recipe.ItemInputMatcher;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeModifier;
import com.lw.modularmachine.api.recipe.RecipeRunStatus;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterContext;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterImport;
import com.lw.modularmachine.api.recipe.adapter.RecipeAdapterTags;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeService;
import com.lw.modularmachine.machine.recipe.adapter.builtin.SmeltingRecipeAdapter;
import com.lw.modularmachine.machine.recipe.adapter.definition.RecipeAdapterScriptSources;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CookingBookCategory;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.neoforged.neoforge.common.crafting.CompoundIngredient;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import io.netty.buffer.Unpooled;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@GameTestHolder("mmcece_adapter")
@PrefixGameTestTemplate(false)
public final class RecipeAdapterGameTests {

    private static volatile boolean expandedSourceTag;

    public static boolean expandedSourceTag() {
        return expandedSourceTag;
    }

    public static String taggedImportId() {
        var source = ResourceLocation.parse("mmcece_test:smelt_tag");
        var settings = new RecipeAdapterImport(
                "grouped_sources",
                SmeltingRecipeAdapter.ID,
                List.of(source),
                false,
                0,
                0,
                0);
        var machine = ResourceLocation.parse("mmcece:test_missing_resource_ports");
        return new RecipeAdapterContext(machine, settings, RegistryAccess.EMPTY, List.of(), new RecipeAdapterTags(Map.of()))
                .importedId(source, "").toString();
    }

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void absent_energy_component_registers_without_paying_start_inputs(GameTestHelper helper) {
        var machine = ResourceLocation.fromNamespaceAndPath("mmcece", "test_missing_resource_ports");
        var recipe = ResourceLocation.fromNamespaceAndPath("mmcece", "mmcece/test_missing_resource_energy");
        helper.assertTrue(
                MachineRecipeService.definition(helper.getLevel().getServer(), recipe).isPresent(),
                "Positive-energy recipe must register without a declared energy input component");
        var origin = helper.absolutePos(new BlockPos(8, 3, 8));
        var inputPosition = origin.offset(-1, 0, 1);
        var outputPosition = origin.offset(1, 0, 1);
        helper.getLevel().setBlockAndUpdate(
                origin,
                MachineControllerBlock
                        .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        helper.getLevel().setBlockAndUpdate(
                inputPosition,
                MachineRegistries.HATCHES.get("item_input_bus_normal").get().defaultBlockState());
        helper.getLevel().setBlockAndUpdate(
                outputPosition,
                MachineRegistries.HATCHES.get("item_output_bus_normal").get().defaultBlockState());
        var controller = (MachineControllerBlockEntity) helper.getLevel().getBlockEntity(origin);
        var input = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(inputPosition);
        var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(outputPosition);
        controller.bindMachine(machine);
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT));
        for (int attempt = 0; attempt < 200 && !controller.canCommitProduction(); attempt++) {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
        }
        helper.succeedWhen(() -> {
            StructureService.advance(helper.getLevel(), 512, 64, 50_000_000L);
            helper.assertTrue(controller.canCommitProduction(), "Missing-resource fixture must be structurally confirmed");
            controller.serverTick();
            helper.assertTrue(
                    controller.recipeRunStatus() == RecipeRunStatus.MISSING_ENERGY_INPUT,
                    "Controller must report the absent energy input component: " + controller.recipeRunStatus());
            helper.assertTrue(
                    controller.runningRecipe().isEmpty(),
                    "Missing component must not create a paid run with frozen incomplete bindings");
            helper.assertTrue(
                    input.resources().inventory().getStackInSlot(0).is(Items.DIRT) && input.resources().inventory().getStackInSlot(0).getCount() == 1,
                    "Missing energy component consumed startup dirt");
            for (int slot = 0; slot < output.resources().inventory().getSlots(); slot++) {
                helper.assertTrue(
                        output.resources().inventory().getStackInSlot(slot).isEmpty(),
                        "Missing energy component produced output");
            }
        });
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void vanilla_smelting_or_and_staged_tags_are_preserved(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var registries = server.registryAccess();
        var sourceId = ResourceLocation.withDefaultNamespace("gold_nugget_from_smelting");
        var source = server.getRecipeManager().byKey(sourceId).orElseThrow();
        var adapter = new SmeltingRecipeAdapter();
        var machine = ResourceLocation.fromNamespaceAndPath("mmcece", "adapter_smoke");
        var settings = new RecipeAdapterImport("smoke", SmeltingRecipeAdapter.ID, List.of(sourceId), false, 0, 32, 0);
        var gold = adapter.adapt(
                new RecipeAdapterContext(machine, settings, registries, List.of(source), RecipeAdapterTags.from(registries)));
        var expected = Set.of(
                "golden_pickaxe",
                "golden_shovel",
                "golden_axe",
                "golden_hoe",
                "golden_sword",
                "golden_helmet",
                "golden_chestplate",
                "golden_leggings",
                "golden_boots",
                "golden_horse_armor");
        var goldInputs = sourceChoices(helper, gold, registries);
        helper.assertTrue(
                goldInputs.equals(expected.stream().map(item -> "minecraft:" + item).collect(Collectors.toSet())),
                "Vanilla gold recycling must retain all ten ordinary OR inputs");
        for (var builder : gold) {
            var output = MachineRecipeCompiler.compile(builder.build(registries)).outputs().getFirst();
            helper.assertTrue(
                    output.ingredientStack().is(Items.GOLD_NUGGET) && output.amount() == 1,
                    "Gold recycling output must remain one nugget");
        }
        var vanilla = new ArrayList<RecipeHolder<?>>();
        server.getRecipeManager().getAllRecipesFor(RecipeType.SMELTING).stream()
                .filter(recipe -> recipe.id().getNamespace().equals("minecraft")).forEach(vanilla::add);
        adapter.adapt(
                new RecipeAdapterContext(
                        machine,
                        new RecipeAdapterImport("all", SmeltingRecipeAdapter.ID, List.of(), true, 0, 0, 0),
                        registries,
                        vanilla,
                        RecipeAdapterTags.from(registries)));

        var tagId = ResourceLocation.fromNamespaceAndPath("mmcece", "adapter_unbound_tag");
        var tagged = Ingredient.of(TagKey.create(Registries.ITEM, tagId));
        var inner = new Ingredient(new CompoundIngredient(List.of(tagged, Ingredient.of(Items.IRON_ORE))));
        var outer = new Ingredient(new CompoundIngredient(List.of(inner, Ingredient.of(Items.IRON_ORE))));
        var nestedId = ResourceLocation.fromNamespaceAndPath("mmcece", "adapter_nested_or");
        var nested = new RecipeHolder<>(
                nestedId,
                new SmeltingRecipe("", CookingBookCategory.MISC, outer, new ItemStack(Items.IRON_INGOT), 0, 200));
        var nestedSettings = new RecipeAdapterImport("nested", SmeltingRecipeAdapter.ID, List.of(nestedId), false, 0, 0, 0);
        var tags = new RecipeAdapterTags(Map.of(tagId, List.of(Items.IRON_ORE, Items.DEEPSLATE_IRON_ORE)));
        var expanded = adapter.adapt(new RecipeAdapterContext(machine, nestedSettings, registries, List.of(nested), tags));
        helper.assertTrue(
                sourceChoices(helper, expanded, registries)
                        .equals(Set.of("minecraft:iron_ore", "minecraft:deepslate_iron_ore")),
                "Nested OR must use staged tag members and deduplicate repeated item leaves");
        var empty = adapter.adapt(
                new RecipeAdapterContext(
                        machine,
                        nestedSettings,
                        registries,
                        List.of(nested),
                        new RecipeAdapterTags(Map.of())));
        helper.assertTrue(
                sourceChoices(helper, empty, registries).equals(Set.of("minecraft:iron_ore")),
                "Empty staged tag must add no BARRIER or stale member to an OR");
        helper.assertValueEqual(
                expanded.getFirst().id(),
                empty.getFirst().id(),
                "Compound source keeps its ID with one remaining member");
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "mmcece_adapter_source_reload", timeoutTicks = 600)
    public static void tagged_smelting_source_keeps_its_recipe_id_across_reload(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.adapter.kubejsSmoke")) {
            helper.succeed();
            return;
        }
        var server = helper.getLevel().getServer();
        var machine = ResourceLocation.parse("mmcece:test_missing_resource_ports");
        var declaration = RecipeAdapterScriptSources.snapshot().imports().get(machine).stream()
                .filter(value -> value.id().equals("grouped_sources")).findFirst().orElseThrow();
        var context = new RecipeAdapterContext(machine, declaration, server.registryAccess(), List.of());
        var tagRecipe = context.importedId(ResourceLocation.parse("mmcece_test:smelt_tag"), "");
        var itemRecipe = context.importedId(ResourceLocation.parse("mmcece_test:smelt_brick"), "minecraft:brick");
        assertPublishedSources(helper, tagRecipe, itemRecipe, Set.of("minecraft:brick"));
        expandedSourceTag = true;
        server.reloadResources(server.getPackRepository().getSelectedIds())
                .whenComplete((ignored, failure) -> server.execute(() -> helper.runAfterDelay(1, () -> {
                    try {
                        if (failure != null) {
                            helper.fail("Smelting source reload failed: " + failure);
                            return;
                        }
                        assertPublishedSources(helper, tagRecipe, itemRecipe, Set.of("minecraft:brick", "minecraft:feather"));
                        helper.succeed();
                    } finally {
                        expandedSourceTag = false;
                    }
                })));
    }

    @GameTest(template = "empty16")
    public static void large_smelting_tag_retains_all_members_in_declaration_and_network(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var machine = ResourceLocation.parse("mmcece:adapter_smoke");
        var id = ResourceLocation.parse("mmcece_test:large_tag_source");
        var tag = TagKey.create(Registries.ITEM, ResourceLocation.parse("mmcece_test:large_source_tag"));
        var members = BuiltInRegistries.ITEM.stream().filter(item -> item != Items.AIR).limit(350).toList();
        var expected = members.stream().map(item -> BuiltInRegistries.ITEM.getKey(item).toString())
                .collect(Collectors.toSet());
        helper.assertValueEqual(expected.size(), 350, "Large source fixture must exceed the old alternative limit");
        var settings = new RecipeAdapterImport("large", SmeltingRecipeAdapter.ID, List.of(id), false, 0, 0, 0);
        var holder = new RecipeHolder<>(
                id,
                new SmeltingRecipe("", CookingBookCategory.MISC, Ingredient.of(tag), new ItemStack(Items.IRON_INGOT), 0, 20));
        var context = new RecipeAdapterContext(
                machine,
                settings,
                registries,
                List.of(holder),
                new RecipeAdapterTags(Map.of(tag.location(), members)));
        var recipes = new SmeltingRecipeAdapter().adapt(context);
        helper.assertValueEqual(recipes.size(), 1, "One native large tag recipe");
        var source = recipes.getFirst().build(registries);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipe.STREAM_CODEC.encode(buffer, MachineRecipeCompiler.compile(source));
            var synced = MachineRecipe.STREAM_CODEC.decode(buffer);
            for (var arrays : List.of(source.ingredientArrays(), synced.ingredientArrays())) {
                helper.assertValueEqual(arrays.inputs().size(), 1, "Each representation retains one group");
                var choice = arrays.inputs().getFirst().alternatives().getFirst();
                helper.assertTrue(
                        choice.itemMatcher() instanceof ItemInputMatcher.Tag,
                        "Large source must retain its symbolic tag identity");
                var matcher = (ItemInputMatcher.Tag) choice.itemMatcher();
                helper.assertValueEqual(matcher.id(), tag.location(), "Large source tag identity");
                helper.assertValueEqual(matcher.members().size(), 350, "All resolved tag members are encoded");
                helper.assertValueEqual(
                        sourceChoices(helper, arrays.inputs().getFirst()),
                        expected,
                        "All 350 source tag members");
            }
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    private static void assertPublishedSources(GameTestHelper helper, ResourceLocation tagId, ResourceLocation itemId, Set<String> members) {
        var manager = helper.getLevel().getRecipeManager();
        var upstream = ResourceLocation.parse("mmcece:test_missing_resource_ports");
        var target = ResourceLocation.parse("mmcece:test_fluid_row_routes");
        var recipes = manager.getRecipes().stream()
                .filter(
                        holder -> holder.value() instanceof MachineRecipe recipe && holder.id().getPath().startsWith("mmcece/adapted/") && recipe.machineId().equals(upstream) && recipe.outputs().getFirst().ingredientStack().is(Items.AMETHYST_SHARD))
                .collect(Collectors.toMap(RecipeHolder::id, holder -> (MachineRecipe) holder.value()));
        helper.assertValueEqual(
                recipes.keySet(),
                Set.of(tagId, itemId),
                "Exactly one stable native recipe per smelting source");
        var tag = recipes.get(tagId);
        helper.assertValueEqual(tag.duration(), 29, "Tagged source duration");
        helper.assertValueEqual(recipes.get(itemId).duration(), 37, "Separate plain item source duration");
        helper.assertValueEqual(tag.ingredientArrays().inputs().size(), 1, "Only the source produces an OR group");
        helper.assertValueEqual(
                sourceChoices(helper, tag.ingredientArrays().inputs().getFirst()),
                members,
                "Current source tag members");
        helper.assertValueEqual(tag.inputs().size(), 1, "Extra fixed input stays separate from alternatives");
        var extra = tag.inputs().getFirst();
        helper.assertTrue(
                extra.ingredientStack().is(Items.FLINT) && extra.amount() == 2,
                "Adapter keeps its added flint cost");
        var copies = manager.getRecipes().stream().map(RecipeHolder::value)
                .filter(
                        value -> value instanceof MachineRecipe candidate && candidate.machineId().equals(target) && candidate.outputs().stream().anyMatch(output -> output.ingredientStack().is(Items.AMETHYST_SHARD)))
                .map(MachineRecipe.class::cast).toList();
        helper.assertValueEqual(copies.size(), 1, "Downstream copies only the tagged source");
        var copy = copies.getFirst();
        var copiedGroup = copy.ingredientArrays().inputs().getFirst();
        helper.assertValueEqual(sourceChoices(helper, copiedGroup), members, "Copy retains current source tag choices");
        helper.assertTrue(copiedGroup.parallelUnaffected(), "Downstream source row zero must affect the tag group");
        helper.assertValueEqual(copy.inputs(), tag.inputs(), "Downstream fixed flag leaves extra flint unchanged");
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void crt_named_kubejs_adapter_builders_publish_only_built_declarations(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.adapter.kubejsSmoke")) {
            helper.succeed();
            return;
        }
        var machine = ResourceLocation.fromNamespaceAndPath("mmcece", "test_missing_resource_ports");
        var declarations = RecipeAdapterScriptSources.snapshot().imports().getOrDefault(machine, List.of());
        helper.assertTrue(
                declarations.stream().noneMatch(declaration -> declaration.id().equals("not_built")),
                "A KubeJS adapter builder without build() must not publish a declaration");
        var declaration = declarations.stream().filter(value -> value.id().equals("crt_naming_smoke")).findFirst()
                .orElse(null);
        helper.assertTrue(declaration != null, "The real KubeJS register/create/build script did not publish its adapter");
        var source = ResourceLocation.withDefaultNamespace("iron_ingot_from_smelting_iron_ore");
        helper.assertTrue(
                declaration.adapter().equals(ResourceLocation.withDefaultNamespace("furnace")) && declaration.energyPerTick() == 32 && declaration.duration() == 20 && declaration.priority() == 5 && !declaration.allRecipes() && declaration.recipes().equals(List.of(source)),
                "CRT-named KubeJS setter chain or source array conversion changed its values");
        var server = helper.getLevel().getServer();
        var holder = server.getRecipeManager().byKey(source).orElseThrow();
        var context = new RecipeAdapterContext(
                machine,
                declaration,
                server.registryAccess(),
                List.of(holder),
                RecipeAdapterTags.from(server.registryAccess()));
        var imported = context.builder(source, "minecraft:iron_ore", 200).id();
        var recipe = MachineRecipeService.definition(server, imported).orElse(null);
        helper.assertTrue(recipe != null, "The KubeJS declaration did not generate a registered native recipe");
        helper.assertTrue(
                recipe.machineId().equals(machine) && recipe.energyPerTick() == 32 && recipe.duration() == 20 && recipe.priority() == 5,
                "The native recipe did not retain accumulated energy or configured duration/priority");
        var fluidMachine = ResourceLocation.parse("mmcece:test_fluid_row_routes");
        var probe = RecipeAdapterScriptSources.snapshot().imports().get(fluidMachine).stream()
                .filter(value -> value.id().equals("selector_probe")).findFirst().orElseThrow();
        var fluidContext = new RecipeAdapterContext(
                fluidMachine,
                probe,
                server.registryAccess(),
                List.of(holder),
                RecipeAdapterTags.from(server.registryAccess()));
        var fluidImport = fluidContext.builder(source, "minecraft:iron_ore", 200).id();
        assertFluidRowSelectors(helper, MachineRecipeService.definition(server, fluidImport).orElseThrow());
        helper.succeed();
    }

    private static void assertFluidRowSelectors(GameTestHelper helper, MachineRecipe recipe) {
        var inputs = recipe.fluidInputRequirements().stream().map(row -> row.selector(recipe.selectors().fluidInput()))
                .toList();
        var outputs = recipe.fluidOutputRequirements().stream().map(row -> row.selector(recipe.selectors().fluidOutput()))
                .toList();
        var triggers = recipe.triggeredResources().rows();
        helper.assertValueEqual(inputs, List.of("feed", "", "hot"), "Fluid input row selectors");
        helper.assertValueEqual(outputs, List.of("return"), "Fluid completion row selector");
        helper.assertTrue(
                triggers.size() == 2 && triggers.stream().anyMatch(row -> row.tick() == 2 && row.selector().equals("drain")) && triggers.stream().anyMatch(row -> row.tick() == 3 && row.selector().isEmpty()),
                "Triggered fluids must retain their own effective selector");
    }

    @GameTest(template = "empty16", timeoutTicks = 100)
    public static void crt_named_kubejs_recipe_builder_preserves_id_rows_and_last_requirement_settings(GameTestHelper helper) {
        if (!Boolean.getBoolean("mmcece.adapter.kubejsSmoke")) {
            helper.succeed();
            return;
        }
        var server = helper.getLevel().getServer();
        var recipeId = ResourceLocation.fromNamespaceAndPath("kubejs", "builder_smoke/iron_to_gold");
        var recipe = MachineRecipeService.definition(server, recipeId).orElse(null);
        helper.assertTrue(recipe != null, "The real KubeJS RecipeBuilder script did not publish its exact requested ID");
        helper.assertTrue(
                recipe.machineId().equals(ResourceLocation.fromNamespaceAndPath("mmcece", "test_missing_resource_ports")) && recipe.duration() == 100 && !recipe.parallelized(),
                "RecipeBuilder changed its machine, processing time or parallelized setting");
        helper.assertTrue(
                recipe.inputs().size() == 1 && recipe.outputs().size() == 1,
                "RecipeBuilder did not preserve its single input and output rows");
        var input = recipe.inputs().getFirst();
        var output = recipe.outputs().getFirst();
        helper.assertTrue(
                input.amount() == 2 && input.chance() == 1 && input.selector().isEmpty() && !input.ignoresComponents() && ItemStack.isSameItemSameComponents(input.displayStack(), new ItemStack(Items.IRON_INGOT)),
                "Counted input or default exact components changed; last output settings must not affect the input");
        helper.assertTrue(
                output.amount() == 1 && output.chance() == 0.5 && output.selector().equals("gold_out") && !output.ignoresComponents() && ItemStack.isSameItemSameComponents(output.displayStack(), new ItemStack(Items.GOLD_INGOT)),
                "RecipeBuilder changed its output components, chance, selector or amount");
        helper.assertTrue(
                server.getRecipeManager().byKey(recipeId).isPresent(),
                "RecipeBuilder did not keep the user KubeJS recipe ID in the actual manager");
        var zeroTrigger = MachineRecipeService
                .definition(server, ResourceLocation.parse("kubejs:builder_smoke/zero_trigger_preview")).orElseThrow();
        helper.assertTrue(
                zeroTrigger.triggeredResources().isEmpty() && zeroTrigger.outputs().getFirst().displayStack().is(Items.DIAMOND),
                "A zero trigger must keep the completion row and its preview");
        var itemArguments = MachineRecipeService
                .definition(server, ResourceLocation.parse("kubejs:builder_smoke/item_argument_types")).orElseThrow();
        var fluids = MachineRecipeService
                .definition(server, ResourceLocation.parse("kubejs:builder_smoke/fluid_row_selectors")).orElseThrow();
        assertFluidRowSelectors(helper, fluids);
        var triggered = MachineRecipeService
                .definition(server, ResourceLocation.parse("kubejs:builder_smoke/trigger_only_fluids")).orElseThrow();
        helper.assertTrue(
                triggered.fluidInputRequirements().isEmpty() && triggered.fluidOutputRequirements().isEmpty(),
                "All fluid rows should be scheduled at their trigger ticks");
        var rows = triggered.triggeredResources().rows();
        helper.assertTrue(
                rows.size() == 2 && rows.stream().anyMatch(
                        row -> row.io() == RecipeModifier.Io.INPUT && row.tick() == 4 && row.amount() == 15 && row.selector().equals("feed")) && rows.stream().anyMatch(
                                row -> row.io() == RecipeModifier.Io.OUTPUT && row.tick() == 9 && row.amount() == 25 && row.selector().isEmpty()),
                "Trigger-only fluid inputs and outputs must retain their progress, amount and effective selector");
        var groups = itemArguments.ingredientArrays().inputs();
        helper.assertTrue(
                groups.size() == 2 && groups.getFirst().alternatives().size() > 1 && groups.getFirst().alternatives().getFirst().amount() == 2 && groups.getLast().alternatives().getFirst().amount() == 3,
                "A tag and a native ingredient must retain their alternatives and explicit amounts");
        helper.assertTrue(
                itemArguments.outputs().getFirst().amount() == 9_007_199_254_740_993L,
                "An ItemStack must keep its exact decimal-string amount");
        helper.assertTrue(
                MachineRecipeService
                        .definition(server, ResourceLocation.fromNamespaceAndPath("kubejs", "mmcece/builder_smoke/iron_to_gold"))
                        .isEmpty(),
                "RecipeBuilder must not replace the requested ID with its internal serialization prefix");
        for (var id : List
                .of("mmcece:builder_short_id", "my_pack:gold", "minecraft:builder_gold", "mmcece:mmcece/builder_gold")) {
            var requestedId = ResourceLocation.parse(id);
            var custom = MachineRecipeService.definition(server, requestedId).orElse(null);
            helper.assertTrue(
                    custom != null && custom.duration() == 80 && server.getRecipeManager().byKey(requestedId).isPresent(),
                    "RecipeBuilder did not publish the custom or default namespace ID unchanged: " + id);
        }
        helper.succeed();
    }

    private static Set<String> sourceChoices(GameTestHelper helper, List<MachineRecipeBuilder> recipes, HolderLookup.Provider registries) {
        helper.assertValueEqual(recipes.size(), 1, "One native recipe per source");
        var groups = recipes.getFirst().build(registries).ingredientArrays().inputs();
        helper.assertValueEqual(groups.size(), 1, "One source OR group");
        return sourceChoices(helper, groups.getFirst());
    }

    private static Set<String> sourceChoices(GameTestHelper helper, IngredientArrayData.Group group) {
        helper.assertFalse(group.optional(), "Furnace source must be required");
        var alternatives = group.alternatives();
        helper.assertValueEqual(alternatives.size(), 1, "One symbolic matcher retains the source OR condition");
        var choice = alternatives.getFirst();
        helper.assertTrue(
                choice.resource().equals("item") && choice.match().equals("item") && choice.amount() == 1 && choice.chance() == 1 && group.chance() == 1 && choice.allocation().effective(false) == ItemAllocationMode.MIXED,
                "Furnace source retains one required item with ordinary mixed allocation");
        var matcher = choice.itemMatcher();
        if (matcher instanceof ItemInputMatcher.AnyOf union) {
            helper.assertValueEqual(
                    (long) union.values().size(),
                    union.values().stream().distinct().count(),
                    "Repeated source OR leaves are deduplicated");
            helper.assertTrue(
                    union.values().stream().noneMatch(value -> value instanceof ItemInputMatcher.AnyOf),
                    "Nested source OR leaves are flattened");
        }
        var ids = matcher.candidates().stream().map(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())
                .collect(Collectors.toSet());
        for (var item : BuiltInRegistries.ITEM) {
            var id = BuiltInRegistries.ITEM.getKey(item).toString();
            var stack = new ItemStack(item);
            if (!stack.isEmpty()) {
                stack.set(DataComponents.CUSTOM_NAME, Component.literal("smelting source component probe"));
                helper.assertValueEqual(
                        matcher.matches(stack),
                        ids.contains(id),
                        "Source matcher membership and component-insensitive matching for " + id);
            }
        }
        helper.assertFalse(matcher.matches(ItemStack.EMPTY), "Furnace source must not match an empty stack");
        return ids;
    }
}
