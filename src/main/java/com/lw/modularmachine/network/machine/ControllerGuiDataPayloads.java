package com.lw.modularmachine.network.machine;

import com.lw.modularmachine.ModularMachine;
import com.lw.modularmachine.machine.controller.script.ControllerScriptDataValues;
import com.lw.modularmachine.network.MachineNetwork;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;

/**
 * Internal menu-only read snapshot; no controller persistence or client write
 * request is transported.
 */
public final class ControllerGuiDataPayloads {

    public static final MachineNetwork.Message<Update> TYPE = MachineNetwork.message(Update.class,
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

    private ControllerGuiDataPayloads() {}

    public record Update(
                         int containerId,
                         ResourceLocation dimension,
                         BlockPos position,
                         ResourceLocation machine,
                         String customData) {

        public Update {
            Objects.requireNonNull(dimension, "dimension");
            position = position.immutable();
            Objects.requireNonNull(machine, "machine");
            customData = ControllerScriptDataValues.canonicalData(customData);
            if (containerId < 0) {
                throw new IllegalArgumentException("Invalid controller GUI container ID");
            }
        }
    }
}
