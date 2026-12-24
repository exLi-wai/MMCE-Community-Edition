package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.StorageHost;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * A network envelope stores its remaining rows separately. Index zero never
 * gets a second copy.
 */
abstract sealed class TankStorageComponent<T> extends StorageComponent
                                          permits FluidStorageComponent, ChemicalStorageComponent {

    private final String field;
    private final int count;
    private final @Nullable IntFunction<T> extraTank;

    TankStorageComponent(StorageHost host, String key, StorageAccess access, String field, int count, @Nullable IntFunction<T> extraTank) {
        super(host, key, access);
        if (count < 1) {
            throw new IllegalArgumentException("Missing tanks");
        }
        this.field = field;
        this.count = count;
        this.extraTank = extraTank;
    }

    public final int count() {
        return count;
    }

    abstract CompoundTag writeTank(int index, HolderLookup.Provider registries);

    abstract T decodeTank(CompoundTag saved, HolderLookup.Provider registries);

    abstract Runnable prepareTanks(List<T> contents);

    @Override
    final void writeContents(CompoundTag data, HolderLookup.Provider registries) {
        if (count == 1 || extraTank != null) {
            data.put(field, writeTank(0, registries));
            return;
        }
        var list = new ListTag();
        for (int i = 0; i < count; i++) {
            list.add(writeTank(i, registries));
        }
        data.put(field, list);
    }

    @Override
    final PreparedLoad prepareContents(CompoundTag data, HolderLookup.Provider registries) {
        var contents = new ArrayList<T>(count);
        if (count == 1 || extraTank != null) {
            if (data.contains(field) && !data.contains(field, Tag.TAG_COMPOUND)) {
                throw new IllegalArgumentException("Invalid saved tank");
            }
            contents.add(decodeTank(data.getCompound(field), registries));
            if (extraTank != null) {
                for (int i = 1; i < count; i++) {
                    contents.add(extraTank.apply(i));
                }
            }
        } else {
            var list = data.getList(field, Tag.TAG_COMPOUND);
            if (data.contains(field) && list.size() != count) {
                throw new IllegalArgumentException("Wrong saved tank count");
            }
            for (int i = 0; i < count; i++) {
                contents.add(decodeTank(list.isEmpty() ? new CompoundTag() : list.getCompound(i), registries));
            }
        }
        return new PreparedLoad(prepareTanks(contents));
    }
}
