package com.lw.modularmachine.network.assembly;

import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;

import java.util.Objects;

/** Internal input for the layer count stored in the held projector. */
public final class ProjectionLengthPayloads {

    public static final MachineNetwork.Message<Adjust> TYPE = MachineNetwork.message(Adjust.class,
            ResourceLocation.fromNamespaceAndPath("mmcece", "projection_length"));
    public static final StreamCodec<RegistryFriendlyByteBuf, Adjust> CODEC = StreamCodec.of((buffer, packet) -> {
        buffer.writeEnum(packet.hand());
        buffer.writeByte(packet.delta());
    }, buffer -> new Adjust(buffer.readEnum(InteractionHand.class), buffer.readByte()));

    public record Adjust(InteractionHand hand, int delta) {

        public Adjust {
            Objects.requireNonNull(hand, "hand");
            if (delta != -1 && delta != 1) {
                throw new IllegalArgumentException("Invalid projector length step");
            }
        }
    }

    private ProjectionLengthPayloads() {}

    public static void adjust(InteractionHand hand, int delta) {
        MachineNetwork.sendToServer(TYPE, new Adjust(hand, delta));
    }
}
