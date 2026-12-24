package com.lw.modularmachine.machine.factory.run;

import com.lw.modularmachine.machine.recipe.execution.FrozenRecipeRun;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Strict container decoding with isolated, lossless rejection of nested paid runs. */
public final class FactoryRunSetCodec {

    private FactoryRunSetCodec() {}

    public static ListTag write(FactoryRunSet set) {
        if (set == null) {
            throw new IllegalArgumentException("Missing factory run set");
        }
        var result = new ListTag();
        for (var run : set.runs()) {
            var entry = new CompoundTag();
            entry.put("run", run.save());
            result.add(entry);
        }
        for (var rejected : set.rejectedEntries()) {
            result.add(rejected.payload());
        }
        return result;
    }

    public static FactoryRunSet read(ListTag list, HolderLookup.Provider registries) {
        requireList(list);
        var duplicates = new HashSet<UUID>();
        collectRunIds(list, new HashSet<>(), duplicates);
        return read(list, registries, null, duplicates);
    }

    static void requireList(ListTag list) {
        if (list == null || !list.isEmpty() && list.getElementType() != Tag.TAG_COMPOUND) {
            throw new IllegalArgumentException("Invalid factory run set list");
        }
    }

    /** Include invalid entries with a readable UUID so no accepted run aliases their sidecar state. */
    static void collectRunIds(ListTag list, Set<UUID> seen, Set<UUID> duplicates) {
        requireList(list);
        for (int index = 0; index < list.size(); index++) {
            var entry = list.getCompound(index);
            if (entry.contains("run", Tag.TAG_COMPOUND)) {
                var run = entry.getCompound("run");
                if (run.hasUUID("run_id") && !seen.add(run.getUUID("run_id"))) {
                    duplicates.add(run.getUUID("run_id"));
                }
            }
        }
    }

    static FactoryRunSet read(ListTag list, HolderLookup.Provider registries, ResourceLocation expectedMachine, Set<UUID> duplicates) {
        requireList(list);
        var runs = new ArrayList<FrozenRecipeRun>(list.size());
        var rejected = new ArrayList<FactoryRunSet.RejectedEntry>();
        for (int i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            try {
                if (!entry.contains("run", Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException("Invalid factory run set entry");
                }
                var data = entry.getCompound("run");
                if (data.hasUUID("run_id") && duplicates.contains(data.getUUID("run_id"))) {
                    throw new IllegalArgumentException("Duplicate factory run UUID");
                }
                var run = FrozenRecipeRun.read(data, registries);
                if (expectedMachine != null && !run.machineId().equals(expectedMachine)) {
                    throw new IllegalArgumentException("Factory run machine differs from its thread");
                }
                runs.add(run);
            } catch (RuntimeException invalid) {
                String reason = invalid.getMessage() == null ? invalid.getClass().getSimpleName() : invalid.getMessage();
                rejected.add(new FactoryRunSet.RejectedEntry(entry, reason));
            }
        }
        return FactoryRunSet.recovered(runs, rejected);
    }
}
