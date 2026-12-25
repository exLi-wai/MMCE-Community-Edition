package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;
import com.lw.modularmachine.machine.network.pattern.PatternContainerRef;
import com.lw.modularmachine.machine.network.pattern.PatternProviderReference;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FrozenPatternInputTest {

    private static PatternRunSources.Binding binding(String selector) {
        var provider = new PatternProviderReference(
                ResourceLocation.parse("minecraft:overworld"),
                BlockPos.ZERO,
                new UUID(3, 4));
        return new PatternRunSources.Binding(
                provider,
                new PatternContainerRef(provider.provider(), 0, 1),
                new UUID(5, 6),
                selector);
    }

    private static CompoundTag patternRun(String selector, String... roles) {
        var data = FrozenRecipeRunTest.valid();
        // This machine has a physical output bus but no ordinary input bus.
        data.getList("ports", Tag.TAG_COMPOUND).removeFirst();
        var pattern = binding(selector).save();
        var kinds = new ListTag();
        for (String role : roles) {
            kinds.add(StringTag.valueOf(role));
        }
        pattern.put("kinds", kinds);
        data.put("pattern_inputs", pattern);
        return data;
    }

    @Test
    void itemPatternInputSurvivesFreezeProgressAndRestoreWithoutAddingStructuralHatches() {
        var run = FrozenRecipeRun.read(patternRun("", "ITEM_INPUT", "FLUID_INPUT"));
        assertEquals(Map.of("out", HatchKind.ITEM_OUTPUT), run.logicalHatches());
        assertTrue(run.matchesPatternSource(binding("")));
        var restored = FrozenRecipeRun.read(run.advanced(1).save());
        assertTrue(run.sameRecipe(restored));
        assertEquals(run.logicalHatches(), restored.logicalHatches());
        assertTrue(restored.matchesPatternSource(binding("")));
        assertTrue(FrozenRecipeRun.read(restored.advanced(2, 20).finished().save()).matchesPatternSource(binding("")));
    }

    @Test
    void missingOrReboundSourceCannotTurnPatternRunIntoOrdinaryRun() {
        var run = FrozenRecipeRun.read(patternRun("feed", "ITEM_INPUT"));
        assertFalse(run.matchesPatternSource(null));
        assertFalse(run.matchesPatternSource(binding("other")));
        var original = binding("feed");
        var replacement = new PatternRunSources.Binding(
                original.provider(),
                new PatternContainerRef(original.provider().provider(), 0, 2),
                original.job(),
                original.selector());
        assertFalse(run.matchesPatternSource(replacement));
        assertFalse(FrozenRecipeRun.read(FrozenRecipeRunTest.valid()).matchesPatternSource(original));
    }

    @Test
    void chemicalPatternRoleValidatesItsSelectorWithoutAnOrdinaryChemicalHatch() {
        var data = patternRun("feed", "ITEM_INPUT", "CHEMICAL_INPUT");
        var fee = new CompoundTag();
        fee.putString("chemical", "mekanism:hydrogen");
        fee.putLong("amount", 100);
        fee.putString("selector", "feed");
        var rows = new ListTag();
        rows.add(fee);
        var chemicals = new CompoundTag();
        chemicals.put("per_tick", rows);
        data.getCompound("definition").put("chemicals", chemicals);
        var restored = FrozenRecipeRun.read(FrozenRecipeRun.read(data).save());
        assertEquals("feed", restored.chemicalPerTick().getFirst().selector());
        fee.putString("selector", "other");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(data));
    }

    @Test
    void patternInputsNeverSatisfyOutputRolesOrPermitDuplicateKinds() {
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(patternRun("", "ITEM_OUTPUT")));
        assertThrows(
                IllegalArgumentException.class,
                () -> FrozenRecipeRun.read(patternRun("", "ITEM_INPUT", "ITEM_INPUT")));
        var data = patternRun("", "ITEM_INPUT");
        data.put("ports", new ListTag());
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(data));
        var missing = patternRun("", "ITEM_INPUT");
        missing.getCompound("pattern_inputs").remove("provider");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(missing));
    }
}
