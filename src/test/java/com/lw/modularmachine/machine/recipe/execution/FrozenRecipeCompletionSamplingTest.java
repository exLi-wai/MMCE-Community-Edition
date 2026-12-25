package com.lw.modularmachine.machine.recipe.execution;

import com.lw.modularmachine.machine.component.HatchKind;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrozenRecipeCompletionSamplingTest {

    @Test
    void zeroAndOneWorkKeepPartialSamplingPrivateAndTransitionsShareTheOwner() {
        var source = source();
        var run = FrozenRecipeRun.read(source);
        assertFalse(run.completionOutputsReady());
        assertEquals(0, run.advanceCompletionOutputs(0));
        assertFalse(run.completionOutputsReady());
        assertEquals(source, run.save());
        assertEquals(1, run.advanceCompletionOutputs(1));
        assertFalse(run.completionOutputsReady());
        assertEquals(source, run.save());
        var transitioned = run.advanced(1);
        int work = drain(transitioned, 1);
        assertTrue(work > 128 && work < 400);
        assertTrue(run.completionOutputsReady());
        assertEquals(0, run.advanceCompletionOutputs(1));
        assertFalse(run.save().contains("outputs"));
        assertFalse(run.save().contains("fluid_outputs"));
        var completed = transitioned.advanced(2, transitioned.duration()).finished();
        assertTrue(completed.pendingOutput() && completed.completionOutputsReady());
        assertExpected(source, completed.save());
        assertEquals(source.getUUID("run_id"), completed.runId());
        assertEquals(source.getLong("random_seed"), completed.randomSeed());
    }

    @Test
    void partialSaveRecoveryRestartsTheSamePureStreamsWithoutSavingScratch() {
        var source = source();
        var run = FrozenRecipeRun.read(source);
        assertEquals(17, run.advanceCompletionOutputs(17));
        assertFalse(run.completionOutputsReady());
        var saved = run.save();
        assertEquals(source, saved);
        var recovered = FrozenRecipeRun.read(saved);
        assertFalse(recovered.completionOutputsReady());
        drain(run, 1);
        drain(recovered, 7);
        var first = run.advanced(25, run.duration()).finished().save();
        var second = recovered.advanced(25, recovered.duration()).finished().save();
        assertEquals(first, second);
        assertExpected(source, first);
    }

    @Test
    void finishedReusesCompletedStreamsAndCopiesEveryPublishedNbtResult() {
        var source = source();
        var run = FrozenRecipeRun.read(source);
        drain(run, 3);
        run = run.advanced(30, run.duration());
        var first = run.finished();
        var second = run.finished();
        assertNotSame(first, second);
        assertEquals(first.save(), second.save());
        assertSame(first, first.finished());
        var expected = second.save();
        var changed = first.save();
        changed.getList("outputs", Tag.TAG_COMPOUND).getCompound(0).putLong("amount", 1);
        changed.getList("fluid_outputs", Tag.TAG_COMPOUND).getCompound(0).putInt("amount", 1);
        assertEquals(expected, first.save());
        assertEquals(expected, second.save());
        assertEquals(expected, run.finished().save());
        assertEquals(0, first.advanceCompletionOutputs(1));
    }

    @Test
    void publicRecoveryStillValidatesTheExactDeterministicOutputs() {
        var source = source();
        // The legacy direct transition remains a compatibility drain of the same
        // cursor; production prepares it before acquiring the last paid tick.
        var pending = FrozenRecipeRun.read(source).advanced(30, 20).finished();
        var saved = pending.save();
        var recovered = FrozenRecipeRun.read(saved);
        assertTrue(recovered.completionOutputsReady());
        assertEquals(0, recovered.advanceCompletionOutputs(0));
        assertEquals(saved, recovered.save());
        var itemForgery = saved.copy();
        var item = itemForgery.getList("outputs", Tag.TAG_COMPOUND).getCompound(0);
        item.putLong("amount", item.getLong("amount") + 1);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(itemForgery));
        var fluidForgery = saved.copy();
        var fluid = fluidForgery.getList("fluid_outputs", Tag.TAG_COMPOUND).getCompound(0);
        fluid.putInt("amount", fluid.getInt("amount") + 1);
        assertThrows(IllegalArgumentException.class, () -> FrozenRecipeRun.read(fluidForgery));
    }

    private static int drain(FrozenRecipeRun run, int allowance) {
        int total = 0;
        while (!run.completionOutputsReady()) {
            assertEquals(0, run.advanceCompletionOutputs(0));
            int used = run.advanceCompletionOutputs(allowance);
            assertTrue(used > 0 && used <= allowance);
            total += used;
            assertTrue(total < 1000, "A small completion stream did not terminate");
        }
        return total;
    }

    private static void assertExpected(CompoundTag source, CompoundTag completed) {
        var definition = source.getCompound("definition");
        assertEquals(FrozenRecipeSampling.sampledOutputs(definition.getList("outputs", Tag.TAG_COMPOUND),
                source.getLong("random_seed"), source.getInt("parallel_instances")), completed.get("outputs"));
        assertEquals(FrozenRecipeSampling.sampledFluids(definition.getList("fluid_outputs", Tag.TAG_COMPOUND),
                source.getLong("random_seed"), source.getInt("parallel_instances"), false), completed.get("fluid_outputs"));
    }

    private static CompoundTag source() {
        var source = FrozenRecipeRunTest.valid();
        source.putInt("parallel_instances", 128);
        source.putLong("random_seed", 91287);
        var definition = source.getCompound("definition");
        definition.putLong("random_seed", 91287);
        var item = definition.getList("outputs", Tag.TAG_COMPOUND).getCompound(0);
        item.putDouble("chance", 0.5);
        var fixed = item.copy();
        fixed.getCompound("stack").putString("id", "minecraft:emerald");
        fixed.putDouble("chance", 1);
        fixed.putBoolean("parallel_unaffected", true);
        definition.getList("outputs", Tag.TAG_COMPOUND).add(fixed);
        var fluid = new CompoundTag();
        fluid.putString("id", "minecraft:water");
        fluid.putInt("amount", 128);
        fluid.putDouble("chance", 0.5);
        var fluids = new ListTag();
        fluids.add(fluid);
        definition.put("fluid_outputs", fluids);
        FrozenRecipeRunTest.addHatch(source, HatchKind.FLUID_OUTPUT);
        return source;
    }
}
