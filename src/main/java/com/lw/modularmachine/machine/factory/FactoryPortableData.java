package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.machine.controller.ownership.ControllerOwnershipState;
import com.lw.modularmachine.machine.factory.thread.FactoryThreadStateCodec;
import com.lw.modularmachine.registry.MachineDataComponents;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Internal server-side transport for a factory drop. */
public final class FactoryPortableData {

    private static final String PACKED = "mmcece_factory_packed_v1";
    private static final String CARRIED = "mmcece_factory_item_v1";
    // Previously issued drops may still refer to the world store. Never allocate
    // new entries.
    private static final String STORED = "mmcece_factory_stored_v1";
    // Leave room in inventory packets and serverbound item requests.
    private static final int INLINE_BYTES = 24 * 1024;
    private static final int DECODE_BUDGET = 64 * 1024 * 1024;

    private FactoryPortableData() {}

    /**
     * Takes ownership of the fresh portable tag, including paid and opaque run
     * entries.
     */
    public static CompoundTag pack(ItemStack stack, CompoundTag data) {
        long size = portableSize(data, DECODE_BUDGET / 2);
        if (size <= INLINE_BYTES) {
            return data;
        }
        var envelope = ControllerOwnershipState.load(data).clientTag();
        if (data.contains("machine", Tag.TAG_STRING)) {
            envelope.putString("machine", data.getString("machine"));
        }
        byte[] compressed = size <= DECODE_BUDGET / 2 ? inline(data) : null;
        if (compressed != null) {
            envelope.putByteArray(PACKED, compressed);
        } else {
            var id = UUID.randomUUID();
            envelope.putUUID(CARRIED, id);
            var payload = new CompoundTag();
            payload.putBoolean("compact", true);
            payload.put("data", data);
            stack.set(MachineDataComponents.FACTORY_DROP.get(), new FactoryDropState(id, payload));
        }
        return envelope;
    }

    /**
     * Count logical NBT occurrences, including shared values, without overflowing
     * int aggregates.
     */
    static long sizeUpTo(Tag tag, long limit) {
        long size;
        if (tag instanceof CompoundTag compound) {
            size = 48;
            for (String key : compound.getAllKeys()) {
                size += 64L + 2L * key.length();
                if (size > limit) {
                    break;
                }
                size += sizeUpTo(compound.get(key), limit - size);
                if (size > limit) {
                    break;
                }
            }
        } else if (tag instanceof ListTag list) {
            size = 37L + 4L * list.size();
            for (var entry : list) {
                if (size > limit) {
                    break;
                }
                size += sizeUpTo(entry, limit - size);
            }
        } else if (tag instanceof StringTag string) {
            size = 36L + 2L * string.getAsString().length();
        } else if (tag instanceof ByteArrayTag bytes) {
            size = 24L + bytes.size();
        } else if (tag instanceof IntArrayTag ints) {
            size = 24L + 4L * ints.size();
        } else if (tag instanceof LongArrayTag longs) {
            size = 24L + 8L * longs.size();
        } else {
            size = tag.sizeInBytes();
        }
        return size;
    }

    // Keep the inline budget conservative even for highly compressible snapshots.
    // References remain intact all the way through placement and chunk loading.
    private static long portableSize(CompoundTag data, long limit) {
        long size = sizeUpTo(data, limit);
        var rows = data.getList("threads", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size() && size <= limit; i++) {
            var row = rows.getCompound(i);
            if (row.contains(FactoryThreadStateCodec.REFERENCE)) {
                int index = row.getInt(FactoryThreadStateCodec.REFERENCE);
                if (index < 0 || index >= i || !(rows.getCompound(index).get("upgrade_snapshot") instanceof CompoundTag snapshot)) {
                    return limit + 1;
                }
                size += sizeUpTo(snapshot, limit - size);
            }
        }
        return size;
    }

