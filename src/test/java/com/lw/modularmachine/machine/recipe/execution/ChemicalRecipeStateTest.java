package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.RecipeFailureAction;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ChemicalRecipeStateTest {

    private static CompoundTag declaration() {
        var data = FrozenRecipeRunTest.valid().getCompound("definition");
        data.put("outputs", new ListTag());
        var hydrogen = ResourceLocation.parse("mekanism:hydrogen");
        var chemicals = new ChemicalRecipeData(
                List.of(new ChemicalRequirement(hydrogen, 9007199254740993L, "feed")),
                List.of(new ChemicalRequirement(ResourceLocation.parse("mekanism:oxygen"), 9007199254740995L, "product")),
                List.of(new ChemicalRequirement(hydrogen, 2147483648L, "feed")));
        data.put("chemicals", ChemicalRecipeData.CODEC.encodeStart(NbtOps.INSTANCE, chemicals).getOrThrow());
        return data;
    }

    @Test
    void ignoredChemicalRowsKeepIndependentLongAmountsWhileRequiredInputsStayExact() {
        var chemical = ResourceLocation.parse("mekanism:oxygen");
        var rows = List.of(
                new ChemicalRequirement(chemical, 1),
                new ChemicalRequirement(chemical, Long.MAX_VALUE, "", 1, true),
                new ChemicalRequirement(chemical, Long.MAX_VALUE, "", 1, true));
        var data = new ChemicalRecipeData(List.of(), rows, List.of(), List.of());
        var encoded = ChemicalRecipeData.CODEC.encodeStart(NbtOps.INSTANCE, data).getOrThrow();
        assertEquals(data, ChemicalRecipeData.CODEC.parse(NbtOps.INSTANCE, encoded).getOrThrow());
        assertThrows(ArithmeticException.class, () -> new ChemicalRecipeData(rows, List.of(), List.of(), List.of()));
        var required = List.of(new ChemicalRequirement(chemical, 1), new ChemicalRequirement(chemical, Long.MAX_VALUE));
        assertThrows(ArithmeticException.class, () -> new ChemicalRecipeData(List.of(), required, List.of(), List.of()));
    }

    @Test
    void rejectsFractionalUnknownAndOverflowingChemicalDeclarations() {
        for (var amount : List
                .of(DoubleTag.valueOf(1.5), LongTag.valueOf(0), LongTag.valueOf(-1), StringTag.valueOf("1000"))) {
            var source = paidChemicalRun();
            source.getCompound("definition").getCompound("chemicals").getList("inputs", Tag.TAG_COMPOUND).getCompound(0)
                    .put("amount", amount);
            assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(source));
        }
        var source = paidChemicalRun();
        var rows = source.getCompound("definition").getCompound("chemicals").getList("inputs", Tag.TAG_COMPOUND);
        rows.getCompound(0).putLong("amount", Long.MAX_VALUE);
        rows.add(rows.getCompound(0).copy());
        assertThrows(RuntimeException.class, () -> FrozenRecipeRun.read(source));
        var unknown = paidChemicalRun();
        unknown.getCompound("definition").getCompound("chemicals").putBoolean("ignore_output", true);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(unknown));
        var empty = paidChemicalRun();
        empty.getCompound("definition").remove("chemicals");
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(empty));
    }

    private static CompoundTag paidChemicalRun() {
        var source = FrozenRecipeRunTest.valid();
        source.put("definition", declaration());
        source.putInt("input_group", 7);
        var hatches = new ListTag();
        hatches.add(hatch("feed", "CHEMICAL_INPUT", "feed", 7));
        hatches.add(hatch("product", "CHEMICAL_OUTPUT", "product", InputGroup.SHARED));
        source.put("ports", hatches);

        return source;
    }

    @Test
    void paidChemicalRunSurvivesFailureProgressAndPendingRecoveryWithoutItemHatches() {
        var source = paidChemicalRun();
        var run = FrozenRecipeRun.read(source);
        source.getCompound("definition").getCompound("chemicals").getList("per_tick", Tag.TAG_COMPOUND).getCompound(0)
                .putLong("amount", 1);
        assertEquals(2147483648L, run.chemicalPerTick().getFirst().amount());
        assertThrows(UnsupportedOperationException.class, () -> run.chemicalPerTick().clear());
        var progressed = run.advanced(1, 12).afterResourceFailure(2, RecipeFailureAction.DECREASE);
        var restored = FrozenRecipeRun.read(progressed.save());
        assertEquals(11, restored.progress());
        assertEquals(run.runId(), restored.runId());
        assertEquals(7, restored.inputGroup());
        assertEquals(run.chemicalPerTick(), restored.chemicalPerTick());

        var pending = restored.advanced(3, 9).finished();
        var recovered = FrozenRecipeRun.read(pending.save());
        assertEquals(pending.save(), recovered.save());
        assertEquals(9007199254740995L, recovered.chemicalOutputs().getFirst().amount());
        assertEquals("product", recovered.chemicalOutputs().getFirst().selector());
        assertTrue(recovered.definition().getList("outputs", Tag.TAG_COMPOUND).isEmpty());

        var changedGroup = recovered.save();
        var recoveredHatches = changedGroup.getList("ports", Tag.TAG_COMPOUND);
        recoveredHatches.add(hatch("other", "CHEMICAL_INPUT", "other", 7));
        recoveredHatches.getCompound(0).putInt("input_group", 8);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(changedGroup));
        recoveredHatches.getCompound(0).putInt("input_group", InputGroup.SHARED);
        assertEquals(7, FrozenRecipeRun.read(changedGroup).inputGroup());
    }

    private static CompoundTag hatch(String id, String kind, String selector, int group) {
        var hatch = new CompoundTag();
        hatch.putString("id", id);
        hatch.putString("kind", kind);
        hatch.putString("selector", selector);
        hatch.putInt("input_group", group);

        return hatch;
    }
}
