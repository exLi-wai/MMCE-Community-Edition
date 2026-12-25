package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRecipeData;
import com.lw.modularmachine.api.recipe.resource.chemical.ChemicalRequirement;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrozenChemicalCompletionSamplingTest {

    private static final ResourceLocation HYDROGEN = ResourceLocation.parse("mekanism:hydrogen");
    private static final ResourceLocation OXYGEN = ResourceLocation.parse("mekanism:oxygen");

    @Test
    void completionDrawsUseOneWorkPerVisitAndDoNotChangePaidState() {
        int instances = 128;
        var rows = List.of(new ChemicalRequirement(HYDROGEN, instances * 7L, "product", 0.5));
        var run = pending(rows, instances, 918273);
        var before = run.save();
        assertFalse(run.chemicalOutputsReady());
        for (int repeat = 0; repeat < 16; repeat++) {
            assertEquals(0, run.advanceChemicalOutputs(0));
            assertFalse(run.chemicalOutputsReady());
            assertEquals(before, run.save());
        }
        for (int visit = 0; visit < instances + 3; visit++) {
            assertFalse(run.chemicalOutputsReady());
            assertEquals(1, run.advanceChemicalOutputs(1));
            assertEquals(before, run.save());
        }
        assertTrue(run.chemicalOutputsReady());
        assertEquals(reference(rows, instances, 918273), run.chemicalOutputs());
    }

    @Test
    void savedPartialCompletionRestartsDeterministicallyWithDifferentSlices() {
        int instances = 64;
        var rows = List.of(
                new ChemicalRequirement(HYDROGEN, 192, "product", 0.25),
                new ChemicalRequirement(OXYGEN, 320, "product", 0.75, true),
                new ChemicalRequirement(HYDROGEN, 128, "product", 0),
                new ChemicalRequirement(OXYGEN, 448, "product", 1));
        var original = pending(rows, instances, 717171);
        assertEquals(13, original.advanceChemicalOutputs(13));
        assertFalse(original.chemicalOutputsReady());
        var restored = FrozenRecipeRun.read(original.save());
        assertFalse(restored.chemicalOutputsReady());
        while (!original.chemicalOutputsReady()) {
            assertTrue(original.advanceChemicalOutputs(1) <= 1);
        }
        while (!restored.chemicalOutputsReady()) {
            int used = restored.advanceChemicalOutputs(7);
            assertTrue(used > 0 && used <= 7);
        }
        assertEquals(reference(rows, instances, 717171), original.chemicalOutputs());
        assertEquals(original.chemicalOutputs(), restored.chemicalOutputs());
        assertEquals(original.save(), restored.save());
    }

    @Test
    void completedResultsAreImmutableCachedAndDoNotSpendMoreWork() {
        var run = pending(List.of(new ChemicalRequirement(HYDROGEN, 128, "product", 0.5)), 128, 42);
        run.advanceChemicalOutputs(17);
        var result = run.chemicalOutputs();
        assertTrue(run.chemicalOutputsReady());
        assertSame(result, run.chemicalOutputs());
        assertEquals(0, run.advanceChemicalOutputs(0));
        assertEquals(0, run.advanceChemicalOutputs(Integer.MAX_VALUE));
        assertThrows(UnsupportedOperationException.class, result::clear);
        assertEquals(result, FrozenRecipeRun.read(run.save()).chemicalOutputs());
    }

    @Test
    void emptyAndDeterministicCompletionDoNotEnumerateParallelInstances() {
        var empty = pending(List.of(), Integer.MAX_VALUE, 1);
        assertTrue(empty.chemicalOutputsReady());
        assertEquals(0, empty.advanceChemicalOutputs(1));
        assertTrue(empty.chemicalOutputs().isEmpty());
        var deterministic = pending(
                List.of(
                        new ChemicalRequirement(HYDROGEN, Integer.MAX_VALUE, "product", 0),
                        new ChemicalRequirement(OXYGEN, Integer.MAX_VALUE, "product", 1)),
                Integer.MAX_VALUE,
                1);
        assertEquals(5, deterministic.advanceChemicalOutputs(5));
        assertTrue(deterministic.chemicalOutputsReady());
        assertEquals(
                List.of(new ChemicalRequirement(OXYGEN, Integer.MAX_VALUE, "product", 1)),
                deterministic.chemicalOutputs());
    }

    @Test
    void liveRunsCannotInitializeCompletionSamplingAndNegativeWorkIsRejected() {
        var running = FrozenRecipeRun.read(FrozenRecipeRunTest.valid());
        assertThrows(IllegalStateException.class, running::chemicalOutputsReady);
        assertThrows(IllegalStateException.class, () -> running.advanceChemicalOutputs(0));
        assertThrows(IllegalStateException.class, running::chemicalOutputs);
        var pending = pending(List.of(new ChemicalRequirement(HYDROGEN, 3, "product", 0.5)), 1, 2);
        var before = pending.save();
        assertThrows(IllegalArgumentException.class, () -> pending.advanceChemicalOutputs(-1));
        assertFalse(pending.chemicalOutputsReady());
        assertEquals(before, pending.save());
    }

    private static FrozenRecipeRun pending(List<ChemicalRequirement> rows, int instances, long seed) {
        var source = FrozenRecipeRunTest.valid();
        source.putInt("parallel_instances", instances);
        source.putLong("random_seed", seed);
        var chemicals = new ChemicalRecipeData(List.of(), rows, List.of(), List.of());
        source.getCompound("definition")
                .put("chemicals", ChemicalRecipeData.CODEC.encodeStart(NbtOps.INSTANCE, chemicals).getOrThrow());
        var hatch = new CompoundTag();
        hatch.putString("id", "chemical_product");
        hatch.putString("kind", "CHEMICAL_OUTPUT");
        hatch.putString("selector", "product");
        source.getList("ports", Tag.TAG_COMPOUND).add(hatch);
        return FrozenRecipeRun.read(source).advanced(1, 20).finished();
    }

    private static List<ChemicalRequirement> reference(List<ChemicalRequirement> rows, int instances, long seed) {
        var random = new Random(seed ^ 0x67E95C90FD643253L);
        var sampled = new ArrayList<ChemicalRequirement>();
        for (var row : rows) {
            int successes = row.chance() == 1 ? instances : 0;
            if (row.chance() > 0 && row.chance() < 1) {
                for (int draw = 0; draw < instances; draw++) {
                    if (random.nextDouble() < row.chance()) {
                        successes++;
                    }
                }
            }
            if (successes > 0) {
                sampled.add(
                        new ChemicalRequirement(
                                row.chemical(),
                                row.amount() / instances * successes,
                                row.selector(),
                                1,
                                row.ignoreOutputCheck()));
            }
        }
        return sampled;
    }
}
