package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;
import com.lw.modularmachine.machine.configuration.ConfigurationData;
import com.lw.modularmachine.machine.configuration.ConfigurationSnapshot;
import com.lw.modularmachine.machine.configuration.ConfigurationTarget;
import com.lw.modularmachine.machine.recipe.routing.InputGroup;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

import com.mojang.datafixers.util.Either;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/** Owns input grouping and ordinary-hatch automatic IO settings. */
public final class HatchConfigurationState {

    public static final int ALL_AUTO_IO_FACES = 0x3F;

    public static boolean validFaces(int mask) {
        return (mask & ~ALL_AUTO_IO_FACES) == 0;
    }

    private final ResourceHatchComponent hatch;
    private int inputGroup = InputGroup.SHARED;
    private long groupRevision;
    private int preferredInputGroup = 1;
    private int autoIoMask;
    private long autoIoRevision;

    HatchConfigurationState(ResourceHatchComponent hatch) {
        this.hatch = hatch;
        autoIoMask = defaultAutoIoMask();
    }

    private int defaultAutoIoMask() {
        return hatch.kind().resource() == ResourceType.ITEM && !hatch.spec().network() ? ALL_AUTO_IO_FACES : 0;
    }

    public boolean canConfigureAutoIo() {
        return hatch.spec().supportsAutoIoSettings();
    }

    /** Runtime-only version for face edits, independent of input group changes. */
    public long autoIoRevision() {
        return autoIoRevision;
    }

    public int autoIoMask() {
        if (!hatch.schemaSupported() || hatch.spec().network()) {
            return 0;
        }
        return hatch.kind().resource() == ResourceType.ENERGY ? ALL_AUTO_IO_FACES : autoIoMask;
    }

    public boolean autoIoEnabled(Direction face) {
        return (autoIoMask() & (1 << face.get3DDataValue())) != 0;
    }

    public boolean setAutoIoEnabled(Direction face, boolean enabled) {
        return setAutoIoEnabled(face, enabled, autoIoRevision);
    }

    public boolean setAutoIoEnabled(Direction face, boolean enabled, long expectedRevision) {
        hatch.assertMutationThread();
        int bit = 1 << face.get3DDataValue();
        return autoIoRevision == expectedRevision && configure(enabled ? autoIoMask | bit : autoIoMask & ~bit, null, groupRevision);
    }

    public boolean canGroupInput() {
        return hatch.spec().supportsInputGroup();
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
        if (!hatch.storage().canTransfer() || faces == null && group == null) {
            return false;
        }
        if (faces != null && (autoIoRevision == Long.MAX_VALUE || !canConfigureAutoIo() || !validFaces(faces))) {
            return false;
        }
        if (group != null && (!canGroupInput() || groupRevision != expectedGroupRevision || groupRevision == Long.MAX_VALUE)) {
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
        if (autoIoRevision == Long.MAX_VALUE || groupRevision == Long.MAX_VALUE) {
            throw new IllegalArgumentException("Port configuration revision exhausted");
        }
        int group = readInt(data, "input_group", InputGroup.SHARED);
        int preferred = readInt(data, "preferred_input_group", Math.max(1, group));
        if (!InputGroup.valid(group) || preferred <= 0 || group > 0 && (preferred != group || !canGroupInput())) {
            throw new IllegalArgumentException("Invalid port configuration");
        }
        int faces = canConfigureAutoIo() && hasSavedHatchData ? readInt(data, "auto_io_faces", 0) : defaultAutoIoMask();
        if (!validFaces(faces)) {
            throw new IllegalArgumentException("Invalid auto IO mask");
        }
        return () -> {
            autoIoMask = faces;
            autoIoRevision++;
            inputGroup = group;
            preferredInputGroup = preferred;
            groupRevision++;
        };
    }

    private static int readInt(CompoundTag data, String key, int fallback) {
        if (!data.contains(key)) {
            return fallback;
        }
        if (!data.contains(key, Tag.TAG_INT)) {
            throw new IllegalArgumentException("Invalid port field " + key);
        }
        return data.getInt(key);
    }

    private InputGroupConfigurationData.Family groupFamily() {
        return hatch.kind().resource() == ResourceType.ITEM ? InputGroupConfigurationData.Family.ITEM_GROUP : InputGroupConfigurationData.Family.FLUID_GROUP;
    }

    Either<List<ConfigurationData>, Component> capture() {
        hatch.assertMutationThread();
        if (!hatch.schemaSupported()) {
            return Either.right(ConfigurationData.feedback("unavailable"));
        }
        var entries = new ArrayList<ConfigurationData>(2);
        if (canGroupInput()) {
            entries.add(new InputGroupConfigurationData(groupFamily(), inputGroup()));
        }
        if (canConfigureAutoIo()) {
            entries.add(new AutoIoConfigurationData(autoIoMask()));
        }
        return Either.left(List.copyOf(entries));
    }

    ConfigurationTarget.Preparation prepare(ConfigurationSnapshot saved) {
        hatch.assertMutationThread();
        var group = saved.find(InputGroupConfigurationData.TYPE)
                .filter(value -> canGroupInput() && value.family() == groupFamily()).orElse(null);
        var faces = saved.find(AutoIoConfigurationData.TYPE).filter(value -> canConfigureAutoIo()).orElse(null);
        if (group == null && faces == null) {
            return ConfigurationTarget.Skip.INSTANCE;
        }
        if (!hatch.schemaSupported()) {
            return new ConfigurationTarget.Rejected(ConfigurationData.incompatible());
        }
        long revision = groupRevision();
        long faceRevision = autoIoRevision();
        return new ConfigurationTarget.Exclusive(() -> {
            if (faces != null && faceRevision != autoIoRevision() ||
                    !configure(faces == null ? null : faces.mask(), group == null ? null : group.number(), revision)) {
                return ConfigurationData.incompatible();
            }
            if (faces == null) {
                return ConfigurationData.applied(group);
            }
            return ConfigurationData.feedback(group == null ? "applied_faces" : "applied_group_faces");
        });
    }
}
