package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;
import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRunTest;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryRunSetCodecTest {

    @Test
    void roundTripsFrozenRuns() {
        var run = FrozenRecipeRun.read(FrozenRecipeRunTest.valid());
        var restored = FactoryRunSetCodec.read(FactoryRunSetCodec.write(FactoryRunSet.empty().add(run)), null);
        assertEquals(run.runId(), restored.runs().get(0).runId());
        assertEquals(run.save(), restored.runs().get(0).save());
        assertEquals(5, restored.runs().get(0).save().getInt("schema"));
    }

    @Test
    void previousRunSchemaRemainsInertAndLosslessBesidePaidSchemaFour() {
        var previous = valid(2);
        previous.putInt("schema", 3);
        var rejected = entry(previous);
        var original = rejected.copy();
        var source = new ListTag();
        source.add(entry(valid(1)));
        source.add(rejected);
        var restored = FactoryRunSetCodec.read(source, null);
        assertEquals(List.of(new UUID(9, 1)), restored.runs().stream().map(FrozenRecipeRun::runId).toList());
        assertEquals(original, restored.rejectedEntries().getFirst().payload());
        assertEquals(original, FactoryRunSetCodec.write(restored).getCompound(1));
    }

    @Test
    void persistsMoreThanTheFormerRunLimit() {
        var runs = new ArrayList<FrozenRecipeRun>();
        for (int index = 0; index < 300; index++) {
            var data = FrozenRecipeRunTest.valid();
            data.putUUID("run_id", new UUID(2, index + 1));
            runs.add(FrozenRecipeRun.read(data));
        }

        var restored = FactoryRunSetCodec.read(FactoryRunSetCodec.write(FactoryRunSet.ofRuns(runs)), null);
        assertEquals(300, restored.runs().size());
        assertEquals(runs.getLast().runId(), restored.runs().getLast().runId());
    }

    @Test
    void rejectsWrongEntryShape() {
        var list = new ListTag();
        list.add(StringTag.valueOf("wrong"));
        assertThrows(IllegalArgumentException.class, () -> FactoryRunSetCodec.read(list, null));
    }

    @Test
    void isolatesUnsupportedNestedRunAndPreservesItsOriginalEntry() {
        var first = valid(1);
        var invalid = valid(2);
        invalid.putInt("schema", 99);
        var rejected = entry(invalid);
        rejected.putString("original_marker", "preserved");
        var expected = rejected.copy();
        var source = new ListTag();
        source.add(entry(first));
        source.add(rejected);
        source.add(entry(valid(3)));

        var restored = FactoryRunSetCodec.read(source, null);
        assertEquals(
                List.of(new UUID(9, 1), new UUID(9, 3)),
                restored.runs().stream().map(FrozenRecipeRun::runId).toList());
        assertEquals(1, restored.rejectedEntries().size());
        assertEquals(expected, restored.rejectedEntries().getFirst().payload());
        rejected.putString("original_marker", "caller changed");
        restored.rejectedEntries().getFirst().payload().putString("original_marker", "getter changed");
        assertEquals(expected, restored.rejectedEntries().getFirst().payload());
        assertThrows(UnsupportedOperationException.class, () -> restored.rejectedEntries().clear());

        var saved = FactoryRunSetCodec.write(restored);
        assertEquals(expected, saved.getCompound(2));
        var reread = FactoryRunSetCodec.read(saved, null);
        assertEquals(2, reread.runs().size());
        assertEquals(expected, reread.rejectedEntries().getFirst().payload());
    }

    @Test
    void duplicateNestedUuidsAreAllQuarantinedInsteadOfChoosingOne() {
        var first = entry(valid(1));
        var duplicate = first.copy();
        duplicate.getCompound("run").putInt("progress", 5);
        var source = new ListTag();
        source.add(first);
        source.add(entry(valid(2)));
        source.add(duplicate);

        var restored = FactoryRunSetCodec.read(source, null);

        assertEquals(List.of(new UUID(9, 2)), restored.runs().stream().map(FrozenRecipeRun::runId).toList());
        assertEquals(
                List.of(first, duplicate),
                restored.rejectedEntries().stream().map(FactoryRunSet.RejectedEntry::payload).toList());
        assertEquals(2, FactoryRunSetCodec.read(FactoryRunSetCodec.write(restored), null).rejectedEntries().size());
    }

    @Test
    void malformedEntryRemainsInertAndLosslessBesideValidRuns() {
        var malformed = new CompoundTag();
        malformed.putString("run", "unsupported original data");
        malformed.putLong("paid_marker", Long.MAX_VALUE);
        var source = new ListTag();
        source.add(malformed);
        source.add(entry(valid(1)));

        var restored = FactoryRunSetCodec.read(source, null);

        assertEquals(1, restored.runs().size());
        assertEquals(malformed, restored.rejectedEntries().getFirst().payload());
        assertEquals(malformed, FactoryRunSetCodec.write(restored).getCompound(1));
    }

    @Test
    void immutableRunMutationsRetainRejectedPaidEntriesAfterLastValidRunLeaves() {
        var invalid = valid(7);
        invalid.putInt("schema", 99);
        var source = new ListTag();
        source.add(entry(valid(1)));
        source.add(entry(valid(2)));
        source.add(entry(invalid));
        var restored = FactoryRunSetCodec.read(source, null);
        var first = restored.runs().getFirst();
        var second = restored.runs().getLast();
        var third = FrozenRecipeRun.read(valid(3));

        var changed = restored.add(third).replace(first.advanced(1)).replaceAll(Map.of(second.runId(), second.advanced(1)))
                .remove(third.runId()).applyFailureDecisions(Map.of(), Set.of(second.runId())).remove(first.runId());

        assertTrue(changed.runs().isEmpty());
        assertTrue(changed.hasRejectedEntries());
        assertFalse(changed.isEmpty());
        assertEquals(entry(invalid), FactoryRunSetCodec.write(changed).getCompound(0));
        assertThrows(IllegalArgumentException.class, () -> changed.add(FrozenRecipeRun.read(valid(7))));
        assertEquals(3, FactoryRunSetCodec.write(restored).size());
    }

    private static CompoundTag valid(int id) {
        var result = FrozenRecipeRunTest.valid();
        result.putUUID("run_id", new UUID(9, id));
        return result;
    }

    private static CompoundTag entry(CompoundTag run) {
        var result = new CompoundTag();
        result.put("run", run);
        return result;
    }
}
