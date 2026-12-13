package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.recipe.MachineRecipe;
import com.lw.modularmachine.machine.recipe.MachineRecipeCompiler;
import com.lw.modularmachine.machine.recipe.MachineRecipeJson;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.lw.modularmachine.api.orientation.MachineOrientation;
import com.lw.modularmachine.api.recipe.MachineRecipeBuilder;
import com.lw.modularmachine.api.recipe.RecipeSelectors;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.block.mmcece.controller.FactoryControllerBlock;
import com.lw.modularmachine.block.mmcece.controller.MachineControllerBlock;
import com.lw.modularmachine.blockentity.mmcece.controller.FactoryControllerBlockEntity;
import com.lw.modularmachine.blockentity.mmcece.controller.MachineControllerBlockEntity;
import com.lw.modularmachine.blockentity.MachinePortBlockEntity;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceDefinitions;
import com.lw.modularmachine.machine.recipe.search.CompiledRecipeSet;
import com.lw.modularmachine.machine.recipe.search.RecipeCatalog;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements;
import com.lw.modularmachine.machine.recipe.search.RecipeResourceRequirements.RequiredPort;
import com.lw.modularmachine.machine.component.PortKind;
import com.lw.modularmachine.machine.recipe.search.RecipeSearch;
import com.lw.modularmachine.machine.structure.StructureService;
import com.lw.modularmachine.registry.MachineRegistries;
import com.mojang.serialization.JsonOps;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import com.lw.modularmachine.api.component.ResourceType;
import java.util.Optional;
import net.minecraft.server.level.ServerLevel;

/**
 * Focused physical-payment, selector persistence and parallel admission
 * regressions.
 */
@GameTestHolder("mmcece_resource_regression")
@PrefixGameTestTemplate(false)
public final class RecipeResourceRegressionGameTests {
  private static final ResourceLocation MACHINE = ResourceLocation.parse("mmcece:test_recipe_resources");
  private static final int[][] OFFSETS = {{-1, 0, 1}, {1, 0, 1}, {0, 1, 1}, {0, -1, 1}, {-1, 1, 1}, {1, -1, 1}};
  private static final String[] PORTS = {"item_input_bus_normal", "item_output_bus_normal", "fluid_input_hatch_normal",
      "fluid_output_hatch_normal", "energy_input_hatch_normal", "energy_output_hatch_normal"};

