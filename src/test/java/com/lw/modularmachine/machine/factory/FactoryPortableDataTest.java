package com.lw.modularmachine.machine.factory;

import com.lw.modularmachine.util.NbtText;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryPortableDataTest {

    @Test
    void countsSharedGigabytesWithoutWrappingAndStopsAtTheCutoff() {
        var rows = new ListTag();
        var snapshot = new CompoundTag();
        snapshot.put("modifier_key", NbtText.encode("k".repeat(1024 * 1024)));
        for (int i = 0; i < 2048; i++) {
            var row = new CompoundTag();
            row.put("upgrade_snapshot", snapshot);
            rows.add(row);
        }
        long cutoff = 32L * 1024 * 1024;
        long full = FactoryPortableData.sizeUpTo(rows, Long.MAX_VALUE);
        long measured = FactoryPortableData.sizeUpTo(rows, cutoff);
        assertTrue(full > 1L << 32);
        assertTrue(measured > cutoff && measured < full);
    }

    @Test
    void ordinaryTagsMatchVanillaAccounting() {
        var root = new CompoundTag();
        root.putByteArray("bytes", new byte[17]);
        root.putIntArray("ints", new int[29]);
        root.putLongArray("longs", new long[47]);
        root.putString("name", "machine");
        root.putInt("count", 12);
        root.put("parts", NbtText.encode("abc".repeat(20000)));
        assertEquals(root.sizeInBytes(), FactoryPortableData.sizeUpTo(root, Long.MAX_VALUE));
    }
}
