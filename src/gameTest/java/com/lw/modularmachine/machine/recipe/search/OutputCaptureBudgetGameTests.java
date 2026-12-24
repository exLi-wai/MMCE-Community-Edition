package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.recipe.ingredient.ItemResourceKey;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/** Detached output capture and the original exact planner spend one shared allowance. */
@GameTestHolder("mmcece_output_capture_budget")
@PrefixGameTestTemplate(false)
public final class OutputCaptureBudgetGameTests {

    private static final String FEED = "feed";
    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");
    private static final ResourceLocation CHLORINE = ResourceLocation.parse("mekanism:chlorine");

    private OutputCaptureBudgetGameTests() {}

    private record FluidTank(
                             String part,
                             String selector,
                             FluidResourceKey fluid,
                             long amount,
                             long capacity)
            implements FluidOutputLayout.Tank {}

    private record ChemicalTank(
                                String part,
                                String selector,
                                ChemicalResourceKey chemical,
                                long amount,
                                long capacity)
            implements ChemicalOutputLayout.Tank {}

    private static final class CountedBus implements ItemOutputLayout.Bus {

        private final String selector;
        private final boolean bulk;
        private final ItemResourceKey occupied;
        private final List<Integer> limits = Collections.nCopies(65, 128);
        private int keyReads, amountReads;

        private CountedBus(String selector, boolean bulk, ItemResourceKey occupied) {
            this.selector = selector;
            this.bulk = bulk;
            this.occupied = occupied.withSelector(selector);
        }

        @Override
        public String part() {
            return "item_bus";
        }

        @Override
        public String selector() {
            return selector;
        }

        @Override
        public boolean bulkItems() {
            return bulk;
        }

        @Override
        public int itemSlotCount() {
            return limits.size();
        }

        @Override
        public ItemResourceKey itemKey(int slot) {
            keyReads++;
            return slot == 64 ? null : occupied;
        }

        @Override
        public long itemAmount(int slot) {
            amountReads++;
            return slot == 64 ? 0 : 64;
        }

        @Override
        public List<Integer> slotLimits() {
            return limits;
        }
    }

    private static final class CountedTanks<T> extends AbstractList<T> {

        private final List<T> values;
        private int reads;

        private CountedTanks(List<T> values) {
            this.values = List.copyOf(values);
        }

        @Override
        public T get(int index) {
            reads++;
            return values.get(index);
        }

