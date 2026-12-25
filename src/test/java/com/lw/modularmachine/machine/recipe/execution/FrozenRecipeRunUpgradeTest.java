package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.upgrade.UpgradeEntry;
import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.pattern.PatternRecipeDefinition;
import com.lw.modularmachine.machine.upgrade.UpgradeSnapshotCodec;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FrozenRecipeRunUpgradeTest {

    @Test
    void patternAndBatchUseTheSameRoundedInputRowsAsOneFrozenRun() {
        var item = new UpgradeEntry(ResourceLocation.parse("test:combined"), 0, 11, 10, 9, 10, 9, 10);
        var half = item.multipliedBy(3).snapshot(1);
        var combined = UpgradeSnapshot.compose(List.of(half, half));
        var restored = UpgradeSnapshotCodec.read(UpgradeSnapshotCodec.write(combined));
        var inputs = new ListTag();
        for (int amount : new int[] { 3, 101 }) {
            inputs.add(tickDefinition(0, 0, amount).getCompound("fluid_per_tick"));
        }
        var source = tickDefinition(101, 7, 0);
        source.put("fluid_per_tick_inputs", inputs);
        var pattern = PatternRecipeDefinition.executionCosts(source.getInt("duration"), combined);
        var frozen = FrozenRecipeFactory.applyUpgrades(source, restored);
        var rows = frozen.getList("fluid_per_tick_inputs", Tag.TAG_COMPOUND);
        assertEquals(12, frozen.getInt("duration"));
        assertEquals(pattern.duration(), frozen.getInt("duration"));
        assertEquals(54, frozen.getLong("energy_per_tick"));
        assertEquals(7, frozen.getLong("energy_output_per_tick"));
        assertEquals(2, rows.getCompound(0).getInt("amount"));
        assertEquals(54, rows.getCompound(1).getInt("amount"));
        for (int i = 0; i < inputs.size(); i++) {
            int perTick = rows.getCompound(i).getInt("amount");
            assertEquals(
                    (long) perTick * frozen.getInt("duration"),
                    pattern.totalFluidInput(inputs.getCompound(i).getInt("amount")));
        }
        FrozenRecipeFactory.scaleDefinition(frozen, 3);
        assertEquals(162, frozen.getLong("energy_per_tick"));
        assertEquals(6, rows.getCompound(0).getInt("amount"));
        assertEquals(162, rows.getCompound(1).getInt("amount"));
    }

    @Test
    void freezesDurationAndBothFeesWithoutChangingTheSource() {
        var source = FrozenRecipeRunTest.valid();
        var definition = source.getCompound("definition");
        definition.putLong("energy_per_tick", 5);
        var fluid = new CompoundTag();
        fluid.putString("id", "minecraft:water");
        fluid.putInt("amount", 125);
        definition.put("fluid_per_tick", fluid);
        FrozenRecipeRunTest.addHatch(source, HatchKind.ENERGY_INPUT);
        FrozenRecipeRunTest.addHatch(source, HatchKind.FLUID_INPUT);
        var before = definition.copy();
        var upgrades = new UpgradeSnapshot(8, Integer.MAX_VALUE, 3, 2, 3, 2, 1, 2);
        var frozen = FrozenRecipeFactory.applyUpgrades(definition, upgrades);
        source.put("definition", frozen);
        source.putInt("duration", frozen.getInt("duration"));
        var restored = FrozenRecipeRun.read(FrozenRecipeRun.read(source).save());

        assertEquals(before, definition);
        assertEquals(14, restored.duration());
        assertEquals(8, restored.energyPerTick());
        assertEquals(63, restored.definition().getCompound("fluid_per_tick").getInt("amount"));
        assertEquals(before.get("inputs"), restored.definition().get("inputs"));
        assertEquals(before.get("outputs"), restored.definition().get("outputs"));
    }

    @Test
    void laterUpgradeChangesOnlyAffectNewFreezes() {
        var source = FrozenRecipeRunTest.valid();
        var definition = source.getCompound("definition");
        definition.putLong("energy_per_tick", 100);
        FrozenRecipeRunTest.addHatch(source, HatchKind.ENERGY_INPUT);
        var upgraded = new UpgradeSnapshot(1, 1, 1771561, 1000000, 531441, 1000000, 1, 1);
        var paid = FrozenRecipeFactory.applyUpgrades(definition, upgraded);
        source.put("definition", paid);
        source.putInt("duration", paid.getInt("duration"));
        var saved = FrozenRecipeRun.read(source).save();
        var next = FrozenRecipeFactory.applyUpgrades(definition, UpgradeSnapshot.identity(2));
        assertEquals(20, next.getInt("duration"));
        assertEquals(100, next.getLong("energy_per_tick"));
        var restored = FrozenRecipeRun.read(saved);
        assertEquals(12, restored.duration());
        assertEquals(53, restored.energyPerTick());
    }

    @Test
    void rejectsFeeOverflowWithoutMutatingTheDefinition() {
        var definition = FrozenRecipeRunTest.valid().getCompound("definition");
        definition.putLong("energy_per_tick", Long.MAX_VALUE);
        var before = definition.copy();
        var upgrades = new UpgradeSnapshot(1, 1, 1, 1, 2, 1, 1, 1);

        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.applyUpgrades(definition, upgrades));
        assertEquals(before, definition);
        definition.remove("energy_per_tick");
        var fluid = new CompoundTag();
        fluid.putInt("amount", Integer.MAX_VALUE);
        definition.put("fluid_per_tick", fluid);
        var fluidUpgrades = new UpgradeSnapshot(1, 1, 1, 1, 1, 1, 2, 1);
        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.applyUpgrades(definition, fluidUpgrades));
        assertEquals(Integer.MAX_VALUE, definition.getCompound("fluid_per_tick").getInt("amount"));
    }

    @Test
    void aggregateAdmissionCapsTheUpgradedFluidFeeAtItsActualFrozenBoundary() {
        var upgrades = new UpgradeSnapshot(1, 2048, 1, 1, 1, 1, 2, 1);
        int admitted = FrozenRecipeFactory.aggregateFluidTickLimit(2048, 600_000, upgrades);
        var source = tickDefinition(0, 0, 600_000);
        var frozen = FrozenRecipeFactory.applyUpgrades(source, upgrades);
        var oversized = frozen.copy();

        assertEquals(1789, admitted);
        FrozenRecipeFactory.scaleDefinition(frozen, admitted);
        assertEquals(2_146_800_000, frozen.getCompound("fluid_per_tick").getInt("amount"));
        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.scaleDefinition(oversized, admitted + 1));
        assertEquals(600_000, source.getCompound("fluid_per_tick").getInt("amount"));
    }

    @Test
    void aggregateAdmissionRoundsTheIndividualFeeBeforeMultiplyingTheBatch() {
        var upgrades = new UpgradeSnapshot(1, 2048, 1, 1, 1, 1, 1, 2);
        int admitted = FrozenRecipeFactory.aggregateFluidTickLimit(2048, Integer.MAX_VALUE, upgrades);
        var frozen = FrozenRecipeFactory.applyUpgrades(tickDefinition(0, 0, Integer.MAX_VALUE), upgrades);

        assertEquals(1, admitted);
        assertEquals(1_073_741_824, frozen.getCompound("fluid_per_tick").getInt("amount"));
        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.scaleDefinition(frozen, admitted + 1));
        assertEquals(2147, FrozenRecipeFactory.aggregateFluidTickLimit(4096, 2_000_000, upgrades));
    }

    @Test
    void aggregateAdmissionUsesTheRoundedUpgradedEnergyCost() {
        long base = Long.MAX_VALUE / 4;
        var upgrades = new UpgradeSnapshot(1, 2048, 1, 1, 3, 2, 1, 1);
        int admitted = FrozenRecipeFactory.energyTickLimit(2048, base, 0, upgrades);
        var frozen = FrozenRecipeFactory.applyUpgrades(tickDefinition(base, 0, 0), upgrades);
        var oversized = frozen.copy();

        assertEquals(2, admitted);
        FrozenRecipeFactory.scaleDefinition(frozen, admitted);
        assertEquals(6_917_529_027_641_081_854L, frozen.getLong("energy_per_tick"));
        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.scaleDefinition(oversized, admitted + 1));
        var cheaper = new UpgradeSnapshot(1, 2048, 1, 1, 1, 2, 1, 1);
        assertEquals(7, FrozenRecipeFactory.energyTickLimit(2048, base, 0, cheaper));
    }

    @Test
    void aggregateAdmissionDoesNotApplyTheInputUpgradeToEnergyProduction() {
        long output = Long.MAX_VALUE / 3;
        var upgrades = new UpgradeSnapshot(1, 2048, 1, 1, 2, 1, 1, 1);
        int admitted = FrozenRecipeFactory.energyTickLimit(2048, 0, output, upgrades);
        var frozen = FrozenRecipeFactory.applyUpgrades(tickDefinition(0, output, 0), upgrades);
        var oversized = frozen.copy();

        assertEquals(3, admitted);
        assertEquals(output, frozen.getLong("energy_output_per_tick"));
        FrozenRecipeFactory.scaleDefinition(frozen, admitted);
        assertEquals(Long.MAX_VALUE - 1, frozen.getLong("energy_output_per_tick"));
        assertThrows(ArithmeticException.class, () -> FrozenRecipeFactory.scaleDefinition(oversized, admitted + 1));
    }

    @Test
    void aggregateAdmissionRejectsAnUnrepresentableSingleUpgradedRun() {
        var upgrades = new UpgradeSnapshot(1, 2048, 1, 1, 2, 1, 2, 1);

        assertEquals(0, FrozenRecipeFactory.energyTickLimit(2048, Long.MAX_VALUE, 0, upgrades));
        assertEquals(0, FrozenRecipeFactory.aggregateFluidTickLimit(2048, Integer.MAX_VALUE, upgrades));
        assertThrows(
                ArithmeticException.class,
                () -> FrozenRecipeFactory.applyUpgrades(tickDefinition(Long.MAX_VALUE, 0, 0), upgrades));
        assertThrows(
                ArithmeticException.class,
                () -> FrozenRecipeFactory.applyUpgrades(tickDefinition(0, 0, Integer.MAX_VALUE), upgrades));
    }

    private static CompoundTag tickDefinition(long energyInput, long energyOutput, int fluidInput) {
        var definition = FrozenRecipeRunTest.valid().getCompound("definition");
        if (energyInput > 0) {
            definition.putLong("energy_per_tick", energyInput);
        }
        if (energyOutput > 0) {
            definition.putLong("energy_output_per_tick", energyOutput);
        }
        if (fluidInput > 0) {
            var fluid = new CompoundTag();
            fluid.putString("id", "minecraft:water");
            fluid.putInt("amount", fluidInput);
            definition.put("fluid_per_tick", fluid);
        }

        return definition;
    }

    @Test
    void wideInputsAreAdmittedAndFrozenPerInstanceBeforeAggregation() {
        var combined = UpgradeSnapshot.compose(
                List.of(
                        new UpgradeSnapshot(1, 1, 1, 1, 715827883, 100, 715827883, 100),
                        new UpgradeSnapshot(1, 1, 1, 1, 3, 1, 3, 1)));
        assertEquals(3, FrozenRecipeFactory.energyTickLimit(3, 100, 0, combined));
        assertEquals(0, FrozenRecipeFactory.aggregateFluidTickLimit(3, 100, combined));
        var frozen = FrozenRecipeFactory.applyUpgrades(tickDefinition(100, 0, 1), combined);
        assertEquals(2147483649L, frozen.getLong("energy_per_tick"));
        assertEquals(21474837, frozen.getCompound("fluid_per_tick").getInt("amount"));
        assertEquals(21474837L * 20, PatternRecipeDefinition.executionCosts(20, combined).totalFluidInput(1));
        FrozenRecipeFactory.scaleDefinition(frozen, 3);
        assertEquals(6442450947L, frozen.getLong("energy_per_tick"));
        assertEquals(64424511, frozen.getCompound("fluid_per_tick").getInt("amount"));
    }
}
