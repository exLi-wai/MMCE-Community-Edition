package com.lw.modularmachine.gametest;

import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;
import com.lw.modularmachine.machine.recipe.search.ItemOutputLayout;
import com.lw.modularmachine.machine.recipe.search.RecipeCandidate;
import com.lw.modularmachine.machine.recipe.search.RecipePlanner;
import com.lw.modularmachine.machine.recipe.search.ResourceSnapshot;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Isolates the existing output-domain and component-copy binding regressions. */
@GameTestHolder("mmcece_item_output_binding")
@PrefixGameTestTemplate(false)
public final class ItemOutputBindingIsolatedGameTests {

    private ItemOutputBindingIsolatedGameTests() {}

    private static final class CountedBus implements ItemOutputLayout.Bus {

        private final String part;
        private final ItemResourceKey key;
        private final List<Integer> limits;
        private int keyReads;
        private int amountReads;

        private CountedBus(String part, ItemResourceKey key, int slots) {
            this.part = part;
            this.key = key;
            limits = Collections.nCopies(slots, 64);
        }

        @Override
        public String part() {
            return part;
        }

        @Override
        public String selector() {
            return key.selector();
        }

        @Override
        public boolean bulkItems() {
            return false;
        }

        @Override
        public int itemSlotCount() {
            return limits.size();
        }

        @Override
        public ItemResourceKey itemKey(int slot) {
            keyReads++;
            return key;
        }

        @Override
        public long itemAmount(int slot) {
            amountReads++;
            return 63;
        }

        @Override
        public List<Integer> slotLimits() {
            return limits;
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void item_output_metadata_spends_one_owner_budget_and_keeps_only_immutable_targets(GameTestHelper helper) {
        var stack = new ItemStack(Items.IRON_INGOT);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Budgeted Item output"));
        var key = ItemResourceKey.of(stack, helper.getLevel().registryAccess()).withSelector("feed");
        var buses = List.of(new CountedBus("first", key, 21), new CountedBus("second", key, 22),
                new CountedBus("third", key, 22));
        var spaces = new ArrayList<ResourceSnapshot.OutputSlot<ItemResourceKey>>();
        for (int slot = 0; slot < 65; slot++) {
            spaces.add(new ResourceSnapshot.OutputSlot<>(key, 63, 64));
        }
        var candidate = RecipeCandidate.outputOnly("item_metadata", List.of(new RecipeCandidate.Output<>(key, 65)));
        var reference = RecipePlanner.prepareOutputs(new ResourceSnapshot<>(23, Map.of(), spaces), candidate);
        var expected = reference.advance(10_000);
        helper.assertTrue(expected.status() == RecipePlanner.Status.SELECTED,
                "The exact reference planner did not produce its 65-slot witness");
        var planning = new ItemOutputLayout(23, buses, Set.of(key)).plan(candidate);
        RecipePlanner.SearchResult<ItemResourceKey> result;
        int work = 0;
        do {
            int keys = buses.stream().mapToInt(bus -> bus.keyReads).sum();
            int amounts = buses.stream().mapToInt(bus -> bus.amountReads).sum();
            var paused = planning.advance(0);
            helper.assertTrue(paused.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && paused.plan().isEmpty() && paused.workUsed() == 0 && buses.stream().mapToInt(bus -> bus.keyReads).sum() == keys && buses.stream().mapToInt(bus -> bus.amountReads).sum() == amounts,
                    "Zero-work Item metadata collection read storage or exposed a partial placement");
            boolean incompleteRejected = false;
            try {
                planning.targetParts();
            } catch (IllegalStateException expectedIncomplete) {
                incompleteRejected = true;
            }
            helper.assertTrue(incompleteRejected, "Unfinished Item metadata exposed partial target parts");
            result = planning.advance(1);
            helper.assertTrue(result.workUsed() == 1 && buses.stream().mapToInt(bus -> bus.keyReads).sum() - keys <= 1 && buses.stream().mapToInt(bus -> bus.amountReads).sum() - amounts <= 1,
                    "Item metadata collection reopened the owner's work allowance");
            work += result.workUsed();
            helper.assertTrue(work < 10_000, "Budgeted Item metadata did not finish");
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        helper.assertTrue(result.status() == RecipePlanner.Status.SELECTED && result.plan().orElseThrow().insertions().equals(expected.plan().orElseThrow().insertions()),
                "Item metadata changed exact components, selector, quantity, or slot order");
        helper.assertTrue(work >= 65 + reference.totalWork() + 65 + buses.size(),
                "The 65 typed additions or their bus groups were hidden inside the exact planner's last work");
        var targets = planning.targetParts();
        helper.assertTrue(targets.equals(Set.of("first", "second", "third")), "Item metadata lost or added target buses");
        boolean immutable = false;
        try {
            targets.remove("first");
        } catch (UnsupportedOperationException expectedImmutable) {
            immutable = true;
        }
        helper.assertTrue(immutable, "Completed Item metadata exposed a mutable target set");
        for (int repeat = 0; repeat < 16; repeat++) {
            helper.assertTrue(planning.advance(0).workUsed() == 0 && planning.targetParts() == targets && buses.stream().mapToInt(bus -> bus.keyReads).sum() == 65 && buses.stream().mapToInt(bus -> bus.amountReads).sum() == 65,
                    "Completed Item metadata repeated grouping or captured storage reads");
        }
        helper.succeed();
    }

    @GameTest(template = "empty16", batch = "item_output_binding_ticket", timeoutTicks = 80)
    public static void full_resource_ticket_keeps_the_original_output_domain(GameTestHelper helper) {
        RecipeResourceTicketGameTests.full_resource_ticket_never_lends_input_slots_to_output_planning(helper);
    }

    @GameTest(template = "empty16", batch = "item_output_binding_component_copy", timeoutTicks = 300)
    public static void output_copy_revalidates_the_original_component_change(GameTestHelper helper) {
        FactoryOutputPlanningGameTests.output_copy_revalidates_an_unreported_change_to_another_slot(helper);
    }

    @AfterBatch(batch = "item_output_binding_component_copy")
    public static void clearComponentCallback(ServerLevel level) {
        FactoryOutputPlanningGameTests.clearComponentCallback(level);
    }
}
