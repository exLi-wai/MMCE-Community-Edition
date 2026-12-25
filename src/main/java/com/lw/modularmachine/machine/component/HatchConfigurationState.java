package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

import org.jetbrains.annotations.Nullable;

/** Owns input grouping and ordinary-hatch automatic IO settings. */
public final class HatchConfigurationState {

    private static final int ALL_AUTO_IO_FACES = 0x3F;

    private final ResourceHatchComponent hatch;
    private final boolean network;
    private int inputGroup = InputGroup.SHARED;
    private long groupRevision;
    private int preferredInputGroup = 1;
    private int autoIoMask;
    private long autoIoRevision;

    HatchConfigurationState(ResourceHatchComponent hatch, boolean network) {
        this.hatch = hatch;
        this.network = network;
        autoIoMask = defaultAutoIoMask();
    }

    private int defaultAutoIoMask() {
        return hatch.kind().resource() == ResourceType.ITEM && !network ? ALL_AUTO_IO_FACES : 0;
    }

    public boolean canConfigureAutoIo() {
        return !network && hatch.kind().resource() != ResourceType.ENERGY;
    }

    /** Runtime-only version for face edits, independent of input group changes. */
    public long autoIoRevision() {
        return autoIoRevision;
    }

    public int autoIoMask() {
        if (!hatch.schemaSupported() || network) {
            return 0;
        }
        return hatch.kind().resource() == ResourceType.ENERGY ? ALL_AUTO_IO_FACES : autoIoMask;
    }

    public boolean autoIoEnabled(Direction face) {
        return (autoIoMask() & (1 << face.get3DDataValue())) != 0;
    }

    public boolean setAutoIoEnabled(Direction face, boolean enabled) {
        hatch.assertMutationThread();
        int bit = 1 << face.get3DDataValue();
        return configure(enabled ? autoIoMask | bit : autoIoMask & ~bit, null, groupRevision);
    }

    public boolean canGroupInput() {
        return hatch.kind() == HatchKind.ITEM_INPUT || hatch.kind() == HatchKind.FLUID_INPUT || hatch.kind() == HatchKind.CHEMICAL_INPUT;
    }

    public int inputGroup() {
        return inputGroup;
    }

    public long groupRevision() {
        return groupRevision;
    }

    public int preferredInputGroup() {
        return preferredInputGroup;
    }

    public boolean configureInputGroup(int group, long expectedRevision) {
        return configure(null, group, expectedRevision);
    }

    public boolean configure(@Nullable Integer faces, @Nullable Integer group, long expectedGroupRevision) {
        hatch.assertMutationThread();
        if (group != null) {
            InputGroup.require(group);
        }
        if (!hatch.storage().canTransfer() || faces == null && group == null || faces != null && (!canConfigureAutoIo() || (faces & ~ALL_AUTO_IO_FACES) != 0) || group != null && (!canGroupInput() || groupRevision != expectedGroupRevision || groupRevision == Long.MAX_VALUE)) {
            return false;
        }
        boolean groupChangedValue = group != null && inputGroup != group;
        boolean facesChanged = faces != null && autoIoMask != faces;
        if (groupChangedValue) {
            hatch.storage().beforeWrite();
            inputGroup = group;
            if (group > 0) {
                preferredInputGroup = group;
            }
            groupRevision++;
        }
        if (facesChanged) {
            autoIoMask = faces;
            autoIoRevision++;
        }
        if (groupChangedValue) {
            hatch.changed();
        } else if (facesChanged) {
            hatch.owner().setChanged();
        }
        return true;
    }

    void save(CompoundTag data) {
        data.putInt("input_group", inputGroup);
        data.putInt("preferred_input_group", preferredInputGroup);
        if (canConfigureAutoIo()) {
            data.putInt("auto_io_faces", autoIoMask);
        }
    }

    Runnable prepareLoad(CompoundTag data, boolean hasSavedHatchData) {
        if (groupRevision == Long.MAX_VALUE || data.contains("input_group") && (!data.contains("input_group", Tag.TAG_INT) || data.getInt("input_group") != InputGroup.SHARED && data.getInt("input_group") <= 0) || data.contains("preferred_input_group") && (!data.contains("preferred_input_group", Tag.TAG_INT) || data.getInt("preferred_input_group") <= 0) || data.getInt("input_group") > 0 && data.contains("preferred_input_group") && data.getInt("input_group") != data.getInt("preferred_input_group") || !canGroupInput() && data.contains("input_group") && data.getInt("input_group") != InputGroup.SHARED) {
            throw new IllegalArgumentException("Invalid port configuration");
        }
        int faces = canConfigureAutoIo() && hasSavedHatchData ? data.getInt("auto_io_faces") & ALL_AUTO_IO_FACES : defaultAutoIoMask();
        int group = data.contains("input_group", Tag.TAG_INT) ? data.getInt("input_group") : InputGroup.SHARED;
        int preferred = data.contains("preferred_input_group", Tag.TAG_INT) ? data.getInt("preferred_input_group") : Math
                .max(1, group);
        return () -> {
            autoIoMask = faces;
            autoIoRevision++;
            inputGroup = group;
            preferredInputGroup = preferred;
            groupRevision++;
        };
    }
}