        @Override
        public int size() {
            return values.size();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void fluid_output_capture_uses_the_planner_budget_without_eager_tank_reads(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var water = new FluidResourceKey(new FluidStack(Fluids.WATER, 1), registries).withSelector(FEED);
        var lava = new FluidResourceKey(new FluidStack(Fluids.LAVA, 1), registries).withSelector(FEED);
        var namedStack = new FluidStack(Fluids.WATER, 1);
        namedStack.set(DataComponents.CUSTOM_NAME, Component.literal("Capture budget component"));
        var named = new FluidResourceKey(namedStack, registries).withSelector(FEED);
        var values = new ArrayList<FluidTank>();
        values.add(new FluidTank("empty", FEED, null, 0, 100));
        for (int index = 1; index < 64; index++) {
            values.add(new FluidTank("full_" + index, FEED, lava, 100, 100));
        }
        values.add(new FluidTank("water", FEED, water, 50, 100));

        var tanks = new CountedTanks<>(values);
        var planning = new FluidOutputLayout(7, tanks, registries).planClaims(List.of(
                new RecipeCandidate.Output<>(water, 50), new RecipeCandidate.Output<>(lava, 100)));
        finish(helper, tanks, planning::status, planning::advance, RecipePlanner.Status.SELECTED);
        var additions = planning.additions();
        helper.assertTrue(additions.size() == 2 && FluidStack.matches(additions.get("empty").stack(), lava.amount(100)) && FluidStack.matches(additions.get("water").stack(), water.amount(50)),
                "Fluid capture changed exact placement: existing water must be filled before the only empty tank");
        helper.assertTrue(tanks.values.equals(values), "Fluid capture changed its immutable source images");

        var impossible = new CountedTanks<>(values);
        var rejected = new FluidOutputLayout(8, impossible, registries).planClaims(List.of(
                new RecipeCandidate.Output<>(water, 50),
                new RecipeCandidate.Output<>(lava, 50),
                new RecipeCandidate.Output<>(named, 50)));
        finish(helper, impossible, rejected::status, rejected::advance, RecipePlanner.Status.NO_MATCH);

        var unused = new CountedTanks<>(values);
        var empty = new FluidOutputLayout(9, unused, registries).planClaims(List.of());
        helper.assertTrue(empty.status() == RecipePlanner.Status.SELECTED && empty.additions().isEmpty() && empty.discardedOverflow().isEmpty() && unused.reads == 0,
                "Empty Fluid claims scanned tanks or started an unnecessary planner");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void fluid_output_additions_share_the_budget_and_never_expose_mutable_cached_stacks(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var stack = new FluidStack(Fluids.WATER, 1);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Budgeted fluid addition"));
        var key = new FluidResourceKey(stack, registries).withSelector(FEED);
        var values = new ArrayList<FluidTank>();
        var spaces = new ArrayList<ResourceSnapshot.OutputSlot<FluidResourceKey>>();
        for (int index = 0; index < 65; index++) {
            values.add(new FluidTank("addition_" + index, FEED, key, 1, 2));
            spaces.add(new ResourceSnapshot.OutputSlot<>(key, 1, 2));
        }
        var candidate = RecipeCandidate.outputOnly("fluid_additions", List.of(new RecipeCandidate.Output<>(key, 65)));
        var reference = RecipePlanner.prepareOutputs(new ResourceSnapshot<>(19, Map.of(), spaces), candidate);
        var expected = reference.advance(10_000);
        helper.assertTrue(expected.status() == RecipePlanner.Status.SELECTED,
                "The independent exact planner did not produce the expected 65-tank witness");
        var tanks = new CountedTanks<>(values);
        var planning = new FluidOutputLayout(19, tanks, registries).planClaims(candidate.outputs());
        int work = 0;
        RecipePlanner.SearchResult<FluidResourceKey> result;
        do {
            int before = tanks.reads;
            var paused = planning.advance(0);
            helper.assertTrue(paused.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && paused.plan().isEmpty() && paused.workUsed() == 0 && tanks.reads == before,
                    "Zero-work Fluid addition collection published a partial result or read another tank");
            boolean incompleteRejected = false;
            try {
                planning.additions();
            } catch (IllegalStateException expectedIncomplete) {
                incompleteRejected = true;
            }
            helper.assertTrue(incompleteRejected, "An unfinished Fluid additions map escaped its planning cursor");
            result = planning.advance(1);
            work += result.workUsed();
            helper.assertTrue(result.workUsed() == 1 && tanks.reads - before <= 1,
                    "Fluid addition collection reopened the owner work allowance");
            helper.assertTrue(work < 10_000, "Fluid addition collection failed to finish");
        } while (result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED);
        helper.assertTrue(result.status() == RecipePlanner.Status.SELECTED && tanks.reads == 65,
                "Fluid result did not preserve the completed exact tank witness");
        helper.assertTrue(work >= 65 + reference.totalWork() + 65,
                "Fluid additions were all materialized inside the exact planner's last work");
        var additions = planning.additions();
        helper.assertTrue(additions.size() == 65 && result.plan().orElseThrow().insertions().equals(
                expected.plan().orElseThrow().insertions()),
                "Budgeted Fluid result collection changed exact slot assignment or quantity");
        helper.assertTrue(planning.targetParts().equals(additions.keySet()), "Fluid target parts differ from cached additions");
        for (int index = 0; index < 65; index++) {
            helper.assertTrue(new FluidOutputLayout.Addition(key, 1).equals(additions.get("addition_" + index)),
                    "Fluid result lost its exact components, selector, or amount");
        }
        var copied = additions.get("addition_0").stack();
        copied.setAmount(99);
        copied.remove(DataComponents.CUSTOM_NAME);
        helper.assertTrue(FluidStack.matches(additions.get("addition_0").stack(), key.amount(1)),
                "Changing a caller's FluidStack changed a cached output addition");
        boolean immutable = false;
        try {
            additions.put("forged", new FluidOutputLayout.Addition(key, 1));
        } catch (UnsupportedOperationException expectedImmutable) {
            immutable = true;
        }
        helper.assertTrue(immutable, "Completed Fluid additions remain caller-mutable");
        for (int repeat = 0; repeat < 16; repeat++) {
            var completed = planning.advance(0);
            helper.assertTrue(completed.status() == RecipePlanner.Status.SELECTED && completed.workUsed() == 0 && planning.additions() == additions && tanks.reads == 65,
                    "Completed Fluid results repeated collection or captured source reads");
        }
        helper.assertTrue(tanks.values.equals(values), "Fluid result collection changed source tank images");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void chemical_output_capture_uses_the_planner_budget_without_eager_tank_reads(GameTestHelper helper) {
        var hydrogen = new ChemicalResourceKey(HYDROGEN, FEED);
        var oxygen = new ChemicalResourceKey(OXYGEN, FEED);
        var chlorine = new ChemicalResourceKey(CHLORINE, FEED);
        var values = new ArrayList<ChemicalTank>();
        values.add(new ChemicalTank("empty", FEED, null, 0, 100));
        for (int index = 1; index < 64; index++) {
            values.add(new ChemicalTank("full_" + index, FEED, oxygen, 100, 100));
        }
        values.add(new ChemicalTank("hydrogen", FEED, hydrogen, 50, 100));

        var tanks = new CountedTanks<>(values);
        var planning = new ChemicalOutputLayout(10, tanks).planClaims(List.of(
                new RecipeCandidate.Output<>(hydrogen, 50), new RecipeCandidate.Output<>(oxygen, 100)));
        finish(helper, tanks, planning::status, planning::advance, RecipePlanner.Status.SELECTED);
        var additions = planning.additions();
        helper.assertTrue(additions.size() == 2 && new ChemicalStackData(OXYGEN, 100).equals(additions.get("empty")) && new ChemicalStackData(HYDROGEN, 50).equals(additions.get("hydrogen")),
                "Chemical capture changed exact placement: existing hydrogen must leave the empty tank for oxygen");
        helper.assertTrue(tanks.values.equals(values), "Chemical capture changed its immutable source images");

        var impossible = new CountedTanks<>(values);
        var rejected = new ChemicalOutputLayout(11, impossible).planClaims(List.of(
                new RecipeCandidate.Output<>(hydrogen, 50),
                new RecipeCandidate.Output<>(oxygen, 50),
                new RecipeCandidate.Output<>(chlorine, 50)));
        finish(helper, impossible, rejected::status, rejected::advance, RecipePlanner.Status.NO_MATCH);

        var unused = new CountedTanks<>(values);
        var empty = new ChemicalOutputLayout(12, unused).planClaims(List.of());
        helper.assertTrue(empty.status() == RecipePlanner.Status.SELECTED && empty.additions().isEmpty() && empty.discardedOverflow().isEmpty() && unused.reads == 0,
                "Empty Chemical claims scanned tanks or started an unnecessary planner");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void item_output_capture_shares_the_budget_and_preserves_selector_and_stack_limits(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var stone = ItemResourceKey.of(new ItemStack(Items.STONE), registries);
        var pearl = ItemResourceKey.of(new ItemStack(Items.ENDER_PEARL), registries).withSelector(FEED);

        var nativeBus = new CountedBus(FEED, false, stone);
        var nativeLayout = new ItemOutputLayout(13, List.of(nativeBus), Set.of(pearl));
        var nativePlan = nativeLayout.plan(RecipeCandidate.outputOnly(
                "item_capture_native", List.of(new RecipeCandidate.Output<>(pearl, 16))));
        boolean incompleteSnapshotRejected = false;
        try {
            nativeLayout.snapshot();
        } catch (IllegalStateException expected) {
            incompleteSnapshotRejected = true;
        }
        helper.assertTrue(incompleteSnapshotRejected && nativeBus.keyReads == 0 && nativeBus.amountReads == 0,
                "Reading an incomplete Item snapshot performed a synchronous capture instead of rejecting it");
        var nativeResult = finishItems(helper, nativeBus, nativePlan, RecipePlanner.Status.SELECTED);
        assertItemPlacement(helper, nativeResult, pearl, 16);
        helper.assertTrue(nativeLayout.snapshot().outputs().size() == 65,
                "Completed Item capture lost an occupied or empty slot");

        var insufficientBus = new CountedBus(FEED, false, stone);
        var insufficient = new ItemOutputLayout(14, List.of(insufficientBus), Set.of(pearl)).plan(
                RecipeCandidate.outputOnly("item_capture_native_limit", List.of(new RecipeCandidate.Output<>(pearl, 17))));
        finishItems(helper, insufficientBus, insufficient, RecipePlanner.Status.NO_MATCH);

        var bulkBus = new CountedBus(FEED, true, stone);
        var bulk = new ItemOutputLayout(15, List.of(bulkBus), Set.of(pearl)).plan(
                RecipeCandidate.outputOnly("item_capture_bulk", List.of(new RecipeCandidate.Output<>(pearl, 128))));
        assertItemPlacement(helper, finishItems(helper, bulkBus, bulk, RecipePlanner.Status.SELECTED), pearl, 128);

        var otherBus = new CountedBus("other", true, stone);
        var other = new ItemOutputLayout(16, List.of(otherBus), Set.of(pearl)).plan(
                RecipeCandidate.outputOnly("item_capture_selector", List.of(new RecipeCandidate.Output<>(pearl, 1))));
        finishItems(helper, otherBus, other, RecipePlanner.Status.NO_MATCH);
        helper.succeed();
    }

    private static RecipePlanner.SearchResult<ItemResourceKey> finishItems(GameTestHelper helper, CountedBus bus, ItemOutputLayout.Planning planning, RecipePlanner.Status expected) {
        helper.assertTrue(planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && bus.keyReads == 0 && bus.amountReads == 0,
                "Constructing or inspecting an Item plan eagerly captured slots");
        var result = planning.advance(0);
        helper.assertTrue(result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.workUsed() == 0 && result.plan().isEmpty() && bus.keyReads == 0 && bus.amountReads == 0,
                "A zero-work Item output visit read slots or produced an unproved placement");
        int visits = 0;
        while (planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits++ < 8192) {
            int beforeKeys = bus.keyReads;
            int beforeAmounts = bus.amountReads;
            result = planning.advance(1);
            helper.assertTrue(result.workUsed() == 1 && bus.keyReads - beforeKeys >= 0 && bus.keyReads - beforeKeys <= 1 && bus.amountReads - beforeAmounts >= 0 && bus.amountReads - beforeAmounts <= 1,
                    "A one-work Item output visit read more than one slot or exceeded its allowance");
            if (bus.keyReads < 65) {
                helper.assertTrue(result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.plan().isEmpty(),
                        "An incomplete Item slot capture was treated as a terminal output decision");
            }
        }
        helper.assertTrue(planning.status() == expected && bus.keyReads == 65 && bus.amountReads == 65,
                "Item output capture did not read each detached slot once before the exact-layout decision");

        return result;
    }

    private static void assertItemPlacement(GameTestHelper helper, RecipePlanner.SearchResult<ItemResourceKey> result, ItemResourceKey key, long amount) {
        var insertions = result.plan().orElseThrow().insertions();
        helper.assertTrue(insertions.size() == 1 && insertions.getFirst().slot() == 64 && insertions.getFirst().key().equals(key) && insertions.getFirst().count() == amount,
                "Item output placement reused occupied storage or changed the exact key/count");
    }

    private static <K> void finish(GameTestHelper helper, CountedTanks<?> tanks, Supplier<RecipePlanner.Status> status, IntFunction<RecipePlanner.SearchResult<K>> advance, RecipePlanner.Status expected) {
        helper.assertTrue(status.get() == RecipePlanner.Status.BUDGET_EXHAUSTED && tanks.reads == 0,
                "Constructing or inspecting an output plan eagerly read the tank domain");
        var zero = advance.apply(0);
        helper.assertTrue(zero.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && zero.workUsed() == 0 && zero.plan().isEmpty() && tanks.reads == 0,
                "A zero-work output visit captured tanks or produced an unproved placement");
        int visits = 0;
        while (status.get() == RecipePlanner.Status.BUDGET_EXHAUSTED && visits++ < 8192) {
            int before = tanks.reads;
            var result = advance.apply(1);
            helper.assertTrue(result.workUsed() == 1 && tanks.reads - before >= 0 && tanks.reads - before <= result.workUsed(),
                    "A one-work output visit captured more than one tank or exceeded its allowance");
            if (tanks.reads < tanks.size()) {
                helper.assertTrue(result.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && result.plan().isEmpty(),
                        "An incomplete tank capture was treated as a terminal output decision");
            }
        }
        helper.assertTrue(status.get() == expected && tanks.reads == tanks.size(),
                "Output capture failed to finish exactly once with the expected exact-layout decision");
    }
}
