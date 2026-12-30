package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.machine.factory.thread.FactoryThreadConfiguration.ConfigurationResult;
import com.lw.modularmachine.machine.parallel.ParallelCapacity;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryActionRequest;
import com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadResultPayload;
import com.lw.modularmachine.network.upgrade.UpgradeRatioCodec;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;

import static com.lw.modularmachine.network.machine.MachinePayloadText.readText;
import static com.lw.modularmachine.network.machine.MachinePayloadText.writeText;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;

/** Factory status and thread action wire layout and bounds. */
final class FactoryPayloadCodec {

    // Minimum encoded sizes: id + machine, flags, scalars, ratios, status strings
    // and run UUID.
    private static final int MIN_THREAD_BYTES = 2 + 2 + 4 + 9 + 4 + 2 + 16 + 2;

    private FactoryPayloadCodec() {}

    static void writeFactoryStatus(RegistryFriendlyByteBuf buffer, FactoryStatusPayload payload) {
        buffer.writeVarInt(payload.version());
        buffer.writeBlockPos(payload.position());
        buffer.writeResourceLocation(payload.machineId());
        buffer.writeVarLong(payload.generation());
        buffer.writeVarInt(payload.schedulerCursor());
        buffer.writeBoolean(payload.persistentStateValid());
        buffer.writeBoolean(payload.signalPaused());
        writeText(buffer, payload.structureState());
        writeText(buffer, payload.structureFailure());
        buffer.writeVarInt(payload.averageTickMicros());
        buffer.writeVarInt(payload.averageSearchMicros());
        buffer.writeVarInt(payload.allowance().extraHardware());
        buffer.writeVarInt(payload.allowance().maximum());
        buffer.writeVarInt(payload.initialSize());
        buffer.writeVarInt(payload.threads().size());
        for (var thread : payload.threads()) {
            writeThread(buffer, thread);
        }
    }

    private static void writeThread(RegistryFriendlyByteBuf buffer, FactoryStatusThread thread) {
        writeText(buffer, thread.threadId());
        buffer.writeResourceLocation(thread.machineId());
        buffer.writeBoolean(thread.lockedRecipe() != null);
        if (thread.lockedRecipe() != null) {
            buffer.writeResourceLocation(thread.lockedRecipe());
        }
        buffer.writeBoolean(thread.enabled());
        buffer.writeVarInt(thread.priority());
        buffer.writeVarInt(thread.parallelIntent());
        buffer.writeVarInt(thread.parallelLimit());
        buffer.writeBoolean(thread.upgradeActive());
        buffer.writeVarLong(thread.upgradeRevision());
        UpgradeRatioCodec.write(buffer, thread.speed());
        UpgradeRatioCodec.write(buffer, thread.energy());
        UpgradeRatioCodec.write(buffer, thread.fluid());
        writeText(buffer, thread.state());
        writeText(buffer, thread.reason());
        buffer.writeVarLong(thread.revision());
        buffer.writeUUID(thread.runId());
        writeText(buffer, thread.runState());
        buffer.writeVarInt(thread.progress());
        buffer.writeVarInt(thread.duration());
    }

    static FactoryStatusPayload readFactoryStatus(RegistryFriendlyByteBuf buffer) {
        int version = buffer.readVarInt();
        if (version != MachinePayloads.FACTORY_STATUS_VERSION) {
            throw new IllegalArgumentException("Unsupported factory status protocol");
        }
        var position = buffer.readBlockPos();
        var machineId = buffer.readResourceLocation();
        long generation = buffer.readVarLong();
        int cursor = buffer.readVarInt();
        boolean valid = buffer.readBoolean();
        boolean signalPaused = buffer.readBoolean();
        String structureState = readText(buffer);
        String structureFailure = readText(buffer);
        int averageTickMicros = buffer.readVarInt();
        int averageSearchMicros = buffer.readVarInt();
        var allowance = new ParallelCapacity.Allowance(buffer.readVarInt(), buffer.readVarInt());
        int initialSize = buffer.readVarInt();
        int size = buffer.readVarInt();
        if (size < 0 || size > buffer.readableBytes() / MIN_THREAD_BYTES) {
            throw new IllegalArgumentException("Too many factory status threads");
        }
        var threads = new ArrayList<FactoryStatusThread>();
        for (int i = 0; i < size; i++) {
            threads.add(readThread(buffer));
        }
        return new FactoryStatusPayload(
                version,
                position,
                machineId,
                generation,
                cursor,
                valid,
                signalPaused,
                structureState,
                structureFailure,
                averageTickMicros,
                averageSearchMicros,
                allowance,
                initialSize,
                threads);
    }

