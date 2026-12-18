package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.network.upgrade.UpgradeRatioCodec;
import java.util.ArrayList;
import net.minecraft.network.RegistryFriendlyByteBuf;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryAction;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryStatusThread;
import static com.lw.modularmachine.network.machine.MachinePayloads.FactoryThreadActionPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.MAX_FACTORY_THREADS;
import static com.lw.modularmachine.network.machine.MachinePayloadText.readText;
import static com.lw.modularmachine.network.machine.MachinePayloadText.writeText;

/** Factory status and thread action wire layout and bounds. */
final class FactoryPayloadCodec {
  private static final int MAX_STATUS_BYTES = 1_048_576;

  private FactoryPayloadCodec() {
  }

  static void writeFactoryStatus(RegistryFriendlyByteBuf buffer, FactoryStatusPayload payload) {
    int start = buffer.writerIndex();
    buffer.writeVarInt(payload.version());
    buffer.writeBlockPos(payload.position());
    buffer.writeResourceLocation(payload.machineId());
    buffer.writeVarInt(payload.schedulerCursor());
    buffer.writeBoolean(payload.persistentStateValid());
    writeText(buffer, payload.structureState());
    writeText(buffer, payload.structureFailure());
    buffer.writeVarInt(payload.averageTickMicros());
    buffer.writeVarInt(payload.averageSearchMicros());
    buffer.writeVarInt(payload.threads().size());
    for (var thread : payload.threads()) {
      writeText(buffer, thread.threadId());
      buffer.writeResourceLocation(thread.machineId());
      buffer.writeBoolean(thread.lockedRecipe() != null);
      if (thread.lockedRecipe() != null) {
        buffer.writeResourceLocation(thread.lockedRecipe());
      }
      buffer.writeBoolean(thread.enabled());
      buffer.writeVarInt(thread.priority());
      buffer.writeVarInt(thread.parallelLimit());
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
      writeText(buffer, thread.recipeFailureMessage());
      if (buffer.writerIndex() - start > MAX_STATUS_BYTES) {
        throw new IllegalArgumentException("Factory status exceeds payload budget");
      }
    }
  }

  static FactoryStatusPayload readFactoryStatus(RegistryFriendlyByteBuf buffer) {
    if (buffer.readableBytes() > MAX_STATUS_BYTES) {
      throw new IllegalArgumentException("Factory status exceeds payload budget");
    }
    int version = buffer.readVarInt();
    if (version != MachinePayloads.PROTOCOL_VERSION) {
      throw new IllegalArgumentException("Unsupported factory status protocol");
    }
    var position = buffer.readBlockPos();
    var machineId = buffer.readResourceLocation();
    int cursor = buffer.readVarInt();
    boolean valid = buffer.readBoolean();
    String structureState = readText(buffer);
    String structureFailure = readText(buffer);
    int averageTickMicros = buffer.readVarInt();
    int averageSearchMicros = buffer.readVarInt();
    int size = buffer.readVarInt();
    if (size < 0 || size > MAX_FACTORY_THREADS) {
      throw new IllegalArgumentException("Too many factory status threads");
    }
    var threads = new ArrayList<FactoryStatusThread>(size);
    for (int i = 0; i < size; i++) {
      var id = readText(buffer);
      var machine = buffer.readResourceLocation();
      var locked = buffer.readBoolean() ? buffer.readResourceLocation() : null;
      threads.add(
          new FactoryStatusThread(
              id,
              machine,
              locked,
              buffer.readBoolean(),
              buffer.readVarInt(),
              buffer.readVarInt(),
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
              buffer.readVarInt(),
              readText(buffer)));
    }
    return new FactoryStatusPayload(
        version,
        position,
        machineId,
        cursor,
        valid,
        structureState,
        structureFailure,
        averageTickMicros,
        averageSearchMicros,
        threads);
  }

  static void writeFactoryAction(RegistryFriendlyByteBuf buffer, FactoryThreadActionPayload payload) {
    buffer.writeVarInt(payload.version());
    buffer.writeBlockPos(payload.position());
    writeText(buffer, payload.threadId());
    buffer.writeVarLong(payload.expectedRevision());
    buffer.writeVarInt(payload.action().ordinal());
    buffer.writeBoolean(payload.lockedRecipe() != null);
    if (payload.lockedRecipe() != null) {
      buffer.writeResourceLocation(payload.lockedRecipe());
    }
    buffer.writeBoolean(payload.enabled());
    buffer.writeVarInt(payload.parallelLimit());
    buffer.writeVarLong(payload.upgradeRevision());
  }

  static FactoryThreadActionPayload readFactoryAction(RegistryFriendlyByteBuf buffer) {
    int version = buffer.readVarInt();
    var position = buffer.readBlockPos();
    String threadId = readText(buffer);
    long revision = buffer.readVarLong();
    int ordinal = buffer.readVarInt();
    if (ordinal < 0 || ordinal >= FactoryAction.values().length) {
      throw new IllegalArgumentException("Invalid factory action");
    }
    var locked = buffer.readBoolean() ? buffer.readResourceLocation() : null;
    return new FactoryThreadActionPayload(
        version,
        position,
        threadId,
        revision,
        FactoryAction.values()[ordinal],
        locked,
        buffer.readBoolean(),
        buffer.readVarInt(),
        buffer.readVarLong());
  }

}
