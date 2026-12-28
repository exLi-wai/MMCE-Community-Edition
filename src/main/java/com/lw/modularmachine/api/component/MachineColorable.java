package com.lw.modularmachine.api.component;

import com.lw.modularmachine.config.MachineConfig;
import com.lw.modularmachine.network.appearance.MachineColorPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/** Live machine tint. A readable color need not be writable by a structure. */
public interface MachineColorable {

    String COLOR_TAG = "machine_color";

    /** Only exposes normal tint edits. Snapshot restoration belongs to the host. */
    interface Tint {

        int color();

        boolean assigned();

        void assign(int rgb);
    }

    /**
     * Return a live view of this component's color. The view must not implement
     * {@link BlockEntityVisualState} or otherwise expose snapshot restoration.
     * Implementors of the former three-method contract must provide this method and
     * recompile. The default accessors delegate to the view.
     */
    Tint machineTint();

    default int machineColor() {
        return machineTint().color();
    }

    /**
     * Explicitly assigning the configured default still counts as an assignment.
     */
    default boolean machineColorAssigned() {
        return machineTint().assigned();
    }

    /** Independent of the color source and of any previous explicit assignment. */
    default boolean acceptsStructureColor() {
        return true;
    }

    default void setMachineColor(int color) {
        if (acceptsStructureColor()) {
            machineTint().assign(color);
        }
    }

    static void save(BlockEntity entity, CompoundTag tag, int color) {
        if (entity instanceof MachineColorable colorable && colorable.machineColorAssigned()) {
            tag.putInt(COLOR_TAG, color & 0xFFFFFF);
        }
    }

    static int load(CompoundTag tag) {
        int color = tag.contains(COLOR_TAG) ? tag.getInt(COLOR_TAG) : MachineConfig.defaultCasingColor();
        return color & 0xFFFFFF;
    }

    static void update(BlockEntity entity) {
        if (!(entity instanceof MachineColorable colorable) || !colorable.acceptsStructureColor()) {
            return;
        }
        entity.setChanged();
        Level level = entity.getLevel();
        if (level instanceof ServerLevel server) {
            BlockPos pos = entity.getBlockPos();
            MachineColorPayloads.publish(server, pos, colorable.machineColor());
        } else if (level != null) {
            BlockPos pos = entity.getBlockPos();
            level.sendBlockUpdated(pos, level.getBlockState(pos), level.getBlockState(pos), 3);
        }
    }
}
