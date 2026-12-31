package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.MachineHatchBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.RecipeTestDefinitions;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.lw.modularmachine.machine.recipe.search.CompiledRecipeSet;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredHatch;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;

import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.lw.modularmachine.gametest.HatchStorageFixtures.setFluid;
import static com.lw.modularmachine.machine.component.HatchMenuFixtures.menuSlots;

/**
 * Focused physical-payment, selector persistence and parallel admission
 * regressions.
 */
@GameTestHolder("mmcece_resource_regression")
@PrefixGameTestTemplate(false)
public final class RecipeResourceRegressionGameTests {

    private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
    private static final int[][] OFFSETS = { { -1, 0, 1 }, { 1, 0, 1 }, { 0, 1, 1 }, { 0, -1, 1 }, { -1, 1, 1 }, { 1, -1, 1 } };
    private static final String[] HATCHES = { "item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
            "fluid_output_hatch_normal", "energy_input_hatch_normal", "energy_output_hatch_normal" };

    private RecipeResourceRegressionGameTests() {}

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factory_output_capture_reuses_only_current_role_sets(GameTestHelper helper) {
        var owner = build(helper, true).owner();
        var item = new RequiredHatch(HatchKind.ITEM_OUTPUT, "");
        var fluid = new RequiredHatch(HatchKind.FLUID_OUTPUT, "");
        var output = (MachineHatchBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(1, 0, 1));
        output.resources().inventory().setStackInSlot(0, new ItemStack(Items.STICK));
        var roles = new HashSet<>(Set.of(item));
        var original = requireOutputCapture(helper, owner, roles, "initial item-only capture");
        roles.add(fluid);
        var combined = requireOutputCapture(helper, owner, roles, "combined item/fluid capture");
        helper.assertTrue(
                combined != original && combined.hatches().stream().anyMatch(p -> p.kind() == HatchKind.FLUID_OUTPUT),
                "Changing a caller-owned role set changed the cached item-only view");
        helper.assertTrue(
                requireOutputCapture(helper, owner, Set.of(item), "equal-role item capture") == original,
                "Equal output roles rebuilt an unchanged same-tick capture");
        var all = requireOutputCapture(helper, owner, null, "unfiltered output capture");
        helper.assertTrue(
                all != original && all == RecipeExecutionTicket.captureOutputs(owner).orElseThrow(),
                "Unfiltered output capture reused the item-only view");
        long revision = output.resources().resourceRevision();
        menuSlots(output.resources()).getStackInSlot(0).grow(1);
        helper.assertTrue(
                output.resources().resourceRevision() == revision,
                "Fixture did not exercise an unstamped slot edit");
        var updated = requireOutputCapture(helper, owner, Set.of(item), "updated item capture");
        helper.assertTrue(
                updated != original && updated.hatches().getFirst().itemAmount(0) == 2,
                "Reusing a filtered output capture ignored a live slot edit");
        helper.runAfterDelay(1, () -> {
            var serverLevel = (ServerLevel) owner.structureLevel();
            for (int attempt = 0; attempt < 200; attempt++) {
                var registration = owner.structureRegistration();
                if (registration != null && registration.canCommit(serverLevel)) {
                    break;
                }
                StructureService.advance(serverLevel, 512, 64, 50_000_000L);
            }
            var later = requireOutputCapture(helper, owner, Set.of(item), "next-tick item capture");
            helper.assertTrue(
                    later != updated && later.hatches().getFirst().itemAmount(0) == 2,
                    "Filtered output capture crossed the server tick boundary");
            helper.succeed();
        });
    }

