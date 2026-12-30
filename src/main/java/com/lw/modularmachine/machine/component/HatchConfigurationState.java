package com.lw.modularmachine.machine.component;

import com.lw.modularmachine.api.component.ResourceType;

import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;

/** One face mask and edit revision per declaration, shared by all its tanks. */
public final class HatchConfigurationState {

    public static final int ALL_AUTO_IO_FACES = 0x3F;

    public static boolean validFaces(int mask) {
        return (mask & ~ALL_AUTO_IO_FACES) == 0;
    }

    private final ResourceHatchComponent hatch;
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
        return autoIoRevision == expectedRevision && setAutoIoMask(enabled ? autoIoMask | bit : autoIoMask & ~bit);
    }

    public boolean setAutoIoMask(int mask) {
        if (!canSetAutoIoMask(mask, autoIoRevision)) {
            return false;
        }
        if (mask != autoIoMask) {
            installAutoIoMask(mask);
            hatch.owner().setChanged();
        }
        return true;
    }

    boolean canSetAutoIoMask(int mask, long expectedRevision) {
        hatch.assertMutationThread();
        return autoIoRevision == expectedRevision && validFaces(mask) && canEditAutoIo();
    }

    /** Server-side readiness of the shared settings, independent of the viewer's permissions. */
    public boolean canEditAutoIo() {
        if (!canConfigureAutoIo() || autoIoRevision == Long.MAX_VALUE || !hatch.storage().canTransfer()) {
            return false;
        }
        for (var channel : hatch.host().hatchChannels()) {
            var member = channel.resources();
            if (member != hatch && member.configuration() == this && !member.storage().available()) {
                return false;
            }
        }

        return true;
    }

    void installAutoIoMask(int mask) {
        autoIoMask = mask;
        autoIoRevision++;
    }

    void save(CompoundTag data) {
        if (canConfigureAutoIo()) {
            data.putInt("auto_io_faces", autoIoMask);
        }
    }

    Runnable prepareLoad(CompoundTag data, boolean hasSavedHatchData) {
        if (autoIoRevision == Long.MAX_VALUE) {
            throw new IllegalArgumentException("Port configuration revision exhausted");
        }
        int faces = canConfigureAutoIo() && hasSavedHatchData ? ResourceHatchComponent.readInt(data, "auto_io_faces", 0) : defaultAutoIoMask();
        if (!validFaces(faces)) {
            throw new IllegalArgumentException("Invalid auto IO mask");
        }
        return () -> installAutoIoMask(faces);
    }
}
