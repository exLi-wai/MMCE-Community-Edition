package com.lw.modularmachine.machine.recipe.resource.keyed;

import com.lw.modularmachine.api.recipe.KeyedAmountRecipeData;
import com.lw.modularmachine.api.recipe.resource.RecipeResourceType;
import com.lw.modularmachine.machine.recipe.resource.RecipeResourceExecution;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import com.mojang.serialization.DynamicOps;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Optional;
import java.util.Set;

/** Each decode/scale/encode visit handles one routed native row. */
final class KeyedDefinitionFreeze implements RecipeResourceExecution.DefinitionFreeze {

    private CompoundTag definition;
    private RecipeResourceType<KeyedAmountRecipeData> type;
    private DynamicOps<Tag> ops;
    private final String[] fields;
    private final int instances;
    private final CompoundTag frozen = new CompoundTag();
    private Iterator<Tag> rows;
    private Iterator<String> keys;
    private CompoundTag legacy;
    private ListTag result = new ListTag();
    private int category;
    private final Set<ResourceLocation> legacyKeys = new HashSet<>();
    private boolean closed;
    private Status status = Status.PENDING;

    KeyedDefinitionFreeze(CompoundTag definition, int instances, RecipeResourceType<KeyedAmountRecipeData> type, HolderLookup.Provider registries) {
        if (instances < 1) {
            throw new IllegalArgumentException("Invalid frozen keyed instances");
        }
        this.definition = definition;
        this.type = type;
        this.instances = instances;
        ops = registries.createSerializationContext(NbtOps.INSTANCE);
        fields = new String[] { type.id().getPath() + "_input", type.id().getPath() + "_output" };
    }

    @Override
    public Status status() {
        return status;
    }

    @Override
    public Progress advance(int budget) {
        if (closed || budget < 0) {
            throw new IllegalArgumentException("Invalid keyed freeze budget");
        }
        int used = 0;
        while (status == Status.PENDING && used < budget) {
            used++;
            step();
        }
        return new Progress(status, used);
    }

    private void step() {
        if (rows == null && keys == null) {
            var field = definition.get(fields[category]);
            if (field instanceof ListTag list) {
                rows = list.iterator();
            } else if (field instanceof CompoundTag map) {
                legacy = map;
                keys = map.getAllKeys().iterator();
            } else if (field == null) {
                rows = Collections.emptyIterator();
            } else {
                throw new IllegalArgumentException("Invalid routed keyed field " + fields[category]);
            }
            return;
        }
        if (rows != null && rows.hasNext() || keys != null && keys.hasNext()) {
            var declaration = new CompoundTag();
            if (rows != null) {
                var single = new ListTag();
                single.add(rows.next());
                declaration.put(fields[category], single);
            } else {
                var single = new CompoundTag();
                var key = keys.next();
                single.put(key, legacy.get(key));
                declaration.put(fields[category], single);
            }
            var data = type.nativeCodec().codec().parse(ops, declaration).getOrThrow();
            var row = (category == 0 ? data.inputRows() : data.outputRows()).getFirst();
            if (keys != null && !legacyKeys.add(row.key())) {
                throw new IllegalArgumentException("Duplicate keyed resource ID");
            }
            result.add(
                    KeyedAmountRecipeData.Amount.CODEC
                            .encodeStart(ops, row.withAmount(Math.multiplyExact(row.amount(), instances))).getOrThrow());
            return;
        }
        if (!result.isEmpty()) {
            frozen.put(fields[category], result);
        }
        result = new ListTag();
        legacyKeys.clear();
        rows = null;
        keys = null;
        legacy = null;
        if (++category == fields.length) {
            status = Status.READY;
        }
    }

    @Override
    public Optional<CompoundTag> frozenFields() {
        if (closed || status != Status.READY) {
            throw new IllegalStateException("Incomplete keyed freeze");
        }
        return frozen.isEmpty() ? Optional.empty() : Optional.of(frozen);
    }

    @Override
    public void close() {
        closed = true;
        legacyKeys.clear();
        definition = null;
        type = null;
        ops = null;
        rows = null;
        keys = null;
        legacy = null;
        result = null;
    }
}