    private static byte[] inline(CompoundTag data) {
        try {
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(data, bytes);
            if (bytes.size() <= INLINE_BYTES) {
                return bytes.toByteArray();
            }
        } catch (IOException invalid) {
            // Fall through to the item-owned component.
        }
        return null;
    }

    static boolean requiresServerStack(ItemStack stack) {
        var envelope = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        return envelope != null && envelope.contains(CARRIED);
    }

    public static boolean packed(CompoundTag tag) {
        return tag.contains(PACKED) || tag.contains(STORED) || tag.contains(CARRIED);
    }

    /**
     * Resolve before placement. Unknown or invalid references must leave the stack
     * untouched.
     */
    public static CompoundTag resolve(ServerLevel level, ItemStack stack, CompoundTag envelope) {
        if (!packed(envelope)) {
            return envelope;
        }
        CompoundTag data;
        if (envelope.contains(CARRIED)) {
            var state = stack.get(MachineDataComponents.FACTORY_DROP.get());
            if (state == null || !envelope.hasUUID(CARRIED) || envelope.contains(PACKED) || envelope.contains(STORED)) {
                return null;
            }
            var payload = state.resolve(envelope.getUUID(CARRIED));
            if (payload == null || !(payload.get("data") instanceof CompoundTag body) || !payload.contains("compact", Tag.TAG_BYTE)) {
                return null;
            }
            data = body;
        } else if (envelope.hasUUID(STORED) && !envelope.contains(PACKED)) {
            data = storage(level).get(envelope.getUUID(STORED));
            if (data == null) {
                return null;
            }
        } else if (envelope.contains(PACKED, Tag.TAG_BYTE_ARRAY) && !envelope.contains(STORED)) {
            byte[] bytes = envelope.getByteArray(PACKED);
            if (bytes.length > INLINE_BYTES) {
                return null;
            }
            try {
                data = NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.create(DECODE_BUDGET));
                if (portableSize(data, DECODE_BUDGET) > DECODE_BUDGET) {
                    return null;
                }
            } catch (IOException | RuntimeException invalid) {
                return null;
            }
        } else {
            return null;
        }
        if (!Objects.equals(data.get("owner"), envelope.get("owner")) || !Objects.equals(data.get("machine"), envelope.get("machine"))) {
            return null;
        }
        data.putString("id", envelope.getString("id"));
        return data;
    }

    public static void placed(ServerLevel level, BlockPos pos, CompoundTag envelope) {
        if (!envelope.hasUUID(STORED)) {
            return;
        }
        var id = envelope.getUUID(STORED);
        var store = storage(level);
        if (!level.captureBlockSnapshots) {
            store.remove(id);
            return;
        }
        // NeoForge can roll the placement back after BlockItem returns. Reserve the
        // entry until the event completes and the installed entity is still current.
        var position = pos.immutable();
        var entity = level.getBlockEntity(position);
        var server = level.getServer();
        store.claimed.add(id);
        server.tell(new TickTask(server.getTickCount(), () -> {
            store.claimed.remove(id);
            if (entity != null && level.hasChunkAt(position) && level.getBlockEntity(position) == entity) {
                store.remove(id);
            }
        }));
    }

    private static Overflow storage(ServerLevel level) {
        return level.getServer().overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(() -> new Overflow(new CompoundTag()), (data, registries) -> new Overflow(data)),
                "mmcece_factory_drops");
    }

    private static final class Overflow extends SavedData {

        private final CompoundTag entries;
        private final Set<UUID> claimed = new HashSet<>();

        private Overflow(CompoundTag entries) {
            this.entries = entries;
        }

        CompoundTag get(UUID id) {
            return !claimed.contains(id) && entries.get(id.toString()) instanceof CompoundTag data ? data.copy() : null;
        }

        void remove(UUID id) {
            entries.remove(id.toString());
            setDirty();
        }

        @Override
        public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            return entries.copy();
        }
    }
}
