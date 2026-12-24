package com.lw.modularmachine.machine.recipe.search;

import com.lw.modularmachine.api.recipe.resource.fluid.FluidRequirement;

import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Real fluid keys are constructed only after their declaration receives owner work. */
@GameTestHolder("mmcece_output_capture_budget")
@PrefixGameTestTemplate(false)
public final class FluidOutputRequirementGameTests {

    private FluidOutputRequirementGameTests() {}

    private record Tank(String part, String selector, FluidResourceKey fluid, long amount, long capacity) implements FluidOutputLayout.Tank {}

    private static final class CountedTanks extends AbstractList<Tank> {

        private final List<Tank> values;
        private int reads;

        private CountedTanks(List<Tank> values) {
            this.values = List.copyOf(values);
        }

        @Override
        public Tank get(int index) {
            reads++;
            return values.get(index);
        }

        @Override
        public int size() {
            return values.size();
        }
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void output_requirements_convert_under_work_before_tank_capture(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var source = new FluidStack(Fluids.WATER, 1);
        source.set(DataComponents.CUSTOM_NAME, Component.literal("Frozen output declaration"));
        var key = new FluidResourceKey(source, registries).withSelector("feed");
        var rows = new ArrayList<FluidRequirement>();
        var values = new ArrayList<Tank>();
        for (int index = 0; index < 65; index++) {
            rows.add(new FluidRequirement(source, 1).capture(registries));
            values.add(new Tank("out_" + index, "feed", key, 1, 2));
        }
        var tanks = new CountedTanks(values);
        var planning = new FluidOutputLayout(17, tanks, registries).planRequirements(rows, "feed");
        rows.clear();
        source.setAmount(99);
        source.set(DataComponents.CUSTOM_NAME, Component.literal("Caller changed the prototype"));
        helper.assertTrue(tanks.reads == 0, "Planning eagerly captured tanks while snapshotting declarations");
        for (int row = 0; row < 65; row++) {
            helper.assertTrue(planning.advance(0).workUsed() == 0 && tanks.reads == 0,
                    "A zero-work declaration visit captured tanks");
            var progress = planning.advance(1);
            helper.assertTrue(progress.workUsed() == 1 && progress.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && progress.plan().isEmpty() && tanks.reads == 0,
                    "Fluid declaration conversion skipped its work or captured a tank before all rows completed");
        }
        finish(helper, planning);
        helper.assertTrue(tanks.reads == 65 && planning.additions().size() == 65,
                "Completed requirements lost their 65 exact output placements");
        for (int index = 0; index < 65; index++) {
            helper.assertTrue(new FluidOutputLayout.Addition(key, 1).equals(planning.additions().get("out_" + index)),
                    "Later caller mutation changed a frozen declaration's amount, components or inherited selector");
        }
        helper.assertTrue(values.stream().allMatch(tank -> tank.amount() == 1),
                "Declaration planning changed the captured tank images");

        var untouched = new CountedTanks(values);
        var empty = new FluidOutputLayout(18, untouched, registries).planRequirements(List.of(), "feed");
        helper.assertTrue(empty.status() == RecipePlanner.Status.SELECTED && empty.additions().isEmpty() && untouched.reads == 0,
                "Empty declarations performed capture or lost their immediate empty result");
        helper.succeed();
    }

    @GameTest(template = "empty16", timeoutTicks = 40)
    public static void output_requirements_preserve_explicit_empty_selector_components_and_overflow(GameTestHelper helper) {
        var registries = helper.getLevel().registryAccess();
        var named = new FluidStack(Fluids.WATER, 1);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("Exact required fluid"));
        var namedKey = new FluidResourceKey(named, registries).withSelector("feed");
        var plain = new FluidStack(Fluids.WATER, 2);
        var plainKey = new FluidResourceKey(plain, registries);
        var lava = new FluidStack(Fluids.LAVA, 3);
        var overflowKey = new FluidResourceKey(lava, registries).withSelector("overflow");
        var rows = List.of(
                new FluidRequirement(named, 1).capture(registries),
                new FluidRequirement(plain, 1, false, ""),
                new FluidRequirement(lava, 1, false, "overflow").withIgnoreOutputCheck(true));
        var tanks = new CountedTanks(List.of(
                new Tank("named", "feed", null, 0, 1),
                new Tank("plain", "", null, 0, 2)));
        var planning = new FluidOutputLayout(21, tanks, registries).planRequirements(rows, "feed");
        finish(helper, planning);
        helper.assertTrue(planning.status() == RecipePlanner.Status.SELECTED && new FluidOutputLayout.Addition(namedKey, 1).equals(planning.additions().get("named")) && new FluidOutputLayout.Addition(plainKey, 2).equals(planning.additions().get("plain")) && planning.discardedOverflow().equals(Set.of(overflowKey)),
                "Row conversion changed exact components, explicit empty selector or permitted overflow");

        var wrongComponents = new CountedTanks(List.of(new Tank("wrong", "feed", plainKey.withSelector("feed"), 1, 10)));
        var rejected = new FluidOutputLayout(22, wrongComponents, registries)
                .planRequirements(List.of(rows.getFirst()), "feed");
        finish(helper, rejected);
        helper.assertTrue(rejected.status() == RecipePlanner.Status.NO_MATCH,
                "The budgeted declaration path accepted a different component key in an occupied tank");
        helper.succeed();
    }

    private static void finish(GameTestHelper helper, FluidOutputLayout.Planning planning) {
        for (int visit = 0; planning.status() == RecipePlanner.Status.BUDGET_EXHAUSTED && visit < 10000; visit++) {
            helper.assertTrue(planning.advance(0).workUsed() == 0, "A zero-work output visit advanced planning");
            var progress = planning.advance(1);
            helper.assertTrue(progress.workUsed() == 1 && progress.status() == planning.status(),
                    "Fluid output planning exceeded the original remaining allowance or lost its status");
        }
        helper.assertTrue(planning.status() != RecipePlanner.Status.BUDGET_EXHAUSTED,
                "Fluid declarations did not finish within the fixture work ceiling");
    }
}
