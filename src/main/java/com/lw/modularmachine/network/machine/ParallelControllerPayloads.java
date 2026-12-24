package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.menu.controller.ParallelControllerMenu;
import com.lw.modularmachine.network.MenuPayloads;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

public final class ParallelControllerPayloads {

    private static final CustomPacketPayload.Type<Status> STATUS = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "parallel_status"));
    private static final CustomPacketPayload.Type<Action> ACTION = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "parallel_action"));
    private static Consumer<Status> receiver = ignored -> {};

    private ParallelControllerPayloads() {}

    public record Status(
                         int containerId,
                         BlockPos position,
                         UUID instance,
                         long revision,
                         int maximum,
                         int value,
                         boolean editable)
            implements CustomPacketPayload {

        public Status {
            position = position.immutable();
            Objects.requireNonNull(instance, "instance");
            if (containerId < 0 || revision < 0 || maximum < 1 || value < 0 || value > maximum) {
                throw new IllegalArgumentException("Invalid parallel status");
            }
        }

        @Override
        public Type<Status> type() {
            return STATUS;
        }
    }

    public record Action(int containerId, BlockPos position, UUID instance, long revision, int maximum, int value)
            implements
            CustomPacketPayload {

        public Action {
            position = position.immutable();
            Objects.requireNonNull(instance, "instance");
            if (containerId < 0 || revision < 0 || maximum < 1 || value < 0 || value > maximum) {
                throw new IllegalArgumentException("Invalid parallel action");
            }
        }

        @Override
        public Type<Action> type() {
            return ACTION;
        }
    }

    public static void setClientReceiver(Consumer<Status> value) {
        receiver = Objects.requireNonNull(value, "receiver");
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1")
                .playToClient(
                        STATUS,
                        StreamCodec.of(ParallelControllerPayloads::writeStatus, ParallelControllerPayloads::readStatus),
                        (payload, context) -> context.enqueueWork(() -> receiver.accept(payload)))
                .playToServer(
                        ACTION,
                        StreamCodec.of(ParallelControllerPayloads::writeAction, ParallelControllerPayloads::readAction),
                        (payload, context) -> MenuPayloads
                                .dispatch(context, ParallelControllerMenu.class, (menu, player) -> menu.apply(player, payload)));
    }

    private static void writeStatus(RegistryFriendlyByteBuf buffer, Status value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.instance());
        buffer.writeVarLong(value.revision());
        buffer.writeVarInt(value.maximum());
        buffer.writeVarInt(value.value());
        buffer.writeBoolean(value.editable());
    }

    private static Status readStatus(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        return new Status(
                header.containerId(),
                header.position(),
                header.identity(),
                buffer.readVarLong(),
                buffer.readVarInt(),
                buffer.readVarInt(),
                buffer.readBoolean());
    }

    private static void writeAction(RegistryFriendlyByteBuf buffer, Action value) {
        MenuPayloads.write(buffer, value.containerId(), value.position(), value.instance());
        buffer.writeVarLong(value.revision());
        buffer.writeVarInt(value.maximum());
        buffer.writeVarInt(value.value());
    }

    private static Action readAction(RegistryFriendlyByteBuf buffer) {
        var header = MenuPayloads.read(buffer);
        return new Action(
                header.containerId(),
                header.position(),
                header.identity(),
                buffer.readVarLong(),
                buffer.readVarInt(),
                buffer.readVarInt());
    }
}
