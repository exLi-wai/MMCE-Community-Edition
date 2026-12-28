package com.lw.modularmachine.machine.appearance;

import com.lw.modularmachine.api.component.BlockEntityVisualState;
import com.lw.modularmachine.api.component.MachineColorable;
import com.lw.modularmachine.config.MachineConfig;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.Objects;

/**
 * A component can have an explicit color even when it matches the configured
 * default.
 */
public final class MachineColorState implements BlockEntityVisualState {

    private final BlockEntity owner;
    private final Runnable afterChange;
    private final MachineColorable.Tint tint = new TintView();
    private int color = MachineConfig.defaultCasingColor();
    private boolean assigned;

    public <T extends BlockEntity & MachineColorable> MachineColorState(T owner) {
        this(owner, () -> {});
    }

    public <T extends BlockEntity & MachineColorable> MachineColorState(T owner, Runnable afterChange) {
        this.owner = owner;
        this.afterChange = Objects.requireNonNull(afterChange);
    }

    public MachineColorable.Tint tint() {
        return tint;
    }

    private void assign(int rgb) {
        if (!((MachineColorable) owner).acceptsStructureColor()) {
            return;
        }
        int normalized = rgb & 0xFFFFFF;
        if (assigned && color == normalized) {
            return;
        }
        color = normalized;
        assigned = true;
        MachineColorable.update(owner);
        afterChange.run();
    }

    @Override
    public void save(CompoundTag tag) {
        MachineColorable.save(owner, tag, color);
    }

    @Override
    public PreparedLoad prepareLoad(CompoundTag tag, HolderLookup.Provider registries) {
        boolean hasColor = tag.contains(MachineColorable.COLOR_TAG);
        int savedColor = MachineColorable.load(tag);
        return new PreparedLoad(() -> {
            assigned = hasColor;
            color = savedColor;
        });
    }

    @Override
    public void restore(CompoundTag tag) {
        assigned = tag.contains(MachineColorable.COLOR_TAG);
        color = MachineColorable.load(tag);
    }

    private final class TintView implements MachineColorable.Tint {

        @Override
        public int color() {
            return color;
        }

        @Override
        public boolean assigned() {
            return assigned;
        }

        @Override
        public void assign(int rgb) {
            MachineColorState.this.assign(rgb);
        }
    }
}
