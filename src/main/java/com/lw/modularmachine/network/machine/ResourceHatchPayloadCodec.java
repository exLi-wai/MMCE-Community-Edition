package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.api.component.ChemicalStackData;
import com.lw.modularmachine.machine.component.HatchKind;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.neoforged.neoforge.fluids.FluidStack;

import static com.lw.modularmachine.network.machine.MachinePayloadText.readText;
import static com.lw.modularmachine.network.machine.MachinePayloadText.writeText;
import static com.lw.modularmachine.network.machine.MachinePayloads.ResourceHatchActionPayload;
import static com.lw.modularmachine.network.machine.MachinePayloads.ResourceHatchStatusPayload;

/** Resource hatch status and action wire layout and bounds. */
final class ResourceHatchPayloadCodec {

    private ResourceHatchPayloadCodec() {}

    static void writeResourceStatus(RegistryFriendlyByteBuf buffer, ResourceHatchStatusPayload payload) {
        buffer.writeVarInt(payload.version());
        buffer.writeBlockPos(payload.position());
        buffer.writeVarInt(payload.kind().ordinal());
        writeText(buffer, payload.tier());
        buffer.writeVarLong(payload.amount());
        buffer.writeVarLong(payload.capacity());
        buffer.writeVarLong(payload.transferLimit());
        FluidStack.OPTIONAL_STREAM_CODEC.encode(buffer, payload.fluid());
        buffer.writeResourceLocation(payload.chemical().chemical());
        buffer.writeVarLong(payload.chemical().amount());
    }

    static ResourceHatchStatusPayload readResourceStatus(RegistryFriendlyByteBuf buffer) {
        int version = buffer.readVarInt();
        var position = buffer.readBlockPos();
        int ordinal = buffer.readVarInt();
        if (ordinal < 0 || ordinal >= HatchKind.values().length) {
            throw new IllegalArgumentException("Invalid resource port kind");
        }
        return new ResourceHatchStatusPayload(
                version,
                position,
                HatchKind.values()[ordinal],
                readText(buffer),
                buffer.readVarLong(),
                buffer.readVarLong(),
                buffer.readVarLong(),
                FluidStack.OPTIONAL_STREAM_CODEC.decode(buffer),
                new ChemicalStackData(buffer.readResourceLocation(), buffer.readVarLong()));
    }

    static void writeResourceAction(RegistryFriendlyByteBuf buffer, ResourceHatchActionPayload payload) {
        buffer.writeVarInt(payload.version());
        buffer.writeBlockPos(payload.position());
        buffer.writeVarInt(payload.hand().ordinal());
    }

    static ResourceHatchActionPayload readResourceAction(RegistryFriendlyByteBuf buffer) {
        int version = buffer.readVarInt();
        var position = buffer.readBlockPos();
        int ordinal = buffer.readVarInt();
        if (ordinal < 0 || ordinal >= InteractionHand.values().length) {
            throw new IllegalArgumentException("Invalid resource action hand");
        }
        return new ResourceHatchActionPayload(version, position, InteractionHand.values()[ordinal]);
    }
}
