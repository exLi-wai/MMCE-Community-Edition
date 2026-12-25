package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.controller.script.ControllerScriptDataValues;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Objects;
import java.util.function.Consumer;

/**
 * Internal menu-only read snapshot; no controller persistence or client write
 * request is transported.
 */
public final class ControllerGuiDataPayloads {

    private static final CustomPacketPayload.Type<Update> TYPE = new CustomPacketPayload.Type<>(
            ResourceLocation.fromNamespaceAndPath(ModularMachine.MODID, "controller_gui_data"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT,
            Update::containerId,
            ResourceLocation.STREAM_CODEC,
            Update::dimension,
            BlockPos.STREAM_CODEC,
            Update::position,
            ResourceLocation.STREAM_CODEC,
            Update::machine,
            ByteBufCodecs.stringUtf8(ControllerScriptDataValues.MAX_BYTES),
            Update::customData,
            Update::new);
    private static Consumer<Update> receiver = ignored -> {};

    private ControllerGuiDataPayloads() {}

    public record Update(
                         int containerId,
                         ResourceLocation dimension,
                         BlockPos position,
                         ResourceLocation machine,
                         String customData)
            implements CustomPacketPayload {

        public Update {
            Objects.requireNonNull(dimension, "dimension");
            position = position.immutable();
            Objects.requireNonNull(machine, "machine");
            customData = ControllerScriptDataValues.canonicalData(customData);
            if (containerId < 0) {
                throw new IllegalArgumentException("Invalid controller GUI container ID");
            }
        }

        @Override
        public Type<Update> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1")
                .playToClient(TYPE, CODEC, (payload, context) -> context.enqueueWork(() -> receiver.accept(payload)));
    }

    public static void setClientReceiver(Consumer<Update> next) {
        receiver = Objects.requireNonNull(next, "receiver");
    }
}
