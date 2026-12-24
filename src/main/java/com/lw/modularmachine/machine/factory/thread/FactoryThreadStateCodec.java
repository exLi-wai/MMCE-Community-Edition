package com.lw.modularmachine.machine.factory.thread;

import com.lw.modularmachine.api.upgrade.UpgradeSnapshot;
import com.lw.modularmachine.machine.upgrade.UpgradeSnapshotCodec;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

/** NBT codec for persistent factory channel intent. */
public final class FactoryThreadStateCodec {

    private static final String SNAPSHOT = "upgrade_snapshot";
    public static final String REFERENCE = "upgrade_snapshot_index";

    private FactoryThreadStateCodec() {}

    public static ListTag write(List<FactoryThreadState> threads) {
        if (threads == null) {
            throw new IllegalArgumentException("Missing factory thread list");
        }
        var result = new ListTag();
        // Publication shares immutable instances. Avoid splitting large modifier keys
        // for every channel.
        var encoded = new IdentityHashMap<UpgradeSnapshot, Integer>();
        // The first occurrence is the table entry. Compare encoded source factors
        // as well as the published effects for independently constructed snapshots.
        var firstRows = new HashMap<CompoundTag, Integer>();
        for (FactoryThreadState thread : threads) {
            if (thread == null) {
                throw new IllegalArgumentException("Null factory thread");
            }
            var tag = new CompoundTag();
            tag.putString("id", thread.threadId());
            tag.putString("machine", thread.machineId().toString());
            if (thread.lockedRecipe() != null) {
                tag.putString("locked_recipe", thread.lockedRecipe().toString());
            }
            tag.putBoolean("enabled", thread.enabled());
            tag.putInt("priority", thread.priority());
            tag.putInt("parallel_intent", thread.parallelIntent());
            tag.putBoolean("upgrade_active", thread.upgradeActive());
            tag.putInt("parallel_limit", thread.upgradeSnapshot().parallelLimit());
            tag.putLong("upgrade_revision", thread.upgradeRevision());
            Integer index = encoded.get(thread.upgradeSnapshot());
            if (index == null) {
                var snapshot = UpgradeSnapshotCodec.write(thread.upgradeSnapshot());
                index = firstRows.putIfAbsent(snapshot, result.size());
                if (index == null) {
                    index = result.size();
                    tag.put(SNAPSHOT, snapshot);
                }
                encoded.put(thread.upgradeSnapshot(), index);
            }
            if (index != result.size()) {
                tag.putInt(REFERENCE, index);
            }
            tag.putString("state", thread.state().name());
            tag.putString("reason", thread.reason().name());
            tag.putLong("revision", thread.revision());
            result.add(tag);
        }
        return result;
    }

    public static List<FactoryThreadState> read(ListTag tags) {
        if (tags == null) {
            throw new IllegalArgumentException("Missing factory thread list");
        }
        var result = new ArrayList<FactoryThreadState>(tags.size());
        var decoded = new HashMap<CompoundTag, UpgradeSnapshot>();
        var inactive = new IdentityHashMap<UpgradeSnapshot, Boolean>();
        for (int i = 0; i < tags.size(); i++) {
            if (!(tags.get(i) instanceof CompoundTag tag)) {
                throw new IllegalArgumentException("Invalid factory thread entry");
            }
            if (!tag.contains("id", Tag.TAG_STRING) || !tag.contains("machine", Tag.TAG_STRING) || tag.contains("locked_recipe") && !tag.contains("locked_recipe", Tag.TAG_STRING) || !tag.contains("enabled", Tag.TAG_BYTE) || !tag.contains("priority", Tag.TAG_INT) || !tag.contains("parallel_intent", Tag.TAG_INT) || !tag.contains("upgrade_active", Tag.TAG_BYTE) || tag.getByte("upgrade_active") < 0 || tag.getByte("upgrade_active") > 1 || !tag.contains("parallel_limit", Tag.TAG_INT) || !tag.contains("upgrade_revision", Tag.TAG_LONG) || !tag.contains("state", Tag.TAG_STRING) || !tag.contains("reason", Tag.TAG_STRING) || !tag.contains("revision", Tag.TAG_LONG)) {
                throw new IllegalArgumentException("Incomplete factory thread entry");
            }
            var lockedRecipe = tag.contains("locked_recipe") ? ResourceLocation.parse(tag.getString("locked_recipe")) : null;
            UpgradeSnapshot snapshot;
            if (tag.contains(REFERENCE)) {
                int index = tag.getInt(REFERENCE);
                if (!tag.contains(REFERENCE, Tag.TAG_INT) || tag.contains(SNAPSHOT) || index < 0 || index >= i || !tags.getCompound(index).contains(SNAPSHOT, Tag.TAG_COMPOUND)) {
                    throw new IllegalArgumentException("Invalid factory upgrade reference");
                }
                snapshot = result.get(index).upgradeSnapshot();
            } else if (tag.get(SNAPSHOT) instanceof CompoundTag body) {
                snapshot = decoded.computeIfAbsent(body, UpgradeSnapshotCodec::read);
            } else {
                throw new IllegalArgumentException("Missing factory upgrade snapshot");
            }
            var state = new FactoryThreadState(
                    tag.getString("id"),
                    ResourceLocation.parse(tag.getString("machine")),
                    lockedRecipe,
                    tag.getBoolean("enabled"),
                    tag.getInt("priority"),
                    tag.getInt("parallel_intent"),
                    tag.getLong("upgrade_revision"),
                    FactoryThreadState.State.valueOf(tag.getString("state")),
                    FactoryThreadState.Reason.valueOf(tag.getString("reason")),
                    tag.getLong("revision"),
                    snapshot,
                    tag.getBoolean("upgrade_active"));
            if (snapshot.parallelLimit() != tag.getInt("parallel_limit") || !state.upgradeActive() && !inactive
                    .computeIfAbsent(snapshot, value -> value.equals(UpgradeSnapshot.identity(value.revision())))) {
                throw new IllegalArgumentException("Factory upgrade snapshot does not match thread state");
            }
            result.add(state);
        }
        return List.copyOf(result);
    }
}