    private static ResourceLocation readRecipeId(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) {
            return null;
        }

        return buffer.readResourceLocation();
    }

    private static FactoryStatusThread readThread(RegistryFriendlyByteBuf buffer) {
        return new FactoryStatusThread(
                readText(buffer),
                buffer.readResourceLocation(),
                readRecipeId(buffer),
                buffer.readBoolean(),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readBoolean(),
                buffer.readVarLong(),
                UpgradeRatioCodec.read(buffer),
                UpgradeRatioCodec.read(buffer),
                UpgradeRatioCodec.read(buffer),
                readText(buffer),
                readText(buffer),
                buffer.readVarLong(),
                buffer.readUUID(),
                readText(buffer),
                buffer.readVarInt(),
                buffer.readVarInt());
    }

    private static void writeRequest(RegistryFriendlyByteBuf buffer, int version, FactoryActionRequest request) {
        buffer.writeVarInt(version);
        buffer.writeVarInt(request.containerId());
        buffer.writeUUID(request.session());
        buffer.writeVarLong(request.generation());
        buffer.writeBlockPos(request.position());
        buffer.writeResourceLocation(request.machineId());
        writeText(buffer, request.threadId());
        buffer.writeVarLong(request.sequence());
        buffer.writeVarLong(request.expectedRevision());
        buffer.writeEnum(request.action());
    }

    private static FactoryActionRequest readRequest(RegistryFriendlyByteBuf buffer) {
        if (buffer.readVarInt() != MachinePayloads.FACTORY_STATUS_VERSION) {
            throw new IllegalArgumentException("Unsupported factory action protocol");
        }
        return new FactoryActionRequest(
                buffer.readVarInt(),
                buffer.readUUID(),
                buffer.readVarLong(),
                buffer.readBlockPos(),
                buffer.readResourceLocation(),
                readText(buffer),
                buffer.readVarLong(),
                buffer.readVarLong(),
                buffer.readEnum(FactoryAction.class));
    }

    static void writeFactoryAction(RegistryFriendlyByteBuf buffer, FactoryThreadActionPayload payload) {
        writeRequest(buffer, payload.version(), payload.request());
        buffer.writeBoolean(payload.lockedRecipe() != null);
        if (payload.lockedRecipe() != null) {
            buffer.writeResourceLocation(payload.lockedRecipe());
        }
        buffer.writeBoolean(payload.enabled());
        buffer.writeVarInt(payload.parallelLimit());
        buffer.writeVarLong(payload.upgradeRevision());
    }

    static FactoryThreadActionPayload readFactoryAction(RegistryFriendlyByteBuf buffer) {
        return new FactoryThreadActionPayload(
                MachinePayloads.FACTORY_STATUS_VERSION,
                readRequest(buffer),
                readRecipeId(buffer),
                buffer.readBoolean(),
                buffer.readVarInt(),
                buffer.readVarLong());
    }

    static void writeFactoryResult(RegistryFriendlyByteBuf buffer, FactoryThreadResultPayload payload) {
        writeRequest(buffer, payload.version(), payload.request());
        buffer.writeEnum(payload.result());
        buffer.writeVarLong(payload.throughSequence());
        buffer.writeBoolean(payload.thread() != null);
        if (payload.thread() != null) {
            writeThread(buffer, payload.thread());
        }
    }

    static FactoryThreadResultPayload readFactoryResult(RegistryFriendlyByteBuf buffer) {
        var request = readRequest(buffer);
        var result = buffer.readEnum(ConfigurationResult.class);
        long sequence = buffer.readVarLong();
        FactoryStatusThread thread = null;
        if (buffer.readBoolean()) {
            thread = readThread(buffer);
        }

        return new FactoryThreadResultPayload(MachinePayloads.FACTORY_STATUS_VERSION, request, result, sequence, thread);
    }
}