  private RecipeResourceRegressionGameTests() {
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void factory_output_capture_reuses_only_current_role_sets(GameTestHelper helper) {
    var owner = build(helper, true).owner();
    var item = new RequiredPort(PortKind.ITEM_OUTPUT, "");
    var fluid = new RequiredPort(PortKind.FLUID_OUTPUT, "");
    var output = (MachinePortBlockEntity) helper.getLevel().getBlockEntity(owner.structurePosition().offset(1, 0, 1));
    output.inventory().setStackInSlot(0, new ItemStack(Items.STICK));
    var roles = new HashSet<>(Set.of(item));
    var original = requireOutputCapture(helper, owner, roles, "initial item-only capture");
    roles.add(fluid);
    var combined = requireOutputCapture(helper, owner, roles, "combined item/fluid capture");
    helper.assertTrue(
        combined != original && combined.ports().stream().anyMatch(p -> p.kind() == PortKind.FLUID_OUTPUT),
        "Changing a caller-owned role set changed the cached item-only view");
    helper.assertTrue(
        requireOutputCapture(helper, owner, Set.of(item), "equal-role item capture") == original,
        "Equal output roles rebuilt an unchanged same-tick capture");
    var all = requireOutputCapture(helper, owner, null, "unfiltered output capture");
    helper.assertTrue(
        all != original && all == RecipeExecutionTicket.captureOutputs(owner).orElseThrow(),
        "Unfiltered output capture reused the item-only view");
    long revision = output.resourceRevision();
    output.inventory().getStackInSlot(0).grow(1);
    helper.assertTrue(output.resourceRevision() == revision, "Fixture did not exercise an unstamped slot edit");
    var updated = requireOutputCapture(helper, owner, Set.of(item), "updated item capture");
    helper.assertTrue(
        updated != original && updated.ports().getFirst().itemAmount(0) == 2,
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
          later != updated && later.ports().getFirst().itemAmount(0) == 2,
          "Filtered output capture crossed the server tick boundary");
      helper.succeed();
    });
  }

  private static RecipeExecutionTicket requireOutputCapture(GameTestHelper helper, StructureService.StructureSubject owner, Set<RequiredPort> roles, String phase) {
    var serverLevel = (ServerLevel) owner.structureLevel();
    var registration = owner.structureRegistration();
    helper.assertTrue(
        registration != null && registration.canCommit(serverLevel),
        "Machine structure lost commit authority during " + phase + (registration == null ? " (registration missing)" : " (state=" + registration.verifier
            .state() + ", failure=" + registration.verifier.failure() + ", failedIndex=" + registration.verifier
                .failurePosition() + ", revision=" + registration.verifier.revision() + ", generation=" + registration
                    .generation() + ", attached=" + (owner
                        .structureRegistration() == registration) + ", gameTime=" + serverLevel.getGameTime() + ")"));
    var capture = RecipeResourceCapture.captureOutputs(owner, roles);
    helper.assertTrue(capture.isPresent(), "Output capture unexpectedly unavailable during " + phase);
    return capture.orElseThrow();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void same_tick_factory_search_reuses_and_revalidates_physical_ports(GameTestHelper helper) {
    var owner = build(helper, true).owner();
    var first = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
    var second = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
    helper.assertTrue(first.ports() == second.ports(), "Two searches rebuilt an unchanged physical port list");
    helper.assertTrue(!first.sharesCapture(second), "Separate searches shared commit authority");
    var independent = RecipeExecutionTicket.capture(owner).orElseThrow();
    helper.assertTrue(first.ports() != independent.ports(), "An independent full capture reused the search ticket");

    var input = input(helper, first);
    long revision = input.resourceRevision();
    input.inventory().getStackInSlot(0).set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
    helper.assertTrue(revision == input.resourceRevision(), "Fixture did not exercise an unstamped component edit");
    helper.assertTrue(!first.dependenciesCurrent(), "Old input proof survived an in-place component edit");
    var updated = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
    var itemPort = updated.ports().stream().filter(port -> port.identity() == input).findFirst().orElseThrow();
    helper.assertTrue(
        Component.literal("changed").equals(itemPort.items().getFirst().get(DataComponents.CUSTOM_NAME)),
        "A same-tick search returned stale item components");

    helper.assertTrue(input.configureInputGroup(1, input.groupRevision()), "Could not isolate the edited input");
    var regrouped = RecipeExecutionTicket.captureForSearch(owner).orElseThrow();
    helper.assertTrue(
        regrouped.ports().stream().noneMatch(port -> port.identity() == input)
            && regrouped.withInputGroup(1).ports().stream().anyMatch(port -> port.identity() == input),
        "The cached shared group retained a reassigned port");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void later_group_can_win_and_rejections_are_local_to_each_group(GameTestHelper helper) {
    var ticket = build(helper, false);
    var items = input(helper, ticket);
    helper.assertTrue(items.configureInputGroup(1, items.groupRevision()), "Could not isolate the dirt input");
    var fluid = (MachinePortBlockEntity) helper.getLevel()
        .getBlockEntity(ticket.owner().structurePosition().offset(0, 1, 1));
    helper.assertTrue(fluid.inputGroup() == InputGroup.SHARED, "Fixture needs a shared water input");
    fluid.fluidTank().setFluid(new FluidStack(Fluids.WATER, 100));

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
        groupOne.ports().stream().anyMatch(port -> port.kind() == PortKind.ITEM_INPUT && port.itemAmount(0) > 0),
        "Group 1 capture did not include its configured dirt input; groups=" + diagnosticGroups.stream()
            .map(
                context -> context.inputGroup() + ":" + context.ports().stream()
                    .filter(port -> port.kind() == PortKind.ITEM_INPUT || port.kind() == PortKind.FLUID_INPUT)
                    .map(port -> port.logicalPartId() + "/" + port.kind() + "/" + port.inputGroup()).toList())
            .toList());
    helper.assertTrue(
        catalog.recipes().candidates().size() == 2
            && catalog.recipes().candidates().get(0).id().equals(itemId.toString())
            && catalog.recipes().candidates().get(1).id().equals(fluidId.toString()),
        "Fixture catalog did not order recipes by priority then ID: " + catalog.recipes().candidates().stream()
            .map(candidate -> candidate.id() + "/" + candidate.priority()).toList());

    var search = RecipeSearch.begin((MachineControllerBlockEntity) ticket.owner(), catalog).orElseThrow();
    var first = search.advance(4096).plan().orElseThrow();
    helper.assertTrue(
        first.recipe().id().equals(itemId.toString()) && first.source().inputGroup() == 1,
        "Earlier recipe ID in group 1 lost to the shared group's first match; got " + first.recipe()
            .id() + " in group " + first.source().inputGroup());
    items.inventory().setStackInSlot(0, ItemStack.EMPTY);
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
        fluid.ports().stream().allMatch(port -> port.kind().resource() == ResourceType.FLUID),
        "Fluid planning captured unrelated contents");
    helper.assertTrue(item.currentForCommit().orElseThrow() == item, "Same-tick commit recaptured the inventory");
    items.inventory().getStackInSlot(0).grow(1);
    helper.assertTrue(item.currentForCommit().isEmpty(), "In-place stack edit escaped same-tick validation");
    helper.assertTrue(RecipeCommitGuard.validate(fluid), "Unrelated item contents invalidated the fluid ticket");
    helper.assertTrue(items.configureInputGroup(1, items.groupRevision()), "Group edit failed");
    helper.assertTrue(!RecipeCommitGuard.validate(fluid), "Group change escaped the narrow fluid capture");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void selected_payment_witness_rebinds_fresh_slots_and_rejects_changed_views(GameTestHelper helper) {
    var initial = build(helper, false);
    var inventory = input(helper, initial).inventory();
    var iron = new ItemStack(Items.IRON_INGOT, 2);
    iron.set(DataComponents.CUSTOM_NAME, Component.literal("selected iron"));
    var coal = new ItemStack(Items.COAL, 2);
    coal.set(DataComponents.CUSTOM_NAME, Component.literal("selected fuel"));
    inventory.setStackInSlot(0, iron);
    inventory.setStackInSlot(1, coal);
    var original = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
    var source = root();
    source.add("inputs", JsonParser.parseString("""
        [{"stack":{"id":"minecraft:iron_ingot"},"amount":1,"match":"item"}]
        """));
    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":2000}]}
        """));
    var recipe = decode(helper, source);
    var cursor = RecipeItemPayments.beginAllocation(original, recipe, 1, true);
    RecipeItemInputAllocation allocation;
    try {
      helper.assertValueEqual(cursor.advance(0), 0, "Empty work does not initialize the selected payment proof");
      helper.assertValueEqual(cursor.advance(1), 1, "Selected payment setup consumes the owner's work");
      helper.assertFalse(cursor.complete(), "One setup step cannot publish a partial payment allocation");
      cursor.advance(8192);
      helper.assertTrue(cursor.complete(), "Selected joint payment proof completed");
      allocation = cursor.allocation().orElseThrow();
      helper.assertTrue(allocation.paymentWitness() != null, "Joint proof retains its selected payment witness");
    } finally {
      cursor.close();
    }

    inventory.setStackInSlot(0, iron.copyWithCount(3));
    inventory.setStackInSlot(1, coal.copyWithCount(3));
    var fresh = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
    var changes = new HashMap<String, NonNullList<ItemStack>>();
    helper.assertTrue(
        RecipeItemPayments.apply(fresh, recipe, 1, true, 42, changes, allocation),
        "Selected witness binds the current ticket rather than the original stack counts");
    var replacement = changes.values().iterator().next();
    helper.assertValueEqual(replacement.get(0).getCount(), 3, "Fuel preparation preserves the fresh ordinary stack");
    helper.assertValueEqual(replacement.get(1).getCount(), 1, "Two coal are deducted from the fresh fuel count");
    helper.assertTrue(
        replacement.get(1).getHoverName().getString().equals("selected fuel"),
        "Fresh fuel replacement preserves exact components");
    helper
        .assertValueEqual(inventory.getStackInSlot(0).getCount(), 3, "Preparation leaves ordinary inventory unchanged");
    helper.assertValueEqual(inventory.getStackInSlot(1).getCount(), 3, "Preparation leaves fuel inventory unchanged");

    inventory.setStackInSlot(1, coal.copyWithCount(1));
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
        "A positive fuel stack below the selected full payment rejects the old witness");
    helper.assertTrue(changes.isEmpty(), "Reduced fuel stock produces no sampled replacements");
    helper
        .assertValueEqual(inventory.getStackInSlot(1).getCount(), 1, "Rejected fuel proof leaves live stock unchanged");
    inventory.setStackInSlot(1, coal.copyWithCount(3));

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
    var changedCoal = coal.copyWithCount(3);
    changedCoal.set(DataComponents.CUSTOM_NAME, Component.literal("different fuel"));
    inventory.setStackInSlot(1, changedCoal);
    helper.assertFalse(
        RecipeItemPayments.apply(
            RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
            recipe,
            1,
            true,
            42,
            changes,
            allocation),
        "A changed fuel component key cannot reuse the selected witness");
    helper.assertTrue(changes.isEmpty(), "Rejected fuel components produce no replacements");

    inventory.setStackInSlot(1, coal.copyWithCount(3));
    var wrongSelector = RecipeExecutionTicket.capture(initial.owner()).orElseThrow()
        .forRecipePorts(Set.of(new RequiredPort(PortKind.ITEM_INPUT, "other")));
    helper.assertFalse(
        RecipeItemPayments.apply(wrongSelector, recipe, 1, true, 42, changes, allocation),
        "A ticket without the selected selector view cannot reuse physical addresses");
    helper.assertTrue(changes.isEmpty(), "Rejected selector view produces no replacements");

    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":100},{"burn_time":100}]}
        """));
    var splitRecipe = decode(helper, source);
    inventory.setStackInSlot(1, coal.copyWithCount(2));
    var splitCursor = RecipeItemPayments
        .beginAllocation(RecipeExecutionTicket.capture(initial.owner()).orElseThrow(), splitRecipe, 1, true);
    RecipeItemInputAllocation splitAllocation;
    try {
      splitCursor.advance(8192);
      helper.assertTrue(splitCursor.complete(), "Separate fuel rows jointly reserve two physical coal");
      splitAllocation = splitCursor.allocation().orElseThrow();
    } finally {
      splitCursor.close();
    }
    inventory.setStackInSlot(1, coal.copyWithCount(1));
    helper.assertFalse(
        RecipeItemPayments.apply(
            RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
            splitRecipe,
            1,
            true,
            42,
            new HashMap<>(),
            splitAllocation),
        "Two selected fuel rows cannot reuse the same remaining physical coal");
    helper.assertValueEqual(
        inventory.getStackInSlot(1).getCount(),
        1,
        "Rejected joint fuel proof leaves stock unchanged");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void equal_heat_fuels_preserve_exact_ordinary_capacity_in_either_slot_order(GameTestHelper helper) {
    var initial = build(helper, false);
    var inventory = input(helper, initial).inventory();
    var source = root();
    source.add("inputs", JsonParser.parseString("""
        [{"stack":{"id":"minecraft:coal"},"amount":1}]
        """));
    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":100}]}
        """));
    var recipe = decode(helper, source);
    var namedCoal = new ItemStack(Items.COAL);
    namedCoal.set(DataComponents.CUSTOM_NAME, Component.literal("fuel only exact components"));
    for (var alternate : List.of(new ItemStack(Items.CHARCOAL), namedCoal)) {
      for (int ordinarySlot = 0; ordinarySlot < 2; ordinarySlot++) {
        int fuelSlot = 1 - ordinarySlot;
        inventory.setStackInSlot(ordinarySlot, new ItemStack(Items.COAL));
        inventory.setStackInSlot(fuelSlot, alternate.copy());
        var ticket = RecipeExecutionTicket.capture(initial.owner()).orElseThrow();
        var cursor = RecipeItemPayments.beginAllocation(ticket, recipe, 1, true);
        RecipeItemInputAllocation allocation;
        try {
          helper.assertValueEqual(cursor.advance(0), 0, "Equal-heat search obeys an empty owner allowance");
          for (int visit = 0; !cursor.complete() && visit < 8192; visit++) {
            helper.assertTrue(cursor.advance(1) <= 1, "Physical fuel alternatives share the original one-work slice");
          }
          helper.assertTrue(cursor.complete(), "Equal-heat physical fuel search reaches a bounded result");
          allocation = cursor.allocation().orElseThrow(
              () -> new IllegalStateException("Fuel must use the alternate exact key while ordinary coal remains"));
          helper.assertTrue(
              allocation.reservedSlices().size() == 1 && allocation.reservedSlices().getFirst().slot() == ordinarySlot,
              "The ordinary row reserves plain coal rather than its equal-heat alternative");
        } finally {
          cursor.close();
        }
        var changes = new HashMap<String, NonNullList<ItemStack>>();
        helper.assertTrue(
            RecipeItemPayments.apply(
                RecipeExecutionTicket.capture(initial.owner()).orElseThrow(),
                recipe,
                1,
                true,
                42,
                changes,
                allocation),
            "The complete physical fuel alternative rebinds a fresh selected payment");
        var replacement = changes.values().iterator().next();
        helper.assertTrue(
            replacement.get(fuelSlot).isEmpty()
                && ItemStack.isSameItemSameComponents(replacement.get(ordinarySlot), new ItemStack(Items.COAL))
                && replacement.get(ordinarySlot).getCount() == 1,
            "Special payment consumes only its selected alternate and preserves ordinary coal");
        helper.assertTrue(
            inventory.getStackInSlot(ordinarySlot).getCount() == 1
                && ItemStack.isSameItemSameComponents(inventory.getStackInSlot(fuelSlot), alternate),
            "Physical alternative preparation must not mutate live inventory");
      }
    }
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void independent_runs_reserve_and_pay_whole_fuels_separately(GameTestHelper helper) {
    var ticket = build(helper, true);
    var input = input(helper, ticket);
    var source = root();
    source.add("inputs", JsonParser.parseString("[]"));
    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":100,"parallel_unaffected":true}]}
        """));
    var recipe = decode(helper, source);
    input.inventory().setStackInSlot(0, new ItemStack(Items.COAL));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
    helper
        .assertTrue(!RecipeItemPayments.available(ticket, recipe, 2, false), "One coal admitted two independent runs");
    helper.assertTrue(
        RecipeItemPayments.available(ticket, recipe, 2, true),
        "Aggregated fixed fuel stopped sharing its payment");
    input.inventory().setStackInSlot(0, new ItemStack(Items.COAL, 2));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
    var admission = new RecipeInputAdmission(ticket, null, recipe, 8, false, null);
    helper.assertTrue(admission.advance(4096) == 2, "Factory fuel limit shared excess heat");
    var changes = new HashMap<String, NonNullList<ItemStack>>();
    helper.assertTrue(RecipeItemPayments.apply(ticket, recipe, 2, false, 42, changes), "Independent payment failed");
    helper.assertTrue(
        changes.values().stream().flatMap(List::stream).allMatch(ItemStack::isEmpty),
        "Independent runs paid fewer than two coal");
    helper.assertTrue(
        input.inventory().getStackInSlot(0).getCount() == 2,
        "Preparation wrote physical fuel before commit");
    source.getAsJsonObject("item_payments").getAsJsonArray("fuels").get(0).getAsJsonObject()
        .addProperty("parallel_unaffected", false);
    changes.clear();
    helper.assertTrue(
        RecipeItemPayments.apply(ticket, decode(helper, source), 2, true, 42, changes),
        "Aggregate payment failed");
    helper.assertTrue(
        changes.values().stream().flatMap(List::stream).mapToInt(ItemStack::getCount).sum() == 1,
        "Ordinary aggregate stopped rounding its combined demand once");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void inconclusive_bounded_fuel_proof_is_not_reported_as_missing_inputs(GameTestHelper helper) {
    var ticket = build(helper, true);
    var source = root();
    source.add("inputs", JsonParser.parseString("[]"));
    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":100}]}
        """));
    var recipe = decode(helper, source);

    boolean synchronousInconclusive = false;
    try {
      RecipeItemPayments.available(ticket, recipe, 1025, false);
    } catch (RecipeItemPayments.InconclusiveAllocationException expected) {
      synchronousInconclusive = true;
    }
    helper.assertTrue(synchronousInconclusive, "A bounded fuel proof was treated as an empty allocation");

    var cursor = RecipeItemPayments.beginAllocation(ticket, recipe, 1025, false);
    boolean resumableInconclusive = false;
    try {
      cursor.advance(4096);
    } catch (RecipeItemPayments.InconclusiveAllocationException expected) {
      resumableInconclusive = true;
    }
    helper.assertTrue(resumableInconclusive, "A bounded fuel proof remained pending forever");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void fuel_witness_backtracks_when_ordinary_input_needs_the_first_fuel_item(GameTestHelper helper) {
    var ticket = build(helper, true);
    var inventory = input(helper, ticket).inventory();
    inventory.setStackInSlot(0, new ItemStack(Items.BLAZE_ROD));
    inventory.setStackInSlot(1, new ItemStack(Items.COAL, 2));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();

    var source = root();
    source.getAsJsonArray("inputs").get(0).getAsJsonObject().getAsJsonObject("stack")
        .addProperty("id", "minecraft:blaze_rod");
    source.add("item_payments", JsonParser.parseString("""
        {"fuels":[{"burn_time":2400}]}
        """));
    var recipe = decode(helper, source);

    helper.assertTrue(
        RecipeItemPayments.available(ticket, recipe, 1, false),
        "Fuel proof did not backtrack from the ordinary input's blaze rod to coal");
    var changes = new HashMap<String, NonNullList<ItemStack>>();
    helper.assertTrue(RecipeItemPayments.apply(ticket, recipe, 1, false, 42, changes), "Joint fuel payment failed");
    var paid = changes.values().stream().flatMap(List::stream).toList();
    helper.assertTrue(
        paid.stream().anyMatch(stack -> stack.is(Items.BLAZE_ROD) && stack.getCount() == 1),
        "Ordinary blaze rod input was not reserved");
    helper.assertTrue(
        paid.stream().noneMatch(stack -> stack.is(Items.COAL)),
        "The selected coal fuel witness was not deducted");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void zero_chance_still_proves_each_run_and_container_fuels_return_each_bucket(GameTestHelper helper) {
    var ticket = build(helper, true);
    var input = input(helper, ticket);
    var source = root();
    source.add("inputs", JsonParser.parseString("[]"));
    source.add("item_payments", JsonParser.parseString("{\"fuels\":[{\"burn_time\":100,\"chance\":0}]}"));
    var recipe = decode(helper, source);
    input.inventory().setStackInSlot(0, new ItemStack(Items.COAL));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
    helper.assertTrue(
        !RecipeItemPayments.available(ticket, recipe, 2, false),
        "Zero chance bypassed the full fuel proof");
    input.inventory().setStackInSlot(1, new ItemStack(Items.COAL));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
    var changes = new HashMap<String, NonNullList<ItemStack>>();
    helper.assertTrue(
        RecipeItemPayments.apply(ticket, recipe, 2, false, 42, changes) && changes.isEmpty(),
        "Zero chance consumed fuel");
    input.inventory().setStackInSlot(0, new ItemStack(Items.LAVA_BUCKET));
    input.inventory().setStackInSlot(1, new ItemStack(Items.LAVA_BUCKET));
    ticket = RecipeExecutionTicket.capture(ticket.owner()).orElseThrow();
    source.getAsJsonObject("item_payments").getAsJsonArray("fuels").get(0).getAsJsonObject().addProperty("chance", 1);
    helper.assertTrue(
        RecipeItemPayments.apply(ticket, decode(helper, source), 2, false, 42, changes),
        "Container payment failed");
    helper.assertTrue(
        changes.values().stream().flatMap(List::stream).filter(stack -> stack.is(Items.BUCKET)).count() == 2,
        "Container fuel shared heat or lost a bucket");
    helper.succeed();
  }

  @GameTest(template = "empty16", timeoutTicks = 80)
  public static void start_and_finish_fluid_rows_keep_distinct_selectors_through_the_native_codec(GameTestHelper helper) {
    var registries = helper.getLevel().registryAccess();
    var water = new FluidStack(Fluids.WATER, 50);
    var defaults = new RecipeSelectors("feed", "waste", "", "coolant");
    var source = MachineRecipeBuilder.create(ResourceLocation.parse("mmcece:mmcece/routed_fluid"), MACHINE, 5)
        .selectors(defaults).fluidInput(water).fluidInput(water, 1, "").fluidInput(water, 1, "rinse").fluidOutput(water)
        .fluidOutput(water, 0.5, "").fluidOutput(water, 1, "steam").fluidPerTickInput(water).toJson(registries);
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), registries);
    try {
      MachineRecipe.STREAM_CODEC.encode(buffer, decode(helper, source));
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
        .freeze(ResourceLocation.parse("mmcece:selector_regression"), recipe, 0, registries, ticket.ports(), -1);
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
    var inventory = input(helper, original).inventory();
    var pickaxe = new ItemStack(Items.IRON_PICKAXE);
    pickaxe.setDamageValue(10);
    inventory.setStackInSlot(0, pickaxe);
    inventory.setStackInSlot(1, new ItemStack(Items.COAL, 32));
    var ticket = RecipeExecutionTicket.capture(original.owner()).orElseThrow();
    var source = root();
    source.add("inputs", JsonParser.parseString("[]"));
    source.add("item_payments", JsonParser.parseString("{\"tools\":[],\"fuels\":[]}"));
    for (int row = 0; row < 32; row++) {
      source.getAsJsonArray("inputs")
          .add(JsonParser.parseString("{\"stack\":{\"id\":\"minecraft:iron_pickaxe\"},\"amount\":1}"));
      source.getAsJsonObject("item_payments").getAsJsonArray("tools")
          .add(JsonParser.parseString("{\"row\":" + row + ",\"durability\":1}"));
      source.getAsJsonObject("item_payments").getAsJsonArray("fuels")
          .add(JsonParser.parseString("{\"burn_time\":100}"));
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
        witness != null && witness.tools().size() == 32 && witness.fuels().size() == 32,
        "The completed witness retains all tool and fuel rows after its cursor closes");
    for (int row = 0; row < 32; row++) {
      helper.assertTrue(
          witness.tools().get(row).size() == 1 && witness.fuels().get(row).size() == 1,
          "Every original row retains exactly its selected physical operation");
    }
    assertPaymentListUnmodifiable(helper, witness.tools(), "tool rows");
    assertPaymentListUnmodifiable(helper, witness.fuels(), "fuel rows");
    assertPaymentListUnmodifiable(helper, witness.tools().getFirst(), "tool operations");
    assertPaymentListUnmodifiable(helper, witness.fuels().getFirst(), "fuel operations");

    for (int remaining : new int[]{100, 1}) {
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
        prepared.stream().anyMatch(stack -> stack.is(Items.IRON_PICKAXE) && stack.getDamageValue() == 42)
            && prepared.stream().noneMatch(stack -> stack.is(Items.COAL)),
        "The original tool/fuel order produces exactly 32 damage and consumes exactly 32 coal");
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
    return MachineRecipe.CODEC.codec()
        .parse(helper.getLevel().registryAccess().createSerializationContext(JsonOps.INSTANCE), source).getOrThrow();
  }

  private static MachinePortBlockEntity input(GameTestHelper helper, RecipeExecutionTicket ticket) {
    return (MachinePortBlockEntity) helper.getLevel()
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
    var source = MachineRecipeCompiler.compile(MachineRecipeJson.decode(json, registries));
    var selected = List.of(new RecipeIngredientArrayResolution.Selection(0, Optional.empty()));
    var resolved = MachineRecipeJson.compileResolved(
        RecipeIngredientArrayResolution.resolve(source, selected, registries),
        registries.createSerializationContext(JsonOps.INSTANCE));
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
    var inventory = input(helper, ticket).inventory();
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
        var deductions = proof.allocation().orElseThrow().deductions(new long[]{1});
        helper.assertTrue(
            deductions.size() == 1
                && deductions.getFirst().slot().slot() == 1
                && deductions.getFirst().count() == 1
                && !deductions.getFirst().key().logicalMatcher()
                && deductions.getFirst().key().matches(new ItemStack(Items.DIAMOND)),
            "Joint proof converts the catalyst matcher into one exact physical diamond debit");
      }
    }
  }

  public static RecipeExecutionTicket build(GameTestHelper helper, boolean factory) {
    var level = helper.getLevel();
    var origin = helper.absolutePos(new BlockPos(7, 5, 7));
    level.setBlockAndUpdate(
        origin,
        factory ? FactoryControllerBlock.withOrientation(
            MachineRegistries.FACTORY_CONTROLLER.get().defaultBlockState(),
            MachineOrientation.IDENTITY) : MachineControllerBlock
                .withOrientation(MachineRegistries.CONTROLLER.get().defaultBlockState(), MachineOrientation.IDENTITY));
    for (int i = 0; i < OFFSETS.length; i++) {
      level.setBlockAndUpdate(
          origin.offset(OFFSETS[i][0], OFFSETS[i][1], OFFSETS[i][2]),
          MachineRegistries.PORTS.get(PORTS[i]).get().defaultBlockState());
    }
    var owner = (StructureService.StructureSubject) level.getBlockEntity(origin);
    if (owner instanceof FactoryControllerBlockEntity controller) {
      controller.bindMachine(MACHINE);
    } else {
      ((MachineControllerBlockEntity) owner).bindMachine(MACHINE);
    }
    for (int i = 0; i < 200 && RecipeExecutionTicket.capture(owner).isEmpty(); i++) {
      StructureService.advance(level, 512, 64, 50_000_000L);
    }
    var input = (MachinePortBlockEntity) level.getBlockEntity(origin.offset(-1, 0, 1));
    input.inventory().setStackInSlot(0, new ItemStack(Items.DIRT, 2));
    return RecipeExecutionTicket.capture(owner).orElseThrow();
  }
}