    private static RecipeExecutionTicket requireOutputCapture(GameTestHelper helper, StructureService.StructureSubject owner, Set<RequiredHatch> roles, String phase) {
        var serverLevel = (ServerLevel) owner.structureLevel();
        var registration = owner.structureRegistration();
        helper.assertTrue(
                registration != null && registration.canCommit(serverLevel),
                "Machine structure lost commit authority during " + phase + (registration == null ? " (registration missing)" : " (state=" + registration.verifier
                        .state() + ", failure=" + registration.verifier.failure() + ", failedIndex=" +
                        registration.verifier
                                .failurePosition() +
                        ", revision=" + registration.verifier.revision() + ", generation=" + registration
                                .generation() +
                        ", attached=" + (owner
                                .structureRegistration() == registration) +
                        ", gameTime=" + serverLevel.getGameTime() + ")"));
        var capture = RecipeResourceCapture.captureOutputs(owner, roles);
        helper.assertTrue(capture.isPresent(), "Output capture unexpectedly unavailable during " + phase);
        return capture.orElseThrow();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void same_tick_factory_search_reuses_and_revalidates_physical_hatches(GameTestHelper helper) {
        var owner = build(helper, true).owner();
        var first = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        var second = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        helper.assertTrue(first.hatches() == second.hatches(), "Two searches rebuilt an unchanged physical port list");
        helper.assertTrue(!first.sharesCapture(second), "Separate searches shared commit authority");
        var independent = RecipeExecutionTicket.capture(owner).orElseThrow();
        helper.assertTrue(first.hatches() != independent.hatches(), "An independent full capture reused the search ticket");

        var input = input(helper, first);
        long revision = input.resources().resourceRevision();
        menuSlots(input.resources()).getStackInSlot(0).set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
        helper.assertTrue(
                revision == input.resources().resourceRevision(),
                "Fixture did not exercise an unstamped component edit");
        helper.assertTrue(!first.dependenciesCurrent(), "Old input proof survived an in-place component edit");
        var updated = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        var itemHatch = updated.hatches().stream().filter(hatch -> hatch.identity() == input).findFirst().orElseThrow();
        helper.assertTrue(
                Component.literal("changed").equals(itemHatch.items().getFirst().get(DataComponents.CUSTOM_NAME)),
                "A same-tick search returned stale item components");

        helper.assertTrue(
                input.inputGroup().configureInputGroup(1, input.inputGroup().revision()),
                "Could not isolate the edited input");
        var regrouped = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
        helper.assertTrue(
                regrouped.hatches().stream().noneMatch(hatch -> hatch.identity() == input) && regrouped.withInputGroup(1).hatches().stream().anyMatch(hatch -> hatch.identity() == input),
                "The cached shared group retained a reassigned port");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void later_group_can_win_and_rejections_are_local_to_each_group(GameTestHelper helper) {
        var ticket = build(helper, false);
        var items = input(helper, ticket);
        helper.assertTrue(
                items.inputGroup().configureInputGroup(1, items.inputGroup().revision()),
                "Could not isolate the dirt input");
        var fluid = (MachineHatchBlockEntity) helper.getLevel()
                .getBlockEntity(ticket.owner().structurePosition().offset(0, 1, 1));
        helper.assertTrue(
                fluid.inputGroup().number() == InputGroup.SHARED,
                "Fixture needs a shared water input");
        setFluid(fluid.resources(), new FluidStack(Fluids.WATER, 100));

        var itemId = ResourceLocation.parse("mmcece:a_group_dirt");
        var fluidId = ResourceLocation.parse("mmcece:z_shared_water");
        var itemRecipe = decode(helper, root());
        var fluidSource = root();
        fluidSource.add("inputs", JsonParser.parseString("[]"));
        fluidSource.add("fluid_inputs", JsonParser.parseString("[{\"id\":\"minecraft:water\",\"amount\":100}]"));
        var fluidRecipe = decode(helper, fluidSource);
        var registries = helper.getLevel().registryAccess();
        var catalog = RecipeCatalog.fromDefinitions(
                MACHINE,
                List.of(fluidRecipe.compile(fluidId, registries), itemRecipe.compile(itemId, registries)),
                Map.of(fluidId.toString(), fluidRecipe, itemId.toString(), itemRecipe),
                () -> true,
                null,
                List.of());

        var diagnosticTicket = RecipeExecutionTicket.captureForSearch(ticket.owner()).orElseThrow();
        var diagnosticGroups = diagnosticTicket.searchContexts();
        var groupOne = diagnosticGroups.stream().filter(context -> context.inputGroup() == 1).findFirst().orElseThrow();
        helper.assertTrue(
                groupOne.hatches().stream().anyMatch(hatch -> hatch.kind() == HatchKind.ITEM_INPUT && hatch.itemAmount(0) > 0),
                "Group 1 capture did not include its configured dirt input; groups=" + diagnosticGroups.stream()
                        .map(
                                context -> context.inputGroup() + ":" + context.hatches().stream()
                                        .filter(hatch -> hatch.kind() == HatchKind.ITEM_INPUT || hatch.kind() == HatchKind.FLUID_INPUT)
                                        .map(hatch -> hatch.logicalPartId() + "/" + hatch.kind() + "/" + hatch.inputGroup()).toList())
                        .toList());
        helper.assertTrue(
                catalog.recipes().candidates().size() == 2 && catalog.recipes().candidates().get(0).id().equals(itemId.toString()) && catalog.recipes().candidates().get(1).id().equals(fluidId.toString()),
                "Fixture catalog did not order recipes by priority then ID: " + catalog.recipes().candidates().stream()
                        .map(candidate -> candidate.id() + "/" + candidate.priority()).toList());

        var search = RecipeSearch.begin((MachineControllerBlockEntity) ticket.owner(), catalog).orElseThrow();
        var first = search.advance(4096).plan().orElseThrow();
        helper.assertTrue(
                first.recipe().id().equals(itemId.toString()) && first.source().inputGroup() == 1,
                "Earlier recipe ID in group 1 lost to the shared group's first match; got " + first.recipe()
                        .id() + " in group " + first.source().inputGroup());
        items.resources().inventory().setStackInSlot(0, ItemStack.EMPTY);
        helper.assertTrue(search.retrySelectedResources(first), "Could not retry the stale group 1 dirt plan");
        RecipeSearch.Result retried;
        int attempts = 0;
        do {
            retried = search.advance(4096);
            helper.assertTrue(++attempts < 20, "Stale group retry did not make bounded progress");
        } while (retried.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        var second = retried.plan().orElseThrow();
        helper.assertTrue(
                second.recipe().id().equals(fluidId.toString()) && second.source().inputGroup() == InputGroup.SHARED,
                "The previously lower-ranked shared water plan was not promoted after the group 1 proof went stale");
        helper.assertTrue(search.rejectSelected(second), "Could not reject the shared water plan");

        var third = search.advance(4096).plan().orElseThrow();
        helper.assertTrue(
                third.recipe().id().equals(fluidId.toString()) && third.source().inputGroup() == 1,
                "Rejecting shared water also removed the same recipe from group 1");
        helper.assertTrue(search.rejectSelected(third), "Could not reject the group 1 water plan");
        helper.assertTrue(
                search.advance(4096).status() == RecipePlanner.Status.NO_MATCH,
                "An already rejected plan returned");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void paid_fluid_and_item_tickets_check_only_required_contents_and_all_group_routes(GameTestHelper helper) {
        var owner = build(helper, true).owner();
        var items = input(helper, RecipeExecutionTicket.capture(owner).orElseThrow());
        var fluid = RecipeExecutionTicket.captureTickFluids(owner).orElseThrow();
        var item = RecipeExecutionTicket.captureTickItems(owner).orElseThrow();
        helper.assertTrue(
                fluid.hatches().stream().allMatch(hatch -> hatch.kind().resource() == ResourceType.FLUID),
                "Fluid planning captured unrelated contents");
        helper.assertTrue(item.currentForCommit().orElseThrow() == item, "Same-tick commit recaptured the inventory");
        menuSlots(items.resources()).getStackInSlot(0).grow(1);
        helper.assertTrue(item.currentForCommit().isEmpty(), "In-place stack edit escaped same-tick validation");
        helper.assertTrue(RecipeCommitGuard.validate(fluid), "Unrelated item contents invalidated the fluid ticket");
        helper.assertTrue(
                items.inputGroup().configureInputGroup(1, items.inputGroup().revision()),
                "Group edit failed");
        helper.assertTrue(!RecipeCommitGuard.validate(fluid), "Group change escaped the narrow fluid capture");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void selected_payment_witness_rebinds_fresh_slots_and_rejects_changed_views(GameTestHelper helper) {
        var initial = build(helper, false);
        var inventory = input(helper, initial).resources().inventory();
        var iron = new ItemStack(Items.IRON_INGOT, 2);
        iron.set(DataComponents.CUSTOM_NAME, Component.literal("selected iron"));
        var tool = new ItemStack(Items.IRON_PICKAXE);
        tool.set(DataComponents.CUSTOM_NAME, Component.literal("selected tool"));
        inventory.setStackInSlot(0, iron);
        inventory.setStackInSlot(1, tool);
        var original = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
        var source = root();
        source.add("inputs", JsonParser.parseString("""
                [{"stack":{"id":"minecraft:iron_ingot"},"amount":1,"match":"item"},
                 {"stack":{"id":"minecraft:iron_pickaxe"},"amount":1,"match":"item"}]
                """));
        source.add("item_payments", JsonParser.parseString("""
                {"tools":[{"row":1,"durability":2}]}
                """));
        var recipe = decode(helper, source);
        var exact = source.deepCopy();
        exact.getAsJsonArray("inputs").get(1).getAsJsonObject().remove("match");
        helper.assertFalse(RecipeItemPayments.available(original, decode(helper, exact), 1, true),
                "An exact tool row must still reject the named pickaxe");
        var cursor = RecipeItemPayments.beginAllocation(original, recipe, 1, true);
        RecipeItemInputAllocation allocation;
        try {
            helper.assertValueEqual(cursor.advance(0), 0, "Empty work does not initialize the selected payment proof");
            helper.assertValueEqual(cursor.advance(1), 1, "Selected payment setup consumes the owner's work");
            helper.assertFalse(cursor.complete(), "One setup step cannot publish a partial payment allocation");
            cursor.advance(8192);
            helper.assertTrue(cursor.complete(), "Selected joint payment proof completed");
            allocation = cursor.allocation().orElseThrow(() -> new IllegalStateException("Item-only tool row did not match the named pickaxe"));
            helper.assertTrue(allocation.paymentWitness() != null, "Joint proof retains its selected payment witness");
        } finally {
            cursor.close();
        }

        inventory.setStackInSlot(0, iron.copyWithCount(3));
        inventory.setStackInSlot(1, tool.copy());
        var fresh = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
        var changes = new HashMap<String, NonNullList<ItemStack>>();
        helper.assertTrue(
                RecipeItemPayments.apply(fresh, recipe, 1, true, 42, changes, allocation),
                "Selected witness binds the current ticket rather than the original stack counts");
        var replacement = changes.values().iterator().next();
        helper.assertValueEqual(replacement.get(0).getCount(), 3, "Tool preparation preserves the fresh ordinary stack");
        helper.assertValueEqual(replacement.get(1).getDamageValue(), 2, "The detached tool pays two damage");
        helper.assertTrue(
                replacement.get(1).getHoverName().getString().equals("selected tool"),
                "Fresh tool replacement preserves exact components");
        helper
                .assertValueEqual(inventory.getStackInSlot(0).getCount(), 3, "Preparation leaves ordinary inventory unchanged");
        helper.assertValueEqual(inventory.getStackInSlot(1).getDamageValue(), 0, "The live tool is unchanged");

        inventory.setStackInSlot(1, ItemStack.EMPTY);
        changes.clear();
        helper.assertFalse(
                RecipeItemPayments.apply(
                        RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
                        recipe,
                        1,
                        true,
                        42,
                        changes,
                        allocation),
                "A missing tool rejects the old witness");
        helper.assertTrue(changes.isEmpty(), "Reduced tool stock produces no sampled replacements");
        helper.assertTrue(inventory.getStackInSlot(1).isEmpty(), "Rejected proof leaves live stock unchanged");
        inventory.setStackInSlot(1, tool.copy());

        var changedIron = iron.copyWithCount(3);
        changedIron.set(DataComponents.CUSTOM_NAME, Component.literal("different iron"));
        inventory.setStackInSlot(0, changedIron);
        changes.clear();
        helper.assertFalse(
                RecipeItemPayments.apply(
                        RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
                        recipe,
                        1,
                        true,
                        42,
                        changes,
                        allocation),
                "A replacement exact component key cannot reuse the old ordinary allocation");
        helper.assertTrue(changes.isEmpty(), "Rejected ordinary components produce no replacements");

        inventory.setStackInSlot(0, iron.copyWithCount(3));
        var changedTool = tool.copy();
        changedTool.set(DataComponents.CUSTOM_NAME, Component.literal("different tool"));
        inventory.setStackInSlot(1, changedTool);
        helper.assertFalse(
                RecipeItemPayments.apply(
                        RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
                        recipe,
                        1,
                        true,
                        42,
                        changes,
                        allocation),
                "A changed tool component key cannot reuse the selected witness");
        helper.assertTrue(changes.isEmpty(), "Rejected tool components produce no replacements");

        inventory.setStackInSlot(1, tool.copy());
        var wrongSelector = RecipeExecutionTicket.capture(initial.owner()).orElseThrow()
                .forRecipeHatches(Set.of(new RequiredHatch(HatchKind.ITEM_INPUT, "other")));
        helper.assertFalse(
                RecipeItemPayments.apply(wrongSelector, recipe, 1, true, 42, changes, allocation),
                "A ticket without the selected selector view cannot reuse physical addresses");
        helper.assertTrue(changes.isEmpty(), "Rejected selector view produces no replacements");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void start_and_finish_fluid_rows_keep_distinct_selectors_through_the_native_codec(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var water = new FluidStack(Fluids.WATER, 50);
        var defaults = new RecipeSelectors("feed", "waste", "", "coolant");
        var source = MachineRecipeBuilder.create(ResourceLocation.parse("mmcece:mmcece/routed_fluid"), MACHINE, 5)
                .selectors(defaults).fluidInput(water).fluidInput(water, 1, "").fluidInput(water, 1, "rinse").fluidOutput(water)
                .fluidOutput(water, 0.5, "").fluidOutput(water, 1, "steam").fluidPerTickInput(water).build(registries);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            MachineRecipe.STREAM_CODEC.encode(buffer, MachineRecipeCompiler.compile(source));
            var recipe = MachineRecipe.STREAM_CODEC.decode(buffer);
            helper.assertTrue(
                    recipe.fluidInputRequirements().stream().map(row -> row.selector(defaults.fluidInput())).toList()
                            .equals(List.of("feed", "", "rinse")),
                    "Native codec changed startup fluid selectors");
            helper.assertTrue(
                    recipe.fluidOutputRequirements().stream().map(row -> row.selector(defaults.fluidOutput())).toList()
                            .equals(List.of("waste", "", "steam")),
                    "Native codec changed completion fluid selectors");
            helper.assertTrue(
                    recipe.guaranteedFluidOutputRequirements().stream().map(row -> row.selector(defaults.fluidOutput())).toList()
                            .equals(List.of("waste", "steam")),
                    "Guaranteed output declarations lost their selectors or included an optional output");
            helper.assertTrue(
                    recipe.fluidPerTickInputs().getFirst().selector(defaults.fluidPerTick()).equals("coolant"),
                    "An omitted builder selector replaced the tick phase default");
        } finally {
            buffer.release();
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void explicit_empty_fluid_selector_survives_wire_freeze_and_saved_run(GameTestHelper helper) {
        var ticket = build(helper, false);
        var source = root();
        source.add("selectors", JsonParser.parseString("{\"fluid_per_tick\":\"tagged\"}"));
        source.add(
                "fluid_per_tick_inputs",
                JsonParser.parseString("[{\"id\":\"minecraft:water\",\"amount\":10,\"selector\":\"\"}]"));
        var recipe = decode(helper, source);
        var registries = helper.getLevel().registryAccess();
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
        try {
            Recipe.STREAM_CODEC.encode(buffer, recipe);
            recipe = (MachineRecipe) Recipe.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
        helper.assertTrue(
                RecipeResourceRequirements.missing(ticket, recipe).isEmpty(),
                "Explicit empty selector required a tagged hatch");
        var run = FrozenRecipeFactory
                .freeze(ResourceLocation.parse("mmcece:selector_regression"), recipe, 0, registries, ticket.hatches(), -1);
        var restored = FrozenRecipeRun.read(run.save(), registries);
        var definition = restored.save().getCompound("definition");
        var row = definition.getList("fluid_per_tick_inputs", Tag.TAG_COMPOUND).getCompound(0);
        helper.assertTrue(
                row.contains("selector", Tag.TAG_STRING) && row.getString("selector").isEmpty(),
                "Frozen encoding omitted the explicit empty selector");
        var effective = RecipeTriggeredResources.effective(restored, restored.resourceData(registries))
                .get(RecipeResourceDefinitions.FLUID);
        helper.assertTrue(
                effective.perTickInputs().getFirst().selector().isEmpty(),
                "Runtime replaced explicit empty with the phase default");
        source.getAsJsonArray("fluid_per_tick_inputs").get(0).getAsJsonObject().remove("selector");
        var omitted = decode(helper, source);
        helper.assertTrue(
                omitted.fluidPerTickInputs().getFirst().selector("tagged").equals("tagged"),
                "Omitted selector stopped inheriting the phase default");
        helper.assertTrue(
                RecipeResourceRequirements.missing(ticket, omitted).isPresent(),
                "Omitted selector ignored the tagged phase default");
        var encoded = MachineRecipe.CODEC.codec()
                .encodeStart(registries.createSerializationContext(JsonOps.INSTANCE), omitted).getOrThrow().getAsJsonObject();
        helper.assertTrue(
                !encoded.getAsJsonArray("fluid_per_tick_inputs").get(0).getAsJsonObject().has("selector"),
                "Omitted selector became explicitly empty during encoding");
        source.remove("fluid_per_tick_inputs");
        source.add("fluid_per_tick", JsonParser.parseString("{\"id\":\"minecraft:water\",\"amount\":10}"));
        helper.assertTrue(
                decode(helper, source).fluidPerTickInputs().getFirst().selector("tagged").equals("tagged"),
                "Legacy tick input stopped inheriting the phase default");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 80)
    public static void factory_tick_fluids_use_per_run_int_bounds_and_long_batch_totals(GameTestHelper helper) {
        var ticket = build(helper, true);
        var source = root();
        source.add("fluid_per_tick_inputs", JsonParser.parseString("[{\"id\":\"minecraft:water\",\"amount\":1500000000}]"));
        source.add("fluid_per_tick_outputs", JsonParser.parseString("[{\"id\":\"minecraft:lava\",\"amount\":1500000000}]"));
        var recipe = decode(helper, source);
        helper.assertTrue(
                admit(helper, ticket, recipe, false, UpgradeSnapshot.identity(0)) == 2,
                "Independent runs were restricted by aggregate int fluid totals");
        helper.assertTrue(
                admit(helper, ticket, recipe, true, UpgradeSnapshot.identity(0)) == 1,
                "Aggregated fluid stacks exceeded int bounds");
        source.remove("fluid_per_tick_outputs");
        var cheaper = new UpgradeSnapshot(0, 2, 1, 1, 1, 1, 1, 2);
        helper.assertTrue(
                admit(helper, ticket, decode(helper, source), true, cheaper) == 2,
                "Admission used pre-upgrade fluid amounts");
        helper.succeed();
    }

    private static int admit(GameTestHelper helper, RecipeExecutionTicket ticket, MachineRecipe recipe, boolean aggregate, UpgradeSnapshot upgrades) {
        var id = ResourceLocation.parse("mmcece:fluid_admission_regression");
        var candidate = recipe.compile(id, helper.getLevel().registryAccess());
        var catalog = new RecipeCatalog(
                recipe.machineId(),
                new CompiledRecipeSet<>(List.of(candidate)),
                Map.of(),
                Map.of(),
                () -> true,
                null,
                Map.of(id.toString(), recipe),
                List.of());
        var plan = RecipeStartPlan.prepared(ticket, catalog, candidate, List.of(), List.of(), 42, null);
        return new ParallelRecipeAdmission(plan, recipe, 2, aggregate, upgrades).advance(4096);
    }

    @GameTest(template = "empty16", timeoutTicks = 160)
    public static void many_row_payment_witness_freezes_with_owner_work_and_survives_cursor_close(GameTestHelper helper) {
        var original = build(helper, true);
        var inventory = input(helper, original).resources().inventory();
        var pickaxe = new ItemStack(Items.IRON_PICKAXE);
        pickaxe.setDamageValue(10);
        inventory.setStackInSlot(0, pickaxe);
        inventory.setStackInSlot(1, new ItemStack(Items.COAL, 32));
        var ticket = RecipeExecutionTicket.capture(original.owner()).orElseThrow();
        var source = root();
        source.add("inputs", JsonParser.parseString("[]"));
        source.add("item_payments", JsonParser.parseString("{\"tools\":[]}"));
        for (int row = 0; row < 32; row++) {
            source.getAsJsonArray("inputs")
                    .add(JsonParser.parseString("{\"stack\":{\"id\":\"minecraft:iron_pickaxe\"},\"amount\":1}"));
            source.getAsJsonObject("item_payments").getAsJsonArray("tools")
                    .add(JsonParser.parseString("{\"row\":" + row + ",\"durability\":1}"));
        }
        var recipe = decode(helper, source);
        var cursor = RecipeItemPayments.beginAllocation(ticket, recipe, 1, true);
        int visits = 0;
        RecipeItemInputAllocation allocation;
        try {
            helper.assertValueEqual(cursor.advance(0), 0, "Zero work cannot begin a joint witness");
            assertUnpublishedPaymentWitness(helper, cursor);
            while (!cursor.complete()) {
                helper.assertValueEqual(cursor.advance(1), 1, "Every setup, operation and freeze step shares the owner work");
                helper.assertTrue(++visits < 50_000, "Many-row joint allocation must finish within its bounded work");
            }
            allocation = cursor.allocation().orElseThrow();
        } finally {
            cursor.close();
        }
        var witness = allocation.paymentWitness();
        helper.assertTrue(
                witness != null && witness.tools().size() == 32,
                "The completed witness retains all tool rows after its cursor closes");
        for (int row = 0; row < 32; row++) {
            helper.assertTrue(
                    witness.tools().get(row).size() == 1,
                    "Every original row retains exactly its selected physical operation");
        }
        assertPaymentListUnmodifiable(helper, witness.tools(), "tool rows");
        assertPaymentListUnmodifiable(helper, witness.tools().getFirst(), "tool operations");

        for (int remaining : new int[] { 100, 1 }) {
            var partial = RecipeItemPayments.beginAllocation(ticket, recipe, 1, true);
            try {
                for (int visit = 0; visit < visits - remaining; visit++) {
                    helper.assertValueEqual(partial.advance(1), 1, "A partial freeze cannot reopen the work budget");
                }
                helper.assertTrue(!partial.complete(), "A partially frozen witness must remain unpublished");
                helper.assertValueEqual(partial.advance(0), 0, "Zero work cannot finish a partial witness");
                assertUnpublishedPaymentWitness(helper, partial);
            } finally {
                partial.close();
            }
            boolean rejected = false;
            try {
                partial.advance(1);
            } catch (IllegalStateException expected) {
                rejected = true;
            }
            helper.assertTrue(rejected, "A discarded partial freeze cannot resume and publish a witness");
            assertUnpublishedPaymentWitness(helper, partial);
        }

        var fresh = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        var slices = RecipeItemPayments.toolSlices(fresh, recipe, 1, true, allocation).orElseThrow();
        helper.assertTrue(
                slices.size() == 32 && slices.stream().allMatch(slice -> slice.amount() == 1),
                "The frozen selected witness still supplies each exact tool checker slice");
        var changes = new HashMap<String, NonNullList<ItemStack>>();
        helper.assertTrue(
                RecipeItemPayments.apply(fresh, recipe, 1, true, 42, changes, allocation),
                "Fresh preparation accepts the fully frozen witness after partial attempts are discarded");
        var prepared = changes.values().stream().flatMap(List::stream).toList();
        helper.assertTrue(
                prepared.stream().anyMatch(stack -> stack.is(Items.IRON_PICKAXE) && stack.getDamageValue() == 42),
                "The original tool order produces exactly 32 damage");
        helper.assertTrue(
                inventory.getStackInSlot(0).getDamageValue() == 10 && inventory.getStackInSlot(1).getCount() == 32,
                "Freezing, closing, checker preparation and replacements never write live inventory");
        helper.succeed();
    }

    private static void assertUnpublishedPaymentWitness(GameTestHelper helper, RecipeItemPayments.AllocationCursor cursor) {
        boolean rejected = false;
        try {
            cursor.allocation();
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "An incomplete or discarded witness cannot be obtained as an allocation");
    }

    private static void assertPaymentListUnmodifiable(GameTestHelper helper, List<?> values, String description) {
        boolean rejected = false;
        try {
            values.clear();
        } catch (UnsupportedOperationException expected) {
            rejected = true;
        }
        helper.assertTrue(rejected, "Published " + description + " must remain immutable");
    }

    private static JsonObject root() {
        return JsonParser.parseString("""
                {"machine":"mmcece:test_recipe_resources","duration":20,
                 "inputs":[{"stack":{"id":"minecraft:dirt"},"amount":1}],
                 "outputs":[{"stack":{"id":"minecraft:stone"},"amount":1}]}
                """).getAsJsonObject();
    }

    private static MachineRecipe decode(GameTestHelper helper, JsonObject source) {
        return RecipeTestDefinitions.compile(source, helper.getLevel().registryAccess());
    }

    private static MachineHatchBlockEntity input(GameTestHelper helper, RecipeExecutionTicket ticket) {
        return (MachineHatchBlockEntity) helper.getLevel()
                .getBlockEntity(ticket.owner().structurePosition().offset(-1, 0, 1));
    }

    public static void assertMixedIronCheckerSlices(GameTestHelper helper, MachineControllerBlockEntity controller, JsonObject declaration) {
        var json = declaration.deepCopy();
        json.addProperty("machine", MACHINE.toString());
        json.add("item_callbacks", JsonParser.parseString("""
                [{"io":"input","row":0,"checker":"test:ordinary_iron"}]
                """));
        json.getAsJsonArray("ingredient_arrays").get(0).getAsJsonObject().getAsJsonArray("alternatives").get(0)
                .getAsJsonObject().addProperty("checker", "test:group_iron");
        var registries = helper.getLevel().registryAccess();
        var source = MachineRecipeCompiler.compile(RecipeTestDefinitions.decode(json, registries));
        var selected = List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.empty()));
        var resolved = RecipeIngredientArrayResolution.resolve(source, selected, registries);
        var slices = RecipeIngredientArrayResolution
                .checkerSlices(resolved, RecipeExecutionTicket.capture(controller).orElseThrow(), 1).orElseThrow();
        helper.assertValueEqual(slices.size(), 2, "One physical slice per checker");
        for (var slice : slices) {
            if (slice.row() == 0) {
                helper.assertValueEqual(slice.amount(), 2L, "Direct row amount");
                helper.assertValueEqual(slice.item().getHoverName().getString(), "spare", "Direct row physical variant");
            } else {
                helper.assertValueEqual(slice.row(), 1, "Selected group checker row");
                helper.assertValueEqual(slice.amount(), 1L, "Exact selected slice amount");
                helper.assertFalse(slice.item().has(DataComponents.CUSTOM_NAME), "Exact selected slice components");
            }
        }
    }

    public static void assertOptionalDiamondToolPayments(GameTestHelper helper, MachineRecipe withoutDiamond, MachineRecipe withDiamond) {
        var ticket = build(helper, false);
        var inventory = input(helper, ticket).resources().inventory();
        var pickaxe = new ItemStack(Items.IRON_PICKAXE);
        pickaxe.setDamageValue(7);
        inventory.setStackInSlot(0, pickaxe);
        ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
        helper.assertFalse(RecipeItemPayments.available(ticket, withDiamond, 1, true), "Selected diamond is required");
        for (var recipe : List.of(withoutDiamond, withDiamond)) {
            if (recipe == withDiamond) {
                inventory.setStackInSlot(1, new ItemStack(Items.DIAMOND));
                ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
            }
            var changes = new HashMap<String, NonNullList<ItemStack>>();
            helper.assertTrue(RecipeItemPayments.apply(ticket, recipe, 1, true, 42, changes), "Tool payment");
            var paid = changes.values().iterator().next().getFirst();
            helper.assertTrue(paid.is(Items.IRON_PICKAXE) && paid.getDamageValue() == 10, "Three durability paid");
            helper.assertValueEqual(paid.getCount(), 1, "Durability payment preserves the tool count");
            var demands = recipe.compile(ResourceLocation.parse("test:tool"), helper.getLevel().registryAccess()).inputs();
            helper.assertValueEqual(demands.size(), recipe == withDiamond ? 1 : 0, "Ordinary item deductions");
            if (recipe == withDiamond) {
                var key = demands.getFirst().key();
                var namedDiamond = new ItemStack(Items.DIAMOND);
                namedDiamond.set(DataComponents.CUSTOM_NAME, Component.literal("different catalyst"));
                helper.assertTrue(
                        key.matches(new ItemStack(Items.DIAMOND)) && !key.matches(namedDiamond) && !key.matches(pickaxe),
                        "Only exact diamond is consumed as an ordinary item");
                var candidate = recipe.compile(ResourceLocation.parse("test:tool"), helper.getLevel().registryAccess());
                var proof = RecipeItemPayments.beginBatchAllocation(ticket, candidate, recipe, 1, true, null);
                proof.advance(8192);
                helper.assertTrue(proof.complete(), "Joint tool and catalyst proof completed");
                var deductions = proof.allocation().orElseThrow().deductions(new long[] { 1 });
                helper.assertTrue(
                        deductions.size() == 1 && deductions.getFirst().slot().slot() == 1 && deductions.getFirst().count() == 1 && !deductions.getFirst().key().logicalMatcher() && deductions.getFirst().key().matches(new ItemStack(Items.DIAMOND)),
                        "Joint proof converts the catalyst matcher into one exact physical diamond debit");
            }
        }
    }

    public static RecipeExecutionTicket build(GameTestHelper helper, boolean factory) {
        return build(helper, factory, MACHINE);
    }

    public static RecipeExecutionTicket build(GameTestHelper helper, boolean factory, ResourceLocation machine) {
        var level = helper.getLevel();
        var origin = helper.absolutePos(new BlockPos(7, 5, 7));
        level.setBlockAndUpdate(
                origin,
                factory ? FactoryControllerBlock.withOrientation(
                        MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
                        MachineOrientation.IDENTITY) :
                        MachineControllerBlock
                                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
        for (int i = 0; i < OFFSETS.length; i++) {
            level.setBlockAndUpdate(
                    origin.offset(OFFSETS[i][0], OFFSETS[i][1], OFFSETS[i][2]),
                    MachineRegistries.HATCHES.get(HATCHES[i]).get().defaultBlockState());
        }
        var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
        if (owner instanceof FactoryControllerBlockEntity controller) {
            controller.bindMachine(machine);
        } else {
            ((MachineControllerBlockEntity) owner).bindMachine(machine);
        }
        for (int i = 0; i < 200 && RecipeExecutionTicket.capture(owner).isEmpty(); i++) {
            StructureService.advance(level, 512, 64, 50_000_000L);
        }
        var input = (MachineHatchBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
        input.resources().inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
        return RecipeExecutionTicket.capture(owner).orElseThrow();
    }
}
